package org.aptura.player.ui.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import kotlinx.coroutines.Dispatchers
import org.aptura.player.core.media.AudioTrackMetadata
import org.aptura.player.core.media.CodecSupportEntry
import org.aptura.player.core.media.CodecSupportReport
import org.aptura.player.core.media.MediaExtendedMetadata
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Audit PROD-G3: Verifies pre-playback "May not play here" compatibility badges, explanatory notice banners, and
 * direct "Open in another player" actions inside [MediaDetailsContent] before the user opens an unplayable file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaDetailsPlayabilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val baselineReport = CodecSupportReport(
        deviceLabel = "Pixel - Android 35",
        video = listOf(
            CodecSupportEntry("video/avc", "H.264 / AVC", "c2.exynos.h264.decoder", hardware = true),
            CodecSupportEntry("video/hevc", "H.265 / HEVC", "c2.exynos.hevc.decoder", hardware = true)
        ),
        audio = listOf(
            CodecSupportEntry("audio/mp4a-latm", "AAC", "c2.android.aac.decoder", hardware = false)
        ),
        ffmpegVersion = "Lavc63.1.102"
    )

    private fun sampleItem(uri: String = "content://media/external/video/media/101") = DomainMediaItem(
        uri = uri,
        title = "Archive_Film_2008.wmv",
        durationMs = 5_400_000L,
        sizeBytes = 1_200_000_000L,
        mimeType = "video/x-ms-wmv",
        width = 1920,
        height = 1080
    )

    @Test
    fun unsupportedVideoCodec_showsMayNotPlayHereBadgeAndOpenInAnotherPlayerAction() {
        var openExternalCount = 0
        var playCount = 0
        val metadata = MediaExtendedMetadata(
            videoCodec = "VC-1 / WMV",
            videoMime = "video/wvc1",
            audioTracks = listOf(AudioTrackMetadata(1, "AAC", 2, 48_000, mime = "audio/mp4a-latm")),
            inspected = true
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalThumbnailDecodeContext provides Dispatchers.Main.immediate,
                LocalDetailsLookupContext provides Dispatchers.Main.immediate,
                LocalDetailsCodecReport provides baselineReport,
                LocalDetailsMetadataOverride provides metadata
            ) {
                ApturaTheme {
                    MediaDetailsContent(
                        item = sampleItem(),
                        onClose = {},
                        onPlayClick = { playCount++ },
                        onOpenWithClick = { openExternalCount++ }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Both the header spec chip and the notice banner title surface "May not play here".
        composeRule.onAllNodesWithText("May not play here").assertCountEquals(2)
        composeRule.onNodeWithText(
            "This device has no VC-1 / WMV video decoder. Aptura uses your device's built-in video decoders only."
        ).assertExists()

        composeRule.onNodeWithText("Open in another player").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, openExternalCount)

        // Play remains non-blocking in case an OEM alias plays it.
        composeRule.onNodeWithText("Play").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, playCount)
    }

    @Test
    fun unsupportedAudioCodec_showsAudioWarningAndMarksAudioStreamUnsupported() {
        var openExternalCount = 0
        val metadata = MediaExtendedMetadata(
            videoCodec = "H.265 / HEVC",
            videoMime = "video/hevc",
            audioTracks = listOf(AudioTrackMetadata(1, "DTS", 6, 48_000, mime = "audio/vnd.dts")),
            inspected = true
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalThumbnailDecodeContext provides Dispatchers.Main.immediate,
                LocalDetailsLookupContext provides Dispatchers.Main.immediate,
                LocalDetailsCodecReport provides baselineReport,
                LocalDetailsMetadataOverride provides metadata
            ) {
                ApturaTheme {
                    MediaDetailsContent(
                        item = sampleItem(),
                        onClose = {},
                        onPlayClick = {},
                        onOpenWithClick = { openExternalCount++ }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("Audio may not play here").assertCountEquals(2)
        composeRule.onNodeWithText(
            "This device has no decoder for DTS audio. Video may play without sound."
        ).assertExists()
        composeRule.onNodeWithText("DTS · 5.1 Surround (6 ch) · 48.0 kHz · Not supported on this device").assertExists()

        composeRule.onNodeWithText("Open in another player").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, openExternalCount)
    }

    @Test
    fun supportedVideoAndAudio_showsNoCompatibilityWarning() {
        val metadata = MediaExtendedMetadata(
            videoCodec = "H.264 / AVC",
            videoMime = "video/avc",
            audioTracks = listOf(AudioTrackMetadata(1, "Dolby Digital (AC-3)", 6, 48_000, mime = "audio/ac3")),
            inspected = true
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalThumbnailDecodeContext provides Dispatchers.Main.immediate,
                LocalDetailsLookupContext provides Dispatchers.Main.immediate,
                LocalDetailsCodecReport provides baselineReport,
                LocalDetailsMetadataOverride provides metadata
            ) {
                ApturaTheme {
                    MediaDetailsContent(
                        item = sampleItem(),
                        onClose = {},
                        onPlayClick = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("May not play here").assertCountEquals(0)
        composeRule.onAllNodesWithText("Audio may not play here").assertCountEquals(0)
        composeRule.onAllNodesWithText("Open in another player").assertCountEquals(0)
    }
}
