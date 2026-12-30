package org.aptura.player.ui.settings

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.ui.components.StableNavigationBars
import org.aptura.player.ui.components.StableStatusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.aptura.player.domain.model.DomainMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.media.CodecSupportReport
import org.aptura.player.core.media.DeviceCodecSupport
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.platform.AppVersion
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.theme.ThemeMode
import org.aptura.player.ui.components.isShortWindowHeight
import org.aptura.player.ui.library.MediaFormatters

/** How far (in dp) the large title has to scroll before the compact title bar has fully taken over. */
private const val TITLE_COLLAPSE_DP = 90

/** How long the row a search led to stays tinted. */
private const val SEARCH_TARGET_MS = 2_500L

/** Height of the compact bar's content row. The bar is drawn on top of the list, so it must cover exactly this. */
internal const val SETTINGS_TOP_BAR_HEIGHT_DP = 56

/**
 * The compact bar must be an opaque fill. A gradient that fades out inside the bar's own height lets the rows
 * scrolling underneath show through the back button and title (audit 2026-10-24).
 */
internal val SettingsTopBarBackground: Brush
    @Composable get() = SolidColor(ApturaColors.SurfaceBase)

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
    val showHiddenVideos = rememberDeviceUnlock(stringResource(R.string.settings_show_hidden_videos)) { hiddenVideosShown = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { hiddenVideosShown = false }
    if (hiddenVideosShown && hiddenVideos.isNotEmpty()) {
        HiddenVideosDialog(
            videos = hiddenVideos,
            onUnhide = onUnhideVideo,
            onUnhideAll = onRestoreHiddenVideos,
            onDismiss = { hiddenVideosShown = false }
        )
    }

    SettingsDialogHost(
        dialog = activeDialog,
        codecReport = codecReport,
        diagnosticMarkdown = diagnosticMarkdown,
        missingVideoCount = missingVideoCount,
        folderToRemove = pendingSafFolderToRemove,
        onDismiss = {
            activeDialog = null
            pendingSafFolderToRemove = null
        },
        onDeleteDiagnosticData = onDeleteDiagnosticData,
        onResetPlaybackDefaults = onResetPlaybackDefaults,
        onClearPlaybackHistory = onClearPlaybackHistory,
        onClearMissingVideos = onClearMissingVideos,
        onRemoveSafFolder = onRemoveSafFolder
    )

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
                when {
                    it.isAbout(R.string.settings_true_black) -> settings.themeMode != ThemeMode.LIGHT
                    it.isAbout(R.string.settings_hidden_videos) -> hiddenVideoCount > 0
                    it.isAbout(R.string.settings_missing_videos) -> missingVideoCount > 0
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
                        text = stringResource(R.string.common_settings),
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
                        ReadoutCell("${libraryStats.totalVideos}", stringResource(R.string.common_videos), Modifier.weight(1f))
                        ReadoutDivider()
                        ReadoutCell(MediaFormatters.formatRuntime(libraryStats.totalDurationMs), stringResource(R.string.settings_runtime), Modifier.weight(1f))
                        ReadoutDivider()
                        ReadoutCell(MediaFormatters.formatFileSize(libraryStats.totalSizeBytes), stringResource(R.string.settings_storage), Modifier.weight(1f))
                    }
                }
            }

            // Appearance
            item(key = "appearance", contentType = "section") {
                AppearanceSection(
                    settings = settings,
                    onUpdateThemeMode = onUpdateThemeMode,
                    onUpdateTrueBlack = onUpdateTrueBlack,
                    onUpdateAccentColor = onUpdateAccentColor
                )
            }

            // Playback (SCR-013)
            item(key = "playback", contentType = "section") {
                PlaybackSection(
                    settings = settings,
                    onUpdateSpeed = onUpdateSpeed,
                    onUpdateResizeMode = onUpdateResizeMode,
                    onUpdateSeekDelta = onUpdateSeekDelta,
                    onUpdateBackgroundAudio = onUpdateBackgroundAudio,
                    onUpdateSkipSilence = onUpdateSkipSilence,
                    onUpdateAutoAdvanceCountdown = onUpdateAutoAdvanceCountdown,
                    onUpdateDefaultAudioDelayMs = onUpdateDefaultAudioDelayMs,
                    onUpdateDecoderStrategy = onUpdateDecoderStrategy,
                    onDialog = { activeDialog = it }
                )
            }

            // Gestures & Controls (FEAT-06, FR-CTRL-005, FR-CTRL-008)
            item(key = "gestures", contentType = "section") {
                GesturesSection(
                    settings = settings,
                    onUpdateMatchVideoOrientation = onUpdateMatchVideoOrientation,
                    onUpdateSwapSwipeGestures = onUpdateSwapSwipeGestures,
                    onUpdateSwipeToSeekEnabled = onUpdateSwipeToSeekEnabled,
                    onUpdateDoubleTapToSeekEnabled = onUpdateDoubleTapToSeekEnabled,
                    onUpdateVolumeGestureEnabled = onUpdateVolumeGestureEnabled,
                    onUpdateBrightnessGestureEnabled = onUpdateBrightnessGestureEnabled,
                    onUpdateHoldFor2xSpeedEnabled = onUpdateHoldFor2xSpeedEnabled,
                    onUpdateHoldToUnlockEnabled = onUpdateHoldToUnlockEnabled
                )
            }

            // Library & Storage (SCR-014)
            item(key = "library", contentType = "section") {
                LibrarySection(
                    settings = settings,
                    onRescanClick = onRescanClick,
                    hasVideoAccess = hasVideoAccess,
                    isPartialVideoAccess = isPartialVideoAccess,
                    onVideoAccessClick = onVideoAccessClick,
                    onSelectMoreVideosClick = onSelectMoreVideosClick,
                    onAddFolderClick = onAddFolderClick,
                    hiddenVideoCount = hiddenVideoCount,
                    missingVideoCount = missingVideoCount,
                    cacheSizeBytes = cacheSizeBytes,
                    onRemoveFolderClick = { folder ->
                        pendingSafFolderToRemove = folder
                        activeDialog = SettingsDialog.REMOVE_SAF_FOLDER
                    },
                    onShowHiddenVideos = showHiddenVideos,
                    onClearCacheClick = {
                        onClearThumbnailCache()
                        cacheSizeBytes = 0L
                    },
                    onDialog = { activeDialog = it }
                )
            }

            // What Aptura keeps about what was watched, and a copy of it
            item(key = "data", contentType = "section") {
                HistorySection(
                    onExportBackup = onExportBackup,
                    onRestoreBackup = onRestoreBackup,
                    onDialog = { activeDialog = it }
                )
            }

            // Privacy & Transparency (SCR-015, SCR-016)
            item(key = "privacy", contentType = "section") {
                PrivacySection(
                    settings = settings,
                    onUpdatePrivateMode = onUpdatePrivateMode,
                    onDialog = { dialog ->
                        if (dialog == SettingsDialog.DIAGNOSTIC_REPORT) diagnosticMarkdown = null
                        activeDialog = dialog
                    }
                )
            }

            // Help & About (launch audit IMP-10): none of these is a privacy setting
            item(key = "about", contentType = "section") {
                AboutSection(
                    onReplayOnboardingClick = onReplayOnboardingClick,
                    onOpenLicensesClick = onOpenLicensesClick,
                    onDialog = { activeDialog = it }
                )
            }

            // Support Independent Development
            item(key = "support", contentType = "section") {
                SupportSection()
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
                description = stringResource(R.string.common_back),
                onClick = onBackClick,
                modifier = Modifier.align(Alignment.CenterStart)
            )
            Text(
                text = stringResource(R.string.common_settings),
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
                description = stringResource(R.string.settings_search_settings),
                onClick = { searching = true },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}
