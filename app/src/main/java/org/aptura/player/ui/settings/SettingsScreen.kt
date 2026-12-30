package org.aptura.player.ui.settings

import android.content.Intent
import android.widget.Toast
import org.aptura.player.core.platform.safeStartActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import org.aptura.player.ui.components.StableNavigationBars
import org.aptura.player.ui.components.StableStatusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.aptura.player.ui.player.TimingOffsetControl
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.aptura.player.domain.model.DomainMediaItem
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.media.CodecSupportEntry
import org.aptura.player.core.media.CodecSupportReport
import org.aptura.player.core.media.DeviceCodecSupport
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.playback.PlaybackSpeedOptions
import org.aptura.player.core.platform.AppVersion
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.DialogAlternative
import org.aptura.player.theme.ThemeMode
import org.aptura.player.ui.components.SpeedRail
import org.aptura.player.ui.components.isShortWindowHeight
import org.aptura.player.ui.library.MediaFormatters

private val ResizeModeChoices = listOf("Fit", "Fill", "Zoom", "16:9", "4:3")
private val SeekSteps = listOf(5, 10, 15, 30)
private val CountdownChoices = listOf(-1, 0, 5, 10, 15) // seconds: -1 is Off, 0 is Instant
private val DecoderChoices = listOf("Auto", "Hardware", "Software")

internal const val VIDEO_ACCESS_BUTTON_TAG = "settings_video_access_button"

/** How far (in dp) the large title has to scroll before the compact title bar has fully taken over. */
private const val TITLE_COLLAPSE_DP = 90

/** How long the row a search led to stays tinted. */
private const val SEARCH_TARGET_MS = 2_500L

/** The one public support address: here, in the privacy policy and on the store listing. */
internal const val SUPPORT_EMAIL = "tejasboricha225@gmail.com"

/** Height of the compact bar's content row. The bar is drawn on top of the list, so it must cover exactly this. */
internal const val SETTINGS_TOP_BAR_HEIGHT_DP = 56

/**
 * The compact bar must be an opaque fill. A gradient that fades out inside the bar's own height lets the rows
 * scrolling underneath show through the back button and title (audit 2026-10-24).
 */
internal val SettingsTopBarBackground: Brush
    @Composable get() = SolidColor(ApturaColors.SurfaceBase)

enum class SettingsDialog {
    DELETE_DIAGNOSTICS,
    RESET_PLAYBACK,
    CLEAR_HISTORY,
    CLEAR_MISSING,
    REMOVE_SAF_FOLDER,
    CODEC_SUPPORT,
    NOT_INCLUDED,
    PRIVACY_POLICY,
    DIAGNOSTIC_REPORT
}

/**
 * Settings Root Screen (SCR-013, SCR-014, SCR-015, SCR-016).
 * Unified configuration for playback preferences, storage statistics, diagnostics, and privacy proof.
 *
 * A large title that collapses into a compact bar, a library readout, and flat panels of settings. Option groups use
 * a selector switch (SettingsDesign.kt) instead of chips. Behaviour and callbacks are unchanged by the redesign.
 */
