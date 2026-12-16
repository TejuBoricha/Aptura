package org.aptura.player.ui.player

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Audit A11Y-05: Verifies system caption styling integration and Subtitle Style tab switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubtitleSystemStyleTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun subtitleSheet_rendersSystemCaptionStyleSwitch_andTogglingCallsCallback() {
        var systemStyleToggled: Boolean? = null

        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleUseSystemStyle = true
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = {},
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    onSubtitleUseSystemStyleChanged = { systemStyleToggled = it },
                    initialTab = 2
                )
            }
        }

        composeRule.waitForIdle()

        // Verify "Use system caption style" switch and text exists
        composeRule.onNodeWithText("Use system caption style").assertExists()
        composeRule.onNodeWithText("Follow Android accessibility settings").assertExists()

        // Toggle the switch via semantics action (Robolectric bottom sheet requirement)
        composeRule.onNodeWithText("Use system caption style").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(false, systemStyleToggled)
    }

    @Test
    fun subtitleSheet_whenSystemStyleDisabled_switchReflectsOffState() {
        var systemStyleToggled: Boolean? = null

        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleUseSystemStyle = false
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = {},
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    onSubtitleUseSystemStyleChanged = { systemStyleToggled = it },
                    initialTab = 2
                )
            }
        }

        composeRule.waitForIdle()

        // Verify exists and toggle switch
        composeRule.onNodeWithText("Use system caption style").assertExists()
        composeRule.onNodeWithText("Use system caption style").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(true, systemStyleToggled)
    }

    @Test
    fun subtitleSheet_rendersEncodingPicker_andSelectingEncodingCallsCallback() {
        var selectedEncoding: String? = null

        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleEncoding = null
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = {},
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    onSubtitleUseSystemStyleChanged = {},
                    onSubtitleEncodingChanged = { selectedEncoding = it },
                    initialTab = 2
                )
            }
        }

        composeRule.waitForIdle()

        // Verify encoding section and options exist
        composeRule.onNodeWithText("Character set").assertExists()
        composeRule.onNodeWithText("Auto").assertExists()
        composeRule.onNodeWithText("Arabic").assertExists()

        // Select Arabic encoding
        composeRule.onNodeWithText("Arabic").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals("windows-1256", selectedEncoding)
    }

    @Test
    fun subtitleSheet_whenSystemStyleEnabled_displaysCustomStyleDisabledNotice() {
        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleUseSystemStyle = true
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = {},
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    initialTab = 2
                )
            }
        }

        composeRule.waitForIdle()

        composeRule.onNodeWithText("Custom font size and color are disabled while following system caption settings.").assertExists()
    }

    @Test
    fun subtitleSheet_tracksTab_unsupportedTrackIsDisabledAndShowsBadge() {
        var selectedTrackIndex: Int? = null

        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleTracks = listOf(
                            TrackInfo(id = "1", index = 0, label = "English (SRT)", isSupported = true),
                            TrackInfo(id = "2", index = 1, label = "PGS Graphic Subtitles", isSupported = false)
                        )
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = { selectedTrackIndex = it },
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    initialTab = 0
                )
            }
        }

        composeRule.waitForIdle()

        // Verify unsupported message and badge
        composeRule.onNodeWithText("Not supported on this device").assertExists()
        composeRule.onNodeWithText("UNSUPPORTED").assertExists()

        // Attempt to click unsupported track
        composeRule.onNodeWithText("PGS Graphic Subtitles").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Should not select track index 1
        assertNull(selectedTrackIndex)

        // Click supported track
        composeRule.onNodeWithText("English (SRT)").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(0, selectedTrackIndex)
    }

    @Test
    fun subtitleStyleHelpers_resolveBottomPaddingAndBoxOpacityAccurately() {
        // Controls hidden: uses configured bottom offset clamped to 2..25%
        assertEquals(0.09f, resolveSubtitleBottomPaddingFraction(bottomOffsetPercent = 9, isControlsVisible = false), 0.001f)
        assertEquals(0.22f, resolveSubtitleBottomPaddingFraction(bottomOffsetPercent = 22, isControlsVisible = false), 0.001f)
        assertEquals(0.02f, resolveSubtitleBottomPaddingFraction(bottomOffsetPercent = -5, isControlsVisible = false), 0.001f)

        // Controls visible: never drops below 16% HUD clearance, but respects higher custom offsets (e.g. 22%)
        assertEquals(0.16f, resolveSubtitleBottomPaddingFraction(bottomOffsetPercent = 9, isControlsVisible = true), 0.001f)
        assertEquals(0.22f, resolveSubtitleBottomPaddingFraction(bottomOffsetPercent = 22, isControlsVisible = true), 0.001f)

        // Box color alpha scales from 25%..100% when enabled, transparent when disabled
        assertEquals(android.graphics.Color.TRANSPARENT, resolveSubtitleBoxColor(backgroundEnabled = false, opacityPercent = 80))
        assertEquals(255, android.graphics.Color.alpha(resolveSubtitleBoxColor(backgroundEnabled = true, opacityPercent = 100)))
        assertEquals(127, android.graphics.Color.alpha(resolveSubtitleBoxColor(backgroundEnabled = true, opacityPercent = 50)))
    }

    @Test
    fun subtitleSheet_rendersPositionAndBoxOpacitySliders() {
        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleUseSystemStyle = false,
                        subtitleBackgroundEnabled = true,
                        subtitleBackgroundOpacityPercent = 85,
                        subtitleBottomOffsetPercent = 14
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = {},
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    initialTab = 2
                )
            }
        }

        composeRule.waitForIdle()

        composeRule.onNodeWithText("Box opacity").assertExists()
        composeRule.onNodeWithText("85%").assertExists()
        composeRule.onNodeWithText("Bottom offset").assertExists()
        composeRule.onNodeWithText("14%").assertExists()
    }

    @Test
    fun subtitleSheet_bitmapTracks_discloseImageBadgeAndStyleTabLimitation() {
        val pgsTrack = TrackInfo(
            id = "pgs-1",
            index = 0,
            label = "English",
            language = "en",
            isSelected = true,
            isSupported = true,
            mimeType = "application/pgs"
        )
        val vobsubTrack = TrackInfo(
            id = "vob-2",
            index = 1,
            label = "Director Commentary",
            language = "fr",
            isSelected = false,
            isSupported = true,
            mimeType = "application/vobsub"
        )

        composeRule.setContent {
            ApturaTheme {
                SubtitleSheet(
                    uiState = PlayerUiState(
                        activeSheet = PlayerSheet.Subtitle,
                        subtitleTracks = listOf(pgsTrack, vobsubTrack),
                        selectedSubtitleTrackIndex = 0
                    ),
                    onDismissRequest = {},
                    onSubtitleTrackSelected = {},
                    onSubtitleDelayChanged = {},
                    onImportSubtitleClick = {},
                    onSubtitleFontSizeChanged = {},
                    onSubtitleTextColorChanged = {},
                    onSubtitleBackgroundChanged = {},
                    initialTab = 0
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Embedded - English · Blu-ray PGS (Image)").assertExists()
        composeRule.onNodeWithText("Embedded - French · DVD VobSub (Image)").assertExists()

        // Switch to Style tab and verify image-based subtitle disclosure banner renders
        composeRule.onNodeWithText("Style").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Image subtitles active").assertExists()
        composeRule.onNodeWithText(
            "Blu-ray PGS tracks contain pre-rendered bitmap images. Font size, colors, background, and character set apply only to text subtitles."
        ).assertExists()
    }
}