@Composable
fun SettingsScreen(
    settings: ApturaSettings,
    libraryStats: LibraryStatistics,
    onBackClick: () -> Unit,
    onUpdateSpeed: (Float) -> Unit,
    onUpdateResizeMode: (Int) -> Unit,
    onUpdateSeekDelta: (Int) -> Unit,
    onUpdateBackgroundAudio: (Boolean) -> Unit,
    onUpdateSkipSilence: (Boolean) -> Unit = {},
    onUpdateAutoAdvanceCountdown: (Int) -> Unit,
    onResetPlaybackDefaults: () -> Unit = {},
    onUpdateDefaultAudioDelayMs: (Long) -> Unit = {},
    onRescanClick: () -> Unit,
    onReplayOnboardingClick: () -> Unit,
    onOpenLicensesClick: () -> Unit = {},
    hasVideoAccess: Boolean = true,
    isPartialVideoAccess: Boolean = false,
    onVideoAccessClick: () -> Unit = {},
    onSelectMoreVideosClick: () -> Unit = onVideoAccessClick,
    onUpdateThemeMode: (ThemeMode) -> Unit = {},
    onUpdateTrueBlack: (Boolean) -> Unit = {},
    onUpdateAccentColor: (AccentColor) -> Unit = {},
    onUpdateDecoderStrategy: (Int) -> Unit = {},
    onClearThumbnailCache: () -> Unit = {},
    onAddFolderClick: () -> Unit = {},
    onRemoveSafFolder: (String) -> Unit = {},
    hiddenVideoCount: Int = 0,
    hiddenVideos: List<DomainMediaItem> = emptyList(),
    onUnhideVideo: (String) -> Unit = {},
    onRestoreHiddenVideos: () -> Unit = {},
    missingVideoCount: Int = 0,
    onClearMissingVideos: () -> Unit = {},
    onClearPlaybackHistory: () -> Unit = {},
    onExportBackup: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    onUpdatePrivateMode: (Boolean) -> Unit = {},
    onUpdateMatchVideoOrientation: (Boolean) -> Unit = {},
    onUpdateSwapSwipeGestures: (Boolean) -> Unit = {},
    onUpdateSwipeToSeekEnabled: (Boolean) -> Unit = {},
    onUpdateDoubleTapToSeekEnabled: (Boolean) -> Unit = {},
    onUpdateVolumeGestureEnabled: (Boolean) -> Unit = {},
    onUpdateBrightnessGestureEnabled: (Boolean) -> Unit = {},
    onUpdateHoldFor2xSpeedEnabled: (Boolean) -> Unit = {},
    onUpdateHoldToUnlockEnabled: (Boolean) -> Unit = {},
    onDeleteDiagnosticData: () -> Unit = { ApturaDiagnostics.clearAll() },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var activeDialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    var pendingSafFolderToRemove by rememberSaveable { mutableStateOf<String?>(null) }
    var diagnosticMarkdown by remember { mutableStateOf<String?>(null) }
    var codecReport by remember { mutableStateOf<CodecSupportReport?>(null) }
    var cacheSizeBytes by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        cacheSizeBytes = withContext(Dispatchers.IO) {
            ThumbnailRepository.getCacheSizeBytes(context)
        }
    }

    // Reading MediaCodecList is cheap but not free; do it off the main thread and only when the report is opened.
    LaunchedEffect(activeDialog) {
        // Built here and not on the tap, so the open dialog has its report again after the screen is recreated.
        if (activeDialog == SettingsDialog.DIAGNOSTIC_REPORT && diagnosticMarkdown == null) {
            diagnosticMarkdown = withContext(Dispatchers.IO) { ApturaDiagnostics.generateDiagnosticMarkdown(context) }
        }
        if (activeDialog == SettingsDialog.CODEC_SUPPORT && codecReport == null) {
            codecReport = withContext(Dispatchers.IO) { DeviceCodecSupport.report() }
        }
    }

    // Not saved with the screen, and closed when the app is left: only the phone's own lock may open this list.
    var hiddenVideosShown by remember { mutableStateOf(false) }
    val showHiddenVideos = rememberDeviceUnlock("Show hidden videos") { hiddenVideosShown = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { hiddenVideosShown = false }
    if (hiddenVideosShown && hiddenVideos.isNotEmpty()) {
        HiddenVideosDialog(
            videos = hiddenVideos,
            onUnhide = onUnhideVideo,
            onUnhideAll = onRestoreHiddenVideos,
            onDismiss = { hiddenVideosShown = false }
        )
    }

    if (activeDialog == SettingsDialog.NOT_INCLUDED) NotIncludedDialog(onDismiss = { activeDialog = null })

    if (activeDialog == SettingsDialog.CODEC_SUPPORT) {
        CodecSupportDialog(
            report = codecReport,
            onDismiss = { activeDialog = null }
        )
    }

    if (activeDialog == SettingsDialog.DIAGNOSTIC_REPORT) {
        val markdown = diagnosticMarkdown ?: ""
        @Suppress("DEPRECATION")
        val clipboard = LocalClipboardManager.current
        ApturaDialog(
            onDismissRequest = { activeDialog = null },
            icon = Icons.Default.Description,
            title = "Diagnostic report",
            message = "Review the redacted event log before sharing. File names, video titles, and personal paths are stripped.",
            confirmLabel = "Share",
            confirmEnabled = diagnosticMarkdown != null,
            onConfirm = {
                activeDialog = null
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                    putExtra(Intent.EXTRA_SUBJECT, "Aptura Redacted Diagnostic Report")
                    putExtra(Intent.EXTRA_TEXT, markdown)
                }
                context.safeStartActivity(
                    intent = shareIntent,
                    chooserTitle = "Export Diagnostic Report",
                    errorMessage = "No app available to export diagnostic report."
                )
            },
            alternative = DialogAlternative(
                label = "Copy report",
                onClick = {
                    clipboard.setText(AnnotatedString(markdown))
                    Toast.makeText(context, "Report copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            ),
            dismissLabel = "Close"
        ) {
            // As tall as the report: the dialog scrolls, so every line can be read before it is shared (BUG-09).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ApturaColors.SurfaceBase)
                    .border(1.dp, ApturaColors.BorderSubtle, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = diagnosticMarkdown?.ifBlank { "No events logged yet." } ?: "Preparing the report…",
                    style = ApturaTypography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    ),
                    color = ApturaColors.TextMediumEmphasis
                )
            }
        }
    }

    if (activeDialog == SettingsDialog.DELETE_DIAGNOSTICS) {
        ApturaDialog(
            onDismissRequest = { activeDialog = null },
            icon = Icons.Default.DeleteForever,
            title = "Delete diagnostic data?",
            message = "This erases the error log and crash reports Aptura keeps on this device. " +
                "Nothing was ever sent anywhere, and this can't be undone.",
            confirmLabel = "Delete",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                activeDialog = null
                onDeleteDiagnosticData()
                Toast.makeText(context, "Diagnostic data deleted", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (activeDialog == SettingsDialog.RESET_PLAYBACK) {
        ApturaDialog(
            onDismissRequest = { activeDialog = null },
            icon = Icons.Default.Refresh,
            title = "Reset playback defaults?",
            message = "This restores the default speed, aspect ratio, double-tap skip, gestures, background audio, " +
                "up next countdown, audio sync and decoder strategy. It also forgets the audio and subtitle languages you chose.",
            confirmLabel = "Reset",
            onConfirm = {
                activeDialog = null
                onResetPlaybackDefaults()
                Toast.makeText(context, "Playback defaults restored", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (activeDialog == SettingsDialog.CLEAR_HISTORY) {
        ApturaDialog(
            onDismissRequest = { activeDialog = null },
            icon = Icons.Default.History,
            title = "Clear watch history?",
            message = "This resets playback progress across all videos and empties Continue Watching. Your video files and bookmarks are not affected.",
            confirmLabel = "Clear",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                activeDialog = null
                onClearPlaybackHistory()
                Toast.makeText(context, "Watch history cleared", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (activeDialog == SettingsDialog.CLEAR_MISSING) {
        ApturaDialog(
            onDismissRequest = { activeDialog = null },
            icon = Icons.Default.DeleteOutline,
            title = "Remove missing videos?",
            message = "This removes $missingVideoCount missing video records from your library, including their saved playback progress and bookmarks. Files on disk are never deleted.",
            confirmLabel = "Remove",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                activeDialog = null
                onClearMissingVideos()
                Toast.makeText(context, "Missing videos removed", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (activeDialog == SettingsDialog.REMOVE_SAF_FOLDER && pendingSafFolderToRemove != null) {
        val folder = pendingSafFolderToRemove!!
        ApturaDialog(
            onDismissRequest = {
                activeDialog = null
                pendingSafFolderToRemove = null
            },
            icon = Icons.Default.Folder,
            title = "Remove folder from library?",
            message = "Videos in '${folderDisplayName(folder)}' will be removed from your library, together with their progress, favorites and bookmarks. Adding the folder again does not bring those back. Your files will not be deleted.",
            confirmLabel = "Remove",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                activeDialog = null
                onRemoveSafFolder(folder)
                pendingSafFolderToRemove = null
                Toast.makeText(context, "Folder removed from library", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (activeDialog == SettingsDialog.PRIVACY_POLICY) {
        ApturaDialog(
            onDismissRequest = { activeDialog = null },
            icon = Icons.Default.Security,
            title = "Privacy Policy",
            message = "Aptura is an offline video player that keeps everything on your phone and collects nothing:\n\n" +
                "• No Network Permission: Aptura does not request android.permission.INTERNET and cannot open any network connection.\n\n" +
                "• 100% On-Device: Your files, playback progress, bookmarks, and settings never leave your device.\n\n" +
                "• Zero Tracking: No analytics, crash reporting, advertising SDKs, or accounts.\n\n" +
                "• Scoped Storage: Aptura sees only the videos Android lets it read and folders you add yourself.\n\n" +
                "Questions: $SUPPORT_EMAIL",
            confirmLabel = "View on GitHub",
            onConfirm = {
                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura/blob/main/docs/PRIVACY.md"))
                context.safeStartActivity(intent, errorMessage = "No web browser found to open link")
            },
            dismissLabel = "Close"
        )
    }

    // The compact title bar fades in as the large title scrolls away. The scroll position is read inside the
    // graphicsLayer lambdas, so scrolling redraws the bar but never recomposes the screen.
    // On a short window (a phone held sideways) the large title would take a third of the screen above the first
    // setting, so there is no large title: the compact bar is simply always there, and the list starts under it.
    val shortWindow = isShortWindowHeight()
    val listState = rememberLazyListState()
    var searching by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf<SettingsEntry?>(null) }
    val barPx = with(LocalDensity.current) { (SETTINGS_TOP_BAR_HEIGHT_DP + 8).dp.roundToPx() }
    LaunchedEffect(target) {
        val entry = target ?: return@LaunchedEffect
        // The section first, clear of the title bar; then its row brings itself into view (RowText).
        val firstSection = if (shortWindow) 1 else 2 // after the statistics, and the large title when there is one
        listState.scrollToItem(firstSection + entry.section.ordinal, -barPx)
        kotlinx.coroutines.delay(SEARCH_TARGET_MS)
        target = null
    }
    val collapseTravelPx = with(LocalDensity.current) { TITLE_COLLAPSE_DP.dp.toPx() }
    val collapse = remember(listState, collapseTravelPx, shortWindow) {
        {
            if (shortWindow) {
                1f
            } else {
                val scrolled = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE
                (scrolled / collapseTravelPx).coerceIn(0f, 1f)
            }
        }
    }

    val statusTop = StableStatusBars.asPaddingValues().calculateTopPadding()
    val navPadding = StableNavigationBars.asPaddingValues()
    val navigationBottom = navPadding.calculateBottomPadding()
    val cutoutPadding = WindowInsets.displayCutout.asPaddingValues()
    val layoutDir = LocalLayoutDirection.current
    val horizontalStart = maxOf(navPadding.calculateStartPadding(layoutDir), cutoutPadding.calculateStartPadding(layoutDir))
    val horizontalEnd = maxOf(navPadding.calculateEndPadding(layoutDir), cutoutPadding.calculateEndPadding(layoutDir))

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ApturaColors.SurfaceBase),
        contentAlignment = Alignment.TopCenter
    ) {
        if (searching) {
            // Rows that are not on the screen right now can't be found either.
            val entries = SettingsEntries.filter {
                when (it.title) {
                    "True black" -> settings.themeMode != ThemeMode.LIGHT
                    "Hidden videos" -> hiddenVideoCount > 0
                    "Missing videos" -> missingVideoCount > 0
                    else -> true
                }
            }
            SettingsSearchPane(
                entries = entries,
                contentPadding = PaddingValues(start = horizontalStart, end = horizontalEnd, top = statusTop, bottom = navigationBottom),
                onPick = {
                    searching = false
                    target = it
                },
                onClose = { searching = false }
            )
            // In place of the list, not over it, so TalkBack and the keyboard can't reach what is behind.
            return@Box
        }

        CompositionLocalProvider(LocalSettingsTarget provides target?.title) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 600.dp)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp + horizontalStart,
                end = 16.dp + horizontalEnd,
                top = if (shortWindow) statusTop + SETTINGS_TOP_BAR_HEIGHT_DP.dp + 8.dp else statusTop,
                bottom = navigationBottom + 32.dp
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            if (!shortWindow) {
                item(key = "title", contentType = "title") {
                    Text(
                        text = "Settings",
                        style = ApturaTypography.displayLarge.copy(fontSize = 36.sp, lineHeight = 42.sp),
                        color = ApturaColors.TextHighEmphasis,
                        modifier = Modifier
                            .padding(top = 64.dp, start = 4.dp)
                            .semantics { heading() }
                    )
                }
            }

            item(key = "stats", contentType = "panel") {
                SettingsPanel {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReadoutCell("${libraryStats.totalVideos}", "Videos", Modifier.weight(1f))
                        ReadoutDivider()
                        ReadoutCell(MediaFormatters.formatRuntime(libraryStats.totalDurationMs), "Runtime", Modifier.weight(1f))
                        ReadoutDivider()
                        ReadoutCell(MediaFormatters.formatFileSize(libraryStats.totalSizeBytes), "Storage", Modifier.weight(1f))
                    }
                }
            }

            // Appearance
            item(key = "appearance", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Appearance")
                    SettingsPanel {
                        PickerRow(
                            title = "Theme",
                            subtitle = "System follows your device. Playback and its menus always stay dark.",
                            options = ThemeMode.entries.map { it.label },
                            selectedIndex = settings.themeMode.ordinal,
                            onSelect = { onUpdateThemeMode(ThemeMode.entries[it]) }
                        )
                        PanelDivider()
                        // Nothing would change with the theme pinned to Light.
                        if (settings.themeMode != ThemeMode.LIGHT) {
                            ToggleRow(
                                title = "True black",
                                subtitle = "A pure black background when the theme is dark",
                                checked = settings.trueBlack,
                                onCheckedChange = onUpdateTrueBlack
                            )
                            PanelDivider()
                        }
                        AccentPickerRow(
                            title = "Accent color",
                            subtitle = "Controls, selection and progress",
                            selected = settings.accentColor,
                            onSelect = onUpdateAccentColor
                        )
                    }
                }
            }

            // Playback (SCR-013)
            item(key = "playback", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Playback")
                    SettingsPanel {
                        // The same eight speeds the player offers, so any speed can also be the default.
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                            RowText("Default speed", "Every new video starts at this speed")
                            Spacer(Modifier.height(6.dp))
                            SpeedRail(
                                speeds = PlaybackSpeedOptions.all,
                                selectedSpeed = settings.defaultPlaybackSpeed,
                                onSelect = onUpdateSpeed,
                                label = "Default speed"
                            )
                        }
                        PanelDivider()
                        PickerRow(
                            title = "Default aspect ratio",
                            subtitle = null,
                            options = ResizeModeChoices,
                            selectedIndex = settings.defaultResizeMode.takeIf { it in ResizeModeChoices.indices } ?: 0,
                            onSelect = onUpdateResizeMode
                        )
                        PanelDivider()
                        PickerRow(
                            title = "Double-tap skip",
                            subtitle = "How far a double-tap on the video jumps",
                            options = SeekSteps.map { "${it}s" },
                            selectedIndex = SeekSteps.indexOf(settings.seekDeltaSeconds),
                            onSelect = { onUpdateSeekDelta(SeekSteps[it]) }
                        )
                        PanelDivider()
                        PickerRow(
                            title = "Up next countdown",
                            subtitle = "How long to wait before the next video starts",
                            options = CountdownChoices.map {
                                when (it) {
                                    -1 -> "Off"
                                    0 -> "Instant"
                                    else -> "${it}s"
                                }
                            },
                            selectedIndex = CountdownChoices.indexOf(settings.autoAdvanceCountdownSeconds).coerceAtLeast(0),
                            onSelect = { onUpdateAutoAdvanceCountdown(CountdownChoices[it]) }
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Background audio",
                            subtitle = "Keep listening when you switch apps or lock the screen",
                            checked = settings.backgroundAudioEnabled,
                            onCheckedChange = onUpdateBackgroundAudio
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Skip silence",
                            subtitle = "Automatically trim silent pauses and dead air during playback",
                            checked = settings.skipSilenceEnabled,
                            onCheckedChange = onUpdateSkipSilence
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Refresh,
                            title = "Reset playback defaults",
                            subtitle = "Speed, aspect ratio, skip, gestures, audio sync and decoder",
                            trailing = {
                                PillButton(
                                    text = "Reset",
                                    onClick = { activeDialog = SettingsDialog.RESET_PLAYBACK }
                                )
                            }
                        )
                        PanelDivider()
                        // Decoder Engine Strategy (FR-PLAY-003, Q13)
                        PickerRow(
                            title = "Default decoder",
                            subtitle = null,
                            options = DecoderChoices,
                            selectedIndex = settings.defaultDecoderStrategy.takeIf { it in DecoderChoices.indices } ?: -1,
                            onSelect = onUpdateDecoderStrategy,
                            footer = {
                                Column {
                                    AnimatedContent(
                                        targetState = settings.defaultDecoderStrategy,
                                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                                        label = "decoder-note"
                                    ) { strategy ->
                                        Text(
                                            text = "${decoderExplanation(strategy)}. A video you changed in the player keeps its own choice.",
                                            style = ApturaTypography.bodySmall,
                                            color = ApturaColors.TextMediumEmphasis,
                                            modifier = Modifier.padding(top = 12.dp)
                                        )
                                    }
                                }
                            }
                        )
                        PanelDivider()
                        // Default audio sync offset (APP-8)
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                            RowText(
                                title = "Default audio sync",
                                subtitle = "Global audio delay applied when a video has no per-video override"
                            )
                            Spacer(Modifier.height(8.dp))
                            TimingOffsetControl(
                                offsetMs = settings.defaultAudioDelayMs,
                                onOffsetChange = onUpdateDefaultAudioDelayMs,
                                rangeMs = 1000L,
                                stepMs = 50L,
                                earlierLabel = "Earlier",
                                laterLabel = "Later",
                                label = "Default audio sync",
                                describe = { ms ->
                                    when {
                                        ms == 0L -> "Sound and picture are in sync"
                                        ms > 0L -> "Sound plays ${ms} ms after the picture"
                                        else -> "Sound plays ${-ms} ms before the picture"
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Gestures & Controls (FEAT-06, FR-CTRL-005, FR-CTRL-008)
            item(key = "gestures", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Gestures & controls")
                    SettingsPanel {
                        ToggleRow(
                            title = "Match video orientation",
                            subtitle = "Automatically rotate screen to match video dimensions when playback begins",
                            checked = settings.matchVideoOrientation,
                            onCheckedChange = onUpdateMatchVideoOrientation
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Swap swipe sides",
                            subtitle = if (settings.swapSwipeGestures) "Volume on left, brightness on right" else "Brightness on left, volume on right",
                            checked = settings.swapSwipeGestures,
                            onCheckedChange = onUpdateSwapSwipeGestures
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Swipe to seek",
                            subtitle = "Swipe horizontally across the screen to scrub through video",
                            checked = settings.swipeToSeekEnabled,
                            onCheckedChange = onUpdateSwipeToSeekEnabled
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Double-tap to seek",
                            subtitle = "Double-tap left or right edge to skip backward or forward",
                            checked = settings.doubleTapToSeekEnabled,
                            onCheckedChange = onUpdateDoubleTapToSeekEnabled
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Volume gesture",
                            subtitle = "Swipe vertically to adjust media volume",
                            checked = settings.volumeGestureEnabled,
                            onCheckedChange = onUpdateVolumeGestureEnabled
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Brightness gesture",
                            subtitle = "Swipe vertically to adjust screen brightness",
                            checked = settings.brightnessGestureEnabled,
                            onCheckedChange = onUpdateBrightnessGestureEnabled
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Hold for 2x speed",
                            subtitle = "Press and hold anywhere on the screen during playback for 2x speed",
                            checked = settings.holdFor2xSpeedEnabled,
                            onCheckedChange = onUpdateHoldFor2xSpeedEnabled
                        )
                        PanelDivider()
                        ToggleRow(
                            title = "Hold to unlock",
                            subtitle = "Require touching and holding Unlock so palm contact or children don't exit Lock mode",
                            checked = settings.holdToUnlockEnabled,
                            onCheckedChange = onUpdateHoldToUnlockEnabled
                        )
                    }
                }
            }

            // Library & Storage (SCR-014)
            item(key = "library", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Library & storage")
                    SettingsPanel {
                        // Whether Aptura may list the videos on this device. It used to be answerable only in the first-run
                        // dialog, so there was no way to look at it, give it later or take it back.
                        ActionRow(
                            icon = Icons.Default.VideoLibrary,
                            title = "Video access",
                            subtitle = when {
                                isPartialVideoAccess -> "Selected videos only. You can pick more or allow all videos."
                                hasVideoAccess -> "Allowed. Aptura can list the videos on this device."
                                else -> "Not allowed. Aptura only sees videos you open or add."
                            },
                            trailing = {
                                PillButton(
                                    text = when {
                                        isPartialVideoAccess -> "Select more"
                                        hasVideoAccess -> "Manage"
                                        else -> "Allow"
                                    },
                                    onClick = if (isPartialVideoAccess) onSelectMoreVideosClick else onVideoAccessClick,
                                    modifier = Modifier.testTag(VIDEO_ACCESS_BUTTON_TAG)
                                )
                            }
                        )
                        PanelDivider()
                        // Custom Storage Folders (SAF - FR-LIB-005)
                        ActionRow(
                            icon = Icons.Default.Folder,
                            title = "Extra folders",
                            subtitle = "Folders and SD cards Aptura can't find on its own",
                            trailing = {
                                PillButton(
                                    text = "Add",
                                    onClick = onAddFolderClick,
                                    leading = {
                                        Icon(Icons.Default.Add, contentDescription = null, tint = ApturaColors.AccentPrimary, modifier = Modifier.size(16.dp))
                                    }
                                )
                            }
                        )
                        if (settings.persistedSafFolders.isNotEmpty()) {
                            Column(
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                settings.persistedSafFolders.forEach { folderUri ->
                                    FolderChip(
                                        name = folderDisplayName(folderUri),
                                        onRemove = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            pendingSafFolderToRemove = folderUri
                                            activeDialog = SettingsDialog.REMOVE_SAF_FOLDER
                                        }
                                    )
                                }
                            }
                        }
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Refresh,
                            title = "Rescan library",
                            subtitle = "Find new, renamed or moved videos",
                            onClick = {
                                onRescanClick()
                                Toast.makeText(context, "Scanning library for changes…", Toast.LENGTH_SHORT).show()
                            }
                        )
                        if (hiddenVideoCount > 0) {
                            PanelDivider()
                            ActionRow(
                                icon = Icons.Default.VisibilityOff,
                                title = "Hidden videos",
                                subtitle = "$hiddenVideoCount hidden from your library",
                                trailing = { PillButton("Show", showHiddenVideos) }
                            )
                        }
                        if (missingVideoCount > 0) {
                            PanelDivider()
                            ActionRow(
                                icon = Icons.Default.DeleteOutline,
                                title = "Missing videos",
                                subtitle = "$missingVideoCount no longer found on this device",
                                trailing = { PillButton("Remove all", onClick = { activeDialog = SettingsDialog.CLEAR_MISSING }, tint = ApturaColors.StatusError) }
                            )
                        }
                        PanelDivider()
                        // Thumbnail Cache Management (FR-LIB-022)
                        ActionRow(
                            icon = Icons.Default.DeleteSweep,
                            title = "Thumbnail cache",
                            subtitle = "${MediaFormatters.formatFileSize(cacheSizeBytes)} of preview images",
                            trailing = {
                                // Clearing a cache loses nothing (previews are rebuilt), so it is not painted as destructive.
                                PillButton(
                                    text = "Clear",
                                    onClick = {
                                        onClearThumbnailCache()
                                        cacheSizeBytes = 0L
                                    }
                                )
                            }
                        )
                    }
                }
            }

            // What Aptura keeps about what was watched, and a copy of it
            item(key = "data", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("History & backup")
                    SettingsPanel {
                        // Watch History Management (audit DATA-09)
                        ActionRow(
                            icon = Icons.Default.History,
                            title = "Watch history",
                            subtitle = "Playback progress and Continue Watching",
                            trailing = {
                                PillButton(
                                    text = "Clear",
                                    onClick = { activeDialog = SettingsDialog.CLEAR_HISTORY },
                                    tint = ApturaColors.StatusError
                                )
                            }
                        )
                        PanelDivider()
                        // Local Backup & Restore (FEAT-05)
                        ActionRow(
                            icon = Icons.Default.Description,
                            title = "Back up data",
                            subtitle = "Save settings, progress, and bookmarks to a JSON file",
                            trailing = {
                                PillButton(
                                    text = "Export",
                                    onClick = onExportBackup
                                )
                            }
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Refresh,
                            title = "Restore data",
                            subtitle = "Restore saved settings, progress, and bookmarks from a file",
                            trailing = {
                                PillButton(
                                    text = "Restore",
                                    onClick = onRestoreBackup
                                )
                            }
                        )
                    }
                }
            }

            // Privacy & Transparency (SCR-015, SCR-016)
            item(key = "privacy", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Privacy")
                    SettingsPanel {
                        // The one place the offline guarantee is stated. The build enforces it: the merged-manifest and
                        // dependency invariant tests fail if INTERNET or a telemetry SDK ever appears.
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = ApturaColors.StatusSuccess,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "100% offline and private",
                                    style = ApturaTypography.titleMedium,
                                    color = ApturaColors.TextHighEmphasis,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "No internet permission and no analytics. The build fails if either ever appears.",
                                    style = ApturaTypography.bodyMedium,
                                    color = ApturaColors.TextMediumEmphasis
                                )
                            }
                        }
                        PanelDivider()
                        // Screen Security / Private Mode (audit SEC-11)
                        ToggleRow(
                            title = "Screen security",
                            subtitle = "Block screenshots and hide app preview in Recent Apps",
                            checked = settings.isPrivateMode,
                            onCheckedChange = onUpdatePrivateMode
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Security,
                            title = "Privacy policy",
                            subtitle = "Zero data collection, 100% offline guarantee",
                            onClick = { activeDialog = SettingsDialog.PRIVACY_POLICY },
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Share,
                            title = "Share diagnostic report",
                            subtitle = "Review and export an error log with file names and personal details removed",
                            onClick = {
                                diagnosticMarkdown = null
                                activeDialog = SettingsDialog.DIAGNOSTIC_REPORT
                            },
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        // Delete Diagnostic Data (spec/14 §2): removes the on-device event log and crash reports.
                        ActionRow(
                            icon = Icons.Default.DeleteForever,
                            title = "Delete diagnostic data",
                            subtitle = "Erase the error log and crash reports kept on this device",
                            tint = ApturaColors.StatusError,
                            onClick = { activeDialog = SettingsDialog.DELETE_DIAGNOSTICS }
                        )
                    }
                }
            }

            // Help & About (launch audit IMP-10): none of these is a privacy setting
            item(key = "about", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Help & about")
                    SettingsPanel {
                        ActionRow(
                            icon = Icons.Default.Info,
                            title = "Welcome guide",
                            subtitle = "Gestures, tools and what stays private",
                            onClick = onReplayOnboardingClick,
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.AutoMirrored.Filled.HelpOutline,
                            title = "Help & feedback",
                            subtitle = "Questions, suggestions or bug reports directly to the developer",
                            onClick = {
                                val subject = "[Aptura Feedback] Query / Report - v${AppVersion.versionName(context)} (build ${AppVersion.versionCode(context)})"
                                val body = """
                                    [Please describe your issue, question, or suggestion here]


                                    ---------------------------------------------
                                    Category: [ Bug Report / Feature Request / General Question ]
                                    Video Format (if playback issue): [ e.g. MKV, MP4, 4K, Subtitles ]

                                    --- Diagnostic Info (Please do not edit) ---
                                    App: ${AppVersion.label(context)}
                                    Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}
                                    Android OS: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})
                                    ---------------------------------------------
                                """.trimIndent()
                                val encodedSubject = android.net.Uri.encode(subject)
                                val encodedBody = android.net.Uri.encode(body)
                                val mailtoUri = android.net.Uri.parse("mailto:$SUPPORT_EMAIL?subject=$encodedSubject&body=$encodedBody")
                                val mailIntent = Intent(Intent.ACTION_SENDTO, mailtoUri).apply {
                                    putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                                    putExtra(Intent.EXTRA_SUBJECT, subject)
                                    putExtra(Intent.EXTRA_TEXT, body)
                                }
                                context.safeStartActivity(
                                    mailIntent,
                                    chooserTitle = "Contact Developer",
                                    errorMessage = "Contact: $SUPPORT_EMAIL"
                                )
                            },
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Memory,
                            title = "Codec support",
                            subtitle = "Which video and audio formats this device can decode",
                            onClick = { activeDialog = SettingsDialog.CODEC_SUPPORT },
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Cast,
                            title = "Network drives, casting and TV",
                            subtitle = "What Aptura leaves out, and what to do instead",
                            onClick = { activeDialog = SettingsDialog.NOT_INCLUDED },
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        // LGPL-2.1 section 6: the notice that FFmpeg is used and its licence text, inside the app.
                        ActionRow(
                            icon = Icons.Default.Description,
                            title = "Open-source licences",
                            subtitle = "FFmpeg (LGPL), AndroidX Media and the libraries Aptura is built on",
                            onClick = onOpenLicensesClick,
                            trailing = { NavigationChevron() }
                        )
                        PanelDivider()
                        ActionRow(
                            icon = Icons.Default.Code,
                            title = "Source code",
                            subtitle = "Public Apache-2.0 repository on GitHub",
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura"))
                                context.safeStartActivity(intent, errorMessage = "No web browser found to open link")
                            },
                            trailing = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = ApturaColors.TextLowEmphasis,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }

            // Support Independent Development
            item(key = "support", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Support Aptura")
                    SettingsPanel {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Favorite,
                                    contentDescription = null,
                                    tint = ApturaColors.StatusError,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = "Support Independent Development",
                                    style = ApturaTypography.titleMedium,
                                    color = ApturaColors.TextHighEmphasis,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Aptura is 100% free, offline, and private with zero ads or tracking. Support independent development by starring the repository on GitHub or sharing the app with friends.",
                                style = ApturaTypography.bodyMedium,
                                color = ApturaColors.TextMediumEmphasis
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                PillButton(
                                    text = "Star on GitHub",
                                    onClick = {
                                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura"))
                                        context.safeStartActivity(intent, errorMessage = "No web browser found to open link")
                                    },
                                    leading = {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = null,
                                            tint = ApturaColors.AccentPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                                PillButton(
                                    text = "Share app",
                                    onClick = {
                                        val sendIntent = Intent().apply {
                                            action = Intent.ACTION_SEND
                                            putExtra(Intent.EXTRA_TEXT, "Check out Aptura - a 100% offline, privacy-first Android video player with no internet permission: https://github.com/TejuBoricha/Aptura")
                                            type = "text/plain"
                                        }
                                        context.safeStartActivity(
                                            sendIntent,
                                            chooserTitle = "Share Aptura",
                                            errorMessage = "No app found to share link"
                                        )
                                    },
                                    leading = {
                                        Icon(
                                            imageVector = Icons.Default.Share,
                                            contentDescription = null,
                                            tint = ApturaColors.AccentPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            item(key = "footer", contentType = "footer") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = AppVersion.label(LocalContext.current),
                            style = ApturaTypography.labelMedium,
                            color = ApturaColors.TextLowEmphasis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Media3 · Jetpack Compose · Room",
                        style = ApturaTypography.labelSmall,
                        color = ApturaColors.TextLowEmphasis
                    )
                }
            }
        }
        }

        // Compact title bar: an opaque strip exactly as tall as the back button/title row. It fades in with the
        // scroll, then hides everything that scrolls beneath it; the hairline makes the edge deliberate instead of
        // letting half-faded content show through the title (the previous gradient faded out inside the strip).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(statusTop + SETTINGS_TOP_BAR_HEIGHT_DP.dp)
                .graphicsLayer { alpha = collapse() }
                .background(SettingsTopBarBackground)
                .testTag("settings_compact_bar")
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(ApturaColors.BorderSubtle)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusTop)
                .height(SETTINGS_TOP_BAR_HEIGHT_DP.dp)
                .padding(
                    start = 8.dp + horizontalStart,
                    end = 8.dp + horizontalEnd
                )
        ) {
            CircleIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                description = "Back",
                onClick = onBackClick,
                modifier = Modifier.align(Alignment.CenterStart)
            )
            Text(
                text = "Settings",
                style = ApturaTypography.headlineMedium,
                color = ApturaColors.TextHighEmphasis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { alpha = collapse() }
                    // Normally the large title is the heading and this one only appears visually, so TalkBack skips it.
                    // With no large title (a short window) this is the heading.
                    .then(if (shortWindow) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics { })
            )
            CircleIconButton(
                icon = Icons.Default.Search,
                description = "Search settings",
                onClick = { searching = true },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}

// ---- pieces specific to this screen -----------------------------------------------------------------------------

@Composable
private fun FolderChip(name: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ApturaColors.SurfaceRecessed)
            .border(1.dp, ApturaColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.FolderOpen,
            contentDescription = null,
            tint = ApturaColors.TextMediumEmphasis,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = name,
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextHighEmphasis,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Remove folder" }
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = null,
                tint = ApturaColors.StatusError,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun folderDisplayName(folderUri: String): String = try {
    android.net.Uri.decode(folderUri).substringAfterLast(':').substringAfterLast('/').ifBlank { folderUri }
} catch (_: Throwable) {
    folderUri
}

/**
 * Honest capability sheet: what this device can decode, and why video is platform-only.
 * The report is copyable because it is the first thing a support conversation needs.
 */
@Composable
private fun CodecSupportDialog(report: CodecSupportReport?, onDismiss: () -> Unit) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.Memory,
        title = "Codec support",
        message = "Aptura plays video with this device's own decoders. If a format is missing below, the player " +
            "offers to open the video in another app.",
        confirmLabel = "Copy report",
        confirmEnabled = report != null,
        onConfirm = {
            report?.let {
                clipboard.setText(AnnotatedString(it.toPlainText()))
                Toast.makeText(context, "Codec report copied", Toast.LENGTH_SHORT).show()
            }
        },
        dismissLabel = "Close"
    ) {
        Text(
            text = report?.deviceLabel ?: "Reading decoder list\u2026",
            style = ApturaTypography.labelMedium,
            color = ApturaColors.TextLowEmphasis,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(14.dp))
        if (report != null) {
            CodecSection(title = "Video", entries = report.video)
            Spacer(modifier = Modifier.height(16.dp))
            CodecSection(title = "Audio", entries = report.audio)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = report.ffmpegStatusLine(),
                style = ApturaTypography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = ApturaColors.TextMediumEmphasis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = CodecSupportReport.FFMPEG_NOTE,
                style = ApturaTypography.bodySmall,
                color = ApturaColors.TextLowEmphasis
            )
        }
    }
}

@Composable
private fun CodecSection(title: String, entries: List<CodecSupportEntry>) {
    Text(
        text = title.uppercase(),
        style = ApturaTypography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
        color = ApturaColors.TextLowEmphasis
    )
    Spacer(modifier = Modifier.height(6.dp))
    if (entries.isEmpty()) {
        Text(
            text = "None reported",
            style = ApturaTypography.bodySmall,
            color = ApturaColors.TextLowEmphasis
        )
        return
    }
    entries.forEach { entry ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.label,
                    style = ApturaTypography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = ApturaColors.TextHighEmphasis
                )
                Text(
                    text = entry.decoderName,
                    style = ApturaTypography.labelSmall,
                    color = ApturaColors.TextLowEmphasis,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = if (entry.hardware) {
                    ApturaColors.StatusSuccess.copy(alpha = 0.12f)
                } else {
                    ApturaColors.SurfaceElevated3
                }
            ) {
                Text(
                    text = if (entry.hardware) "Hardware" else "Software",
                    style = ApturaTypography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                    color = if (entry.hardware) ApturaColors.StatusSuccess else ApturaColors.TextMediumEmphasis,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

private fun decoderExplanation(strategy: Int): String = when (strategy) {
    1 -> "Hardware only: fastest and coolest, but a format without a hardware decoder won't play"
    2 -> "Software: slower and uses more battery, but can rescue a video the hardware decoder garbles"
    else -> "Auto: hardware first, then software if the hardware decoder fails"
}
