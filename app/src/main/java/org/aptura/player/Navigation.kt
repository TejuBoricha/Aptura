package org.aptura.player

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import org.aptura.player.theme.ApturaColors
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.core.net.toUri
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.core.backup.ApturaBackupCoordinator
import org.aptura.player.core.backup.BackupFile
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.DiagnosticStore
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.platform.AccessReply
import org.aptura.player.core.platform.MediaAccessLevel
import org.aptura.player.core.platform.PermissionHelper
import org.aptura.player.core.platform.appDetailsSettingsIntent
import org.aptura.player.core.platform.rememberVideoAccessLevel
import org.aptura.player.core.platform.replyToVideoAccessRequest
import org.aptura.player.core.platform.AppVersion
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.playback.PlayerManager
import org.aptura.player.data.repository.MediaRepositoryImpl
import org.aptura.player.data.repository.PlaylistRepositoryImpl
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.ui.library.LibrarySortOrder
import org.aptura.player.ui.library.LibraryViewPrefs
import org.aptura.player.ui.library.MediaDetailsRoute
import org.aptura.player.ui.library.MediaFormatters
import org.aptura.player.ui.library.MediaLibraryScreen
import org.aptura.player.ui.library.MediaLibraryUiState
import org.aptura.player.ui.library.MediaLibraryViewModel
import org.aptura.player.ui.library.NowPlaying
import org.aptura.player.ui.library.NowPlayingActions
import org.aptura.player.ui.library.buildPlayQueueRequest
import org.aptura.player.ui.library.showMainThreadToast
import org.aptura.player.ui.onboarding.OnboardingScreen
import org.aptura.player.ui.player.PlayerScreen
import org.aptura.player.ui.player.PlayerUiState
import org.aptura.player.ui.player.PlayerViewModel
import org.aptura.player.ui.playlist.AddToPlaylistHost
import org.aptura.player.ui.playlist.PlaylistRoute
import org.aptura.player.ui.playlist.PlaylistsRoute
import org.aptura.player.ui.playlist.PlaylistsViewModel
import org.aptura.player.ui.settings.LicensesScreen
import org.aptura.player.ui.settings.RestoreBackupDialog
import org.aptura.player.ui.settings.SettingsScreen
import org.aptura.player.ui.settings.restoreFailureText
import org.aptura.player.ui.settings.restoreSummaryText
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ApturaTheme
import org.aptura.player.theme.ApturaWindowChrome
import org.aptura.player.theme.ThemeMode
import org.aptura.player.core.platform.safeStartActivity
import org.aptura.player.theme.themeModeForRoute

/**
 * Single back-navigation policy used by the system Back gesture/button *and* the top-bar arrow.
 * Leaving the player by any route must pause playback and persist the position (audit P0-02);
 * previously only the arrow did, so system Back left the video playing under the library.
 */
internal fun handleBack(backStack: MutableList<NavKey>, onPlayerDismissed: () -> Unit) {
    popBackStack(backStack, onPlayerDismissed)
}

internal fun popBackStack(backStack: MutableList<NavKey>, onPlayerDismissed: (() -> Unit)? = null) {
    if (backStack.size <= 1) return
    if (backStack.lastOrNull() is PlayerKey) {
        onPlayerDismissed?.invoke()
    }
    backStack.removeLastOrNull()
}

internal fun navigateSingleTop(backStack: MutableList<NavKey>, key: NavKey) {
    if (backStack.lastOrNull() != key) {
        backStack.add(key)
    }
}

/** What the library's bar shows: the video the player holds, or null once its queue is empty. */
internal fun nowPlayingIn(state: PlayerUiState): NowPlaying? = NowPlaying(
    uri = state.videoUri,
    title = state.videoTitle,
    isPlaying = state.isPlaying,
    isAudioOnly = state.isAudioOnly
).takeIf { state.queueItems.isNotEmpty() && state.videoUri.isNotBlank() }

/**
 * Leaves the welcome guide: back to Settings when it was replayed from there, otherwise on to the library.
 *
 * On a first launch, and on the first one after an update, the guide is the only screen. [popBackStack] never removes
 * the only screen, so there the library takes the guide's place; popping it left people stuck on the last page.
 * Does nothing when the guide is not on top, so a second tap while it slides away cannot close another screen.
 */
internal fun leaveGuide(backStack: MutableList<NavKey>) {
    if (backStack.lastOrNull() != Onboarding) return
    if (backStack.size == 1) backStack[0] = MediaLibrary else popBackStack(backStack)
}

/**
 * Where the app starts: the welcome guide on the first launch, the library afterwards. Storage access does not matter
 * here: the guide used to be skipped whenever access was already granted (a reinstall, a device that pre-grants), and
 * since "seen" was only recorded inside the permission flow, those users never saw it at all.
 *
 * The guide is also shown once after an update: [lastSeenGuideVersion] records the build the user last finished it on,
 * so a new [currentVersionCode] means there is something new to explain. A stored 0 is a build from before versions
 * were recorded; those installs adopt the current version silently instead of being treated as an update.
 */
internal fun startDestinationFor(
    onboardingCompleted: Boolean,
    lastSeenGuideVersion: Int = 0,
    currentVersionCode: Int = 0
): NavKey = when {
    !onboardingCompleted -> Onboarding
    lastSeenGuideVersion == 0 -> MediaLibrary
    currentVersionCode > 0 && lastSeenGuideVersion != currentVersionCode -> Onboarding
    else -> MediaLibrary
}

/**
 * Decides the start destination only AFTER the persisted settings have loaded. It used to be computed from the
 * default `ApturaSettings()` (onboardingCompleted = false) on the very first frame, so users who had chosen
 * "Continue without access" were sent back through onboarding on every cold start (audit P1-03).
 */
@Composable
internal fun StartDestinationGate(
    settingsFlow: Flow<ApturaSettings>,
    currentVersionCode: Int = 0,
    content: @Composable (initialSettings: ApturaSettings, startKey: NavKey) -> Unit
) {
    val loaded by produceState<ApturaSettings?>(initialValue = null, settingsFlow) {
        value = settingsFlow.first()
    }
    val initialSettings = loaded
    if (initialSettings == null) {
        Box(modifier = Modifier.fillMaxSize().background(ApturaColors.SurfaceBase))
        return
    }
    val startKey = remember(
        initialSettings.onboardingCompleted,
        initialSettings.lastSeenGuideVersion,
        currentVersionCode
    ) {
        startDestinationFor(
            onboardingCompleted = initialSettings.onboardingCompleted,
            lastSeenGuideVersion = initialSettings.lastSeenGuideVersion,
            currentVersionCode = currentVersionCode
        )
    }
    content(initialSettings, startKey)
}

@Composable
fun MainNavigation(
    // Called once the saved theme is the one on screen (see FirstFrameGate).
    onThemeApplied: () -> Unit = {},
    initialLaunchUri: String? = null,
    onLaunchUriConsumed: () -> Unit = {},
    // The playback notification was tapped: show the player for the video that is loaded (audit FUNC-05).
    showPlayerRequested: Boolean = false,
    onShowPlayerHandled: () -> Unit = {},
    // The launcher shortcut or the widget was tapped: go on with the last video (launch audit ADD-09).
    continueWatchingRequested: Boolean = false,
    onContinueWatchingHandled: () -> Unit = {},
    isPipMode: Boolean = false,
    // Devices without the PiP feature (some TVs and low-end tablets) must not show a control that can never work.
    pipSupported: Boolean = true,
    // Large screens (tablets/foldables sw >= 600dp) hide the orientation toggle (UX-08).
    orientationSupported: Boolean = true,
    onEnterPip: () -> Unit = {},
    onPlayerRouteActiveChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val settingsRepository = remember { ApturaSettingsRepository(context) }
    val currentVersionCode = remember(context) { AppVersion.versionCode(context) }

    // The app theme is applied here, above the start-destination gate, so the loading frame and every screen share it.
    // A null flow value means "settings not read yet": follow the system until the real choice arrives. The player
    // is always dark, but it wraps itself in its own theme (see the PlayerKey entry), so a light library and the dark
    // player can be on screen together during a transition and each keeps its own colours.
    val themeSettings by settingsRepository.settingsFlow
        .collectAsStateWithLifecycle<ApturaSettings?>(initialValue = null)

    // Runs after the composition that has the saved theme is applied, so the frame that follows is drawn with it.
    if (themeSettings != null) SideEffect(onThemeApplied)

    ApturaTheme(
        themeMode = themeSettings?.themeMode ?: ThemeMode.SYSTEM,
        accentColor = themeSettings?.accentColor ?: AccentColor.CYAN,
        trueBlack = themeSettings?.trueBlack == true
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            StartDestinationGate(
                settingsFlow = settingsRepository.settingsFlow,
                currentVersionCode = currentVersionCode
            ) { initialSettings, startKey ->
                AppNavHost(
                    settingsRepository = settingsRepository,
                    initialSettings = initialSettings,
                    startKey = startKey,
                    currentVersionCode = currentVersionCode,
                    initialLaunchUri = initialLaunchUri,
                    onLaunchUriConsumed = onLaunchUriConsumed,
                    showPlayerRequested = showPlayerRequested,
                    onShowPlayerHandled = onShowPlayerHandled,
                    continueWatchingRequested = continueWatchingRequested,
                    onContinueWatchingHandled = onContinueWatchingHandled,
                    isPipMode = isPipMode,
                    pipSupported = pipSupported,
                    orientationSupported = orientationSupported,
                    onEnterPip = onEnterPip,
                    onPlayerRouteActiveChanged = onPlayerRouteActiveChanged
                )
            }
        }
    }
}

@Composable
private fun AppNavHost(
    settingsRepository: ApturaSettingsRepository,
    initialSettings: ApturaSettings,
    startKey: NavKey,
    currentVersionCode: Int,
    initialLaunchUri: String?,
    onLaunchUriConsumed: () -> Unit,
    showPlayerRequested: Boolean,
    onShowPlayerHandled: () -> Unit,
    continueWatchingRequested: Boolean,
    onContinueWatchingHandled: () -> Unit,
    isPipMode: Boolean,
    pipSupported: Boolean,
    orientationSupported: Boolean,
    onEnterPip: () -> Unit,
    onPlayerRouteActiveChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val settings by settingsRepository.settingsFlow.collectAsStateWithLifecycle(initialValue = initialSettings)

    // Installs from before the guide recorded a version adopt the current build silently. Without this, the first
    // launch after updating to this build would look like an update and replay the guide for everyone.
    LaunchedEffect(settings.onboardingCompleted, settings.lastSeenGuideVersion, currentVersionCode) {
        if (settings.onboardingCompleted && settings.lastSeenGuideVersion == 0 && currentVersionCode > 0) {
            settingsRepository.setLastSeenGuideVersion(currentVersionCode)
        }
    }

    val database = remember { ApturaDatabase.getInstance(context) }
    val mediaRepository = remember {
        MediaRepositoryImpl(database.mediaItemDao(), database.bookmarkDao(), context.applicationContext, database = database)
    }
    val libraryViewModel: MediaLibraryViewModel = viewModel {
        MediaLibraryViewModel(
            mediaRepository,
            scanActivity = MediaScanScheduler.isScanning(context.applicationContext),
            // The sort the user last picked, so the library opens the way it was left.
            initialSort = LibrarySortOrder.entries.firstOrNull { it.name == initialSettings.librarySortName }
        )
    }

    val playlistRepository = remember { PlaylistRepositoryImpl(database.playlistDao(), database.mediaItemDao()) }
    val playlistsViewModel: PlaylistsViewModel = viewModel { PlaylistsViewModel(playlistRepository) }

    val playbackController = remember { PlayerManager.getOrCreate(context) }
    // The effects belong to the player's audio session, not to this screen: the player's owner creates them, keeps them
    // on the session while the player lives, and releases them with it. The view model borrows them, so swiping the task
    // away while a video plays no longer drops the equalizer, bass and virtualizer (audit FUNC-05). They used to be built
    // here with `remember`, so every Activity recreation leaked another set of system audio effects.
    val audioEnhancement = remember { PlayerManager.getOrCreateAudioEnhancement(context) }
    val playerViewModel: PlayerViewModel = viewModel {
        PlayerViewModel(
            playbackController,
            mediaRepository,
            audioEnhancementController = audioEnhancement,
            settingsRepository = settingsRepository,
            ownsAudioEnhancement = false,
            loadSavedQueue = PlayerManager.savedQueue(context)::load
        )
    }

    val backStack = rememberNavBackStack(startKey)

    // Whether Aptura may list the videos, as the system says now: read again every time the app comes back to the front,
    // so access given or taken away in the system's settings is noticed without closing and opening the app.
    var videoAccessLevel by rememberVideoAccessLevel()
    val hasVideoAccess = videoAccessLevel != MediaAccessLevel.NONE
    val hostActivity = context as? Activity

    // Permission Request Launcher (SCR-001)
    val permissionContract = remember { ActivityResultContracts.RequestMultiplePermissions() }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = permissionContract
    ) { _ ->
        // The system's own answer decides, not the reply the dialog sent back: on the phone where the library stayed
        // empty after access was granted, the reply was what had not arrived.
        val level = PermissionHelper.getMediaAccessLevel(context)
        val granted = level != MediaAccessLevel.NONE
        videoAccessLevel = level
        libraryViewModel.setMediaAccessLevel(level)
        val canAskAgain = hostActivity != null && PermissionHelper.getRequiredPermissions().any { permission ->
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(hostActivity, permission)
        }
        when (replyToVideoAccessRequest(granted, canAskAgain)) {
            AccessReply.GRANTED -> {
                if (level == MediaAccessLevel.LIMITED) {
                    MediaScanScheduler.scheduleScansAfterAccessGranted(context)
                }
                coroutineScope.launch {
                    settingsRepository.setOnboardingCompleted(true)
                    settingsRepository.setLastSeenGuideVersion(currentVersionCode)
                }
                leaveGuide(backStack)
            }
            AccessReply.DENIED -> Unit
            AccessReply.OPEN_SETTINGS -> {
                // The system no longer shows its dialog; its settings page is the only place left to allow it.
                Toast.makeText(context, "Allow video access in the app's permissions", Toast.LENGTH_LONG).show()
                context.safeStartActivity(appDetailsSettingsIntent(context), errorMessage = "Unable to open system settings")
            }
        }
    }

    // The library follows the access, and a grant or upgrade starts a scan, wherever it came from (the dialog, or the
    // system's settings). Not on the first look: the scan at process start covers an app that already had access.
    ObserveVideoAccessTransitions(
        videoAccessLevel = videoAccessLevel,
        onAccessLevelChanged = { libraryViewModel.setMediaAccessLevel(it) },
        onAccessExpanded = { MediaScanScheduler.scheduleScansAfterAccessGranted(context) }
    )

    var isExternalLaunch by rememberSaveable { mutableStateOf(initialLaunchUri != null) }

    // SAF Document File Picker Launcher (Limited Storage Mode, SCR-012)
    // Single-file one-off picks use transient URI grants rather than consuming Android's persisted URI quota (audit DAT-10).
    val filePickerContract = remember { ActivityResultContracts.OpenDocument() }
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = filePickerContract
    ) { uri ->
        if (uri != null) {
            val uriString = uri.toString()
            isExternalLaunch = false
            playerViewModel.loadAndPlay(uriString)
            navigateSingleTop(backStack, PlayerKey(uriString))
        }
    }

    // SAF Directory Tree Picker Launcher (Custom Storage Folders & SD Card, FR-LIB-005)
    val folderPickerContract = remember { ActivityResultContracts.OpenDocumentTree() }
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = folderPickerContract
    ) { treeUri ->
        if (treeUri != null) {
            var permissionGranted = false
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                permissionGranted = true
            } catch (_: Exception) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    permissionGranted = true
                } catch (e: Exception) {
                    ApturaDiagnostics.logEvent(
                        code = EventCode.EV_006,
                        payload = mapOf("action" to "takePersistableUriPermission_tree", "error" to e.javaClass.simpleName)
                    )
                }
            }
            if (permissionGranted) {
                coroutineScope.launch {
                    settingsRepository.addSafFolder(treeUri.toString())
                    MediaScanScheduler.scheduleImmediateScan(context)
                }
            }
        }
    }

    // Synchronize active route with MainActivity so PiP only triggers while Player is active (F-04)
    val isPlayerRouteActive = backStack.lastOrNull() is PlayerKey
    // The bars' icons and the window background follow the screen on top. They are read here, in the same pass that
    // reads the back stack, so they change with the route and not a frame later. This scope sits outside the
    // player's own theme, so these colours are the app's.
    val appBackground = ApturaColors.SurfaceBase
    ApturaWindowChrome(
        darkScreen = isPlayerRouteActive || ApturaColors.IsDark,
        background = if (isPlayerRouteActive) Color.Black else appBackground
    )
    LaunchedEffect(isPlayerRouteActive) {
        onPlayerRouteActiveChanged(isPlayerRouteActive)
    }

    // Handle initial ACTION_VIEW launch intent (F-17: replace existing PlayerKey if already on player route)
    LaunchedEffect(initialLaunchUri) {
        if (initialLaunchUri != null) {
            isExternalLaunch = true
            playerViewModel.loadAndPlay(initialLaunchUri)
            if (backStack.lastOrNull() is PlayerKey) {
                popBackStack(backStack)
            }
            navigateSingleTop(backStack, PlayerKey(initialLaunchUri))
            onLaunchUriConsumed()
        }
    }

    // The notification's tap. The route only shows the video the player has loaded; it never loads or restarts one.
    LaunchedEffect(showPlayerRequested) {
        if (showPlayerRequested) {
            isExternalLaunch = false
            val key = playerKeyToShow(
                requested = true,
                currentVideoUri = playbackController.playbackQueue.value.currentItem?.uri,
                topOfStack = backStack.lastOrNull()
            )
            if (key != null) navigateSingleTop(backStack, key)
            onShowPlayerHandled()
        }
    }

    // The launcher shortcut and the widget. Before the welcome guide is finished there is nothing to go on with, and the
    // guide must not be covered. With nothing started, the app simply opens.
    LaunchedEffect(continueWatchingRequested) {
        if (!continueWatchingRequested) return@LaunchedEffect
        val library = if (settings.onboardingCompleted) mediaRepository.getAllVideos().first() else emptyList()
        when (val next = continueWatchingStep(library, playbackController.playbackQueue.value.currentItem?.uri)) {
            null -> Unit
            is ContinueWatchingStep.ShowLoaded -> {
                isExternalLaunch = false
                if (!playbackController.player.isPlaying) playerViewModel.togglePlayPause()
                playerKeyToShow(requested = true, currentVideoUri = next.uri, topOfStack = backStack.lastOrNull())
                    ?.let { navigateSingleTop(backStack, it) }
            }
            is ContinueWatchingStep.Resume -> {
                isExternalLaunch = false
                val request = buildPlayQueueRequest(next.video, library)
                playerViewModel.resumeQueue(request.items, request.startIndex)
                if (backStack.lastOrNull() is PlayerKey) popBackStack(backStack)
                navigateSingleTop(backStack, PlayerKey(next.video.uri))
            }
        }
        onContinueWatchingHandled()
    }

    LaunchedEffect(backStack.lastOrNull()) {
        if (backStack.lastOrNull() !is PlayerKey) {
            isExternalLaunch = false
        }
    }

    val activity = context as? Activity
    val dismissPlayerAndResetOrientation: () -> Unit = {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        playerViewModel.onPlayerDismissed(staysInApp = !isExternalLaunch)
        if (isExternalLaunch) {
            isExternalLaunch = false
            activity?.finish()
        }
    }

    NavDisplay(
        backStack = backStack,
        onBack = { handleBack(backStack, dismissPlayerAndResetOrientation) },
        transitionSpec = { appTransition() },
        popTransitionSpec = { appPopTransition() },
        predictivePopTransitionSpec = { swipeEdge -> appPredictivePopTransition(swipeEdge) },
        entryProvider = entryProvider {
            entry<Onboarding> {
                // Finishing (by the button or by skipping) counts as seen, so the guide does not return next launch.
                val finishGuide: () -> Unit = {
                    coroutineScope.launch {
                        settingsRepository.setOnboardingCompleted(true)
                        settingsRepository.setLastSeenGuideVersion(currentVersionCode)
                    }
                    leaveGuide(backStack)
                }
                // The library page of the guide shows the person's own videos when there are enough of them (the replay
                // from Settings), and drawn samples otherwise (the first run, before anything is scanned).
                val libraryForGuide by libraryViewModel.uiState.collectAsStateWithLifecycle()
                OnboardingScreen(
                    libraryState = libraryForGuide as? MediaLibraryUiState.Success,
                    hasStorageAccess = hasVideoAccess,
                    seekDeltaSeconds = settings.seekDeltaSeconds,
                    onRequestPermissionClick = {
                        permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
                    },
                    onContinueWithoutPermissionClick = {
                        libraryViewModel.setPermissionDenied(true)
                        finishGuide()
                    },
                    onFinishClick = finishGuide,
                    // Reaching the last page counts as having seen the guide, even if the app is closed right there.
                    onReachedLastPage = {
                        coroutineScope.launch {
                            settingsRepository.setOnboardingCompleted(true)
                            settingsRepository.setLastSeenGuideVersion(currentVersionCode)
                        }
                    }
                )
            }

            entry<MediaLibrary> {
                val uiState by libraryViewModel.uiState.collectAsStateWithLifecycle()
                // Read off the main thread: the crash log is a file.
                var pendingCrash by remember { mutableStateOf<DiagnosticStore.StoredCrash?>(null) }
                LaunchedEffect(Unit) {
                    pendingCrash = withContext(Dispatchers.IO) { ApturaDiagnostics.pendingCrashNotice() }
                }
                val playerState by playerViewModel.uiState.collectAsStateWithLifecycle()
                val playerPosition = playerViewModel.positionState.collectAsStateWithLifecycle()
                val nowPlaying by remember { derivedStateOf { nowPlayingIn(playerState) } }
                val openNowPlaying: () -> Unit = {
                    nowPlaying?.let { playing ->
                        isExternalLaunch = false
                        if (!playing.isPlaying) playerViewModel.togglePlayPause()
                        navigateSingleTop(backStack, PlayerKey(playing.uri))
                    }
                }
                MediaLibraryScreen(
                    uiState = uiState,
                    nowPlaying = nowPlaying,
                    nowPlayingProgress = {
                        MediaFormatters.calculateProgressFraction(playerPosition.value.currentPositionMs, playerState.durationMs)
                    },
                    nowPlayingActions = NowPlayingActions(
                        onOpen = openNowPlaying,
                        // A video needs its picture, so Play goes back to the player; sound alone is played from here.
                        onTogglePlay = {
                            if (nowPlaying?.let { it.isAudioOnly || it.isPlaying } == true) playerViewModel.togglePlayPause() else openNowPlaying()
                        },
                        onClose = playerViewModel::closePlayback
                    ),
                    showCrashNotice = pendingCrash != null,
                    onShareCrashDetails = {
                        pendingCrash?.let { crash ->
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Aptura Redacted Diagnostic Report")
                                putExtra(Intent.EXTRA_TEXT, ApturaDiagnostics.generateDiagnosticMarkdown(context))
                            }
                            context.safeStartActivity(shareIntent, "Share crash details")
                            ApturaDiagnostics.acknowledgeCrash(crash.name)
                        }
                        pendingCrash = null
                    },
                    onDismissCrashNotice = {
                        pendingCrash?.let { ApturaDiagnostics.acknowledgeCrash(it.name) }
                        pendingCrash = null
                    },
                    showSettingsResetNotice = settings.wasResetByCorruption,
                    onDismissSettingsResetNotice = {
                        coroutineScope.launch {
                            settingsRepository.acknowledgeSettingsReset()
                        }
                    },
                    onVideoClick = { item, items ->
                        isExternalLaunch = false
                        val request = buildPlayQueueRequest(item, items)
                        playerViewModel.playQueue(request.items, request.startIndex)
                        navigateSingleTop(backStack, PlayerKey(item.uri))
                    },
                    onResumeVideo = { item, items ->
                        isExternalLaunch = false
                        val request = buildPlayQueueRequest(item, items)
                        playerViewModel.resumeQueue(request.items, request.startIndex)
                        navigateSingleTop(backStack, PlayerKey(item.uri))
                    },
                    onPlayAudioOnly = { item, items ->
                        isExternalLaunch = false
                        val request = buildPlayQueueRequest(item, items)
                        playerViewModel.playQueue(request.items, request.startIndex, audioOnly = true)
                        navigateSingleTop(backStack, PlayerKey(item.uri))
                    },
                    onShowDetails = { item ->
                        if (backStack.lastOrNull() is MediaDetailsKey) {
                            popBackStack(backStack)
                        }
                        navigateSingleTop(backStack, MediaDetailsKey(item.uri))
                    },
                    onSearchQueryChanged = libraryViewModel::onSearchQueryChanged,
                    onFolderSelected = libraryViewModel::onFolderSelected,
                    onSortOrderChanged = { order ->
                        libraryViewModel.onSortOrderChanged(order)
                        coroutineScope.launch { settingsRepository.updateLibrarySortName(order.name) }
                    },
                    viewPrefs = LibraryViewPrefs(
                        layout = settings.libraryLayout,
                        density = settings.libraryDensity,
                        detail = settings.libraryDetail,
                        folderLayout = settings.folderLayout
                    ),
                    onViewPrefsChanged = { new ->
                        // Only what changed is written, so a tap on a layout button is one small edit.
                        coroutineScope.launch {
                            if (new.layout != settings.libraryLayout) settingsRepository.updateLibraryLayout(new.layout)
                            if (new.density != settings.libraryDensity) settingsRepository.updateLibraryDensity(new.density)
                            if (new.detail != settings.libraryDetail) settingsRepository.updateLibraryDetail(new.detail)
                            if (new.folderLayout != settings.folderLayout) settingsRepository.updateFolderLayout(new.folderLayout)
                        }
                    },
                    onRefresh = {
                        libraryViewModel.onRefresh {
                            MediaScanScheduler.scheduleImmediateScan(context)
                        }
                    },
                    onSettingsClick = {
                        navigateSingleTop(backStack, Settings)
                    },
                    onOpenPlaylists = { navigateSingleTop(backStack, PlaylistsKey) },
                    onAddToPlaylist = playlistsViewModel::choosePlaylistFor,
                    onOpenFilePicker = {
                        filePickerLauncher.launch(arrayOf("video/*"))
                    },
                    onRequestPermission = {
                        permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
                    },
                    onOpenAppSettings = {
                        context.safeStartActivity(appDetailsSettingsIntent(context), errorMessage = "Unable to open system settings")
                    },
                    onRemoveVideo = { uri ->
                        playerViewModel.closePlaybackOf(uri)
                        libraryViewModel.hideVideo(uri)
                    },
                    onUnhideVideo = libraryViewModel::unhideVideo,
                    onToggleFavorite = libraryViewModel::setVideoFavorite,
                    onVideoDeleted = { uri ->
                        playerViewModel.closePlaybackOf(uri)
                        libraryViewModel.onVideoDeleted(uri)
                    },
                    onVideoMovedAway = libraryViewModel::onVideoMovedAway,
                    onResetProgress = libraryViewModel::resetVideoProgress,
                    onRestoreProgress = libraryViewModel::restoreVideoProgress,
                    onRenameVideo = libraryViewModel::renameVideo,
                    onRemoveMissingVideo = libraryViewModel::removeMissingVideo,
                    onAddFolderClick = { folderPickerLauncher.launch(null) },
                    onPlayNext = { videoItem ->
                        playerViewModel.playNext(videoItem)
                        android.widget.Toast.makeText(context, "Will play next: ${videoItem.title}", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    onAddToQueue = { videoItem ->
                        playerViewModel.addToQueue(videoItem)
                        android.widget.Toast.makeText(context, "Added to queue: ${videoItem.title}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                )
            }

            entry<PlaylistsKey> {
                PlaylistsRoute(
                    viewModel = playlistsViewModel,
                    repository = playlistRepository,
                    onBackClick = { popBackStack(backStack) },
                    onOpen = { id -> navigateSingleTop(backStack, PlaylistKey(id)) }
                )
            }

            entry<PlaylistKey> { key ->
                PlaylistRoute(
                    playlistId = key.playlistId,
                    viewModel = playlistsViewModel,
                    repository = playlistRepository,
                    onPlay = { items, index ->
                        isExternalLaunch = false
                        playerViewModel.playQueue(items, index)
                        navigateSingleTop(backStack, PlayerKey(items[index].uri))
                    },
                    // Asked for by the page itself when its playlist is gone, so only the page on top may be closed.
                    onBackClick = { if (backStack.lastOrNull() == key) popBackStack(backStack) }
                )
            }

            entry<MediaDetailsKey> { detailsKey ->
                MediaDetailsRoute(
                    initialVideoUri = detailsKey.videoUri,
                    libraryViewModel = libraryViewModel,
                    onClose = { popBackStack(backStack) },
                    onPlayVideo = { item, domainItems, audioOnly ->
                        isExternalLaunch = false
                        val request = buildPlayQueueRequest(item, domainItems)
                        playerViewModel.playQueue(request.items, request.startIndex, audioOnly = audioOnly)
                        navigateSingleTop(backStack, PlayerKey(item.uri))
                    },
                    onPlayNext = playerViewModel::playNext,
                    onAddToQueue = playerViewModel::addToQueue
                )
            }

            entry<Settings> {
                val libraryStats by remember(mediaRepository) {
                    mediaRepository.observeLibraryStatistics()
                }.collectAsStateWithLifecycle(initialValue = LibraryStatistics())

                val exportBackupContract = remember { ActivityResultContracts.CreateDocument("application/json") }
                val exportBackupLauncher = rememberLauncherForActivityResult(
                    contract = exportBackupContract
                ) { uri ->
                    if (uri != null) {
                        coroutineScope.launch {
                            try {
                                val mediaItems = withContext(Dispatchers.IO) { database.mediaItemDao().getAllVideosRaw() }
                                val bookmarks = withContext(Dispatchers.IO) { database.bookmarkDao().getAllBookmarksRaw() }
                                val playlists = ApturaBackupCoordinator.playlistsOf(database)
                                withContext(Dispatchers.IO) {
                                    // "wt" empties the file first, so a longer old backup leaves no tail behind.
                                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                                    ApturaBackupCoordinator.exportToStream(stream, settings, mediaItems, bookmarks, playlists)
                                }
                                showMainThreadToast(context, "Backup exported successfully", Toast.LENGTH_SHORT)
                            } catch (e: Exception) {
                                ApturaDiagnostics.logEvent(
                                    code = EventCode.EV_006,
                                    payload = mapOf("action" to "exportBackup", "error" to e.javaClass.simpleName)
                                )

                                showMainThreadToast(context, "Export failed", Toast.LENGTH_LONG)
                            }
                        }
                    }
                }

                // Picking a file only reads and checks it. Nothing changes until the person confirms.
                var backupToConfirm by remember { mutableStateOf<BackupFile?>(null) }
                val onRestoreFailed: (Exception) -> Unit = { e ->
                    ApturaDiagnostics.logEvent(
                        code = EventCode.EV_006,
                        payload = mapOf("action" to "restoreBackup", "error" to e.javaClass.simpleName)
                    )
                    showMainThreadToast(context, restoreFailureText(e), Toast.LENGTH_LONG)
                }

                val restoreBackupContract = remember { ActivityResultContracts.OpenDocument() }
                val restoreBackupLauncher = rememberLauncherForActivityResult(
                    contract = restoreBackupContract
                ) { uri ->
                    if (uri != null) {
                        coroutineScope.launch {
                            try {
                                backupToConfirm = withContext(Dispatchers.IO) {
                                    ApturaBackupCoordinator.readBackup(context.contentResolver.openInputStream(uri))
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                onRestoreFailed(e)
                            }
                        }
                    }
                }

                backupToConfirm?.let { backup ->
                    RestoreBackupDialog(
                        videoCount = backup.videoCount,
                        bookmarkCount = backup.bookmarkCount,
                        hasSettings = backup.hasSettings,
                        exportedAtMs = backup.exportedAtMs,
                        onConfirm = {
                            backupToConfirm = null
                            coroutineScope.launch {
                                try {
                                    val summary = ApturaBackupCoordinator.restore(backup, settingsRepository, database)
                                    if (summary.settingsRestored) playerViewModel.reloadAudioEffects()
                                    if (summary.videosWaiting > 0) MediaScanScheduler.scheduleImmediateScan(context)
                                    showMainThreadToast(context, restoreSummaryText(summary), Toast.LENGTH_LONG)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    onRestoreFailed(e)
                                }
                            }
                        },
                        onDismiss = { backupToConfirm = null }
                    )
                }

                val hiddenVideos by libraryViewModel.hiddenVideos.collectAsStateWithLifecycle()
                val hiddenVideoCount by libraryViewModel.hiddenVideoCount.collectAsStateWithLifecycle()
                val missingVideoCount by libraryViewModel.missingVideoCount.collectAsStateWithLifecycle()
                SettingsScreen(
                    settings = settings,
                    libraryStats = libraryStats,
                    hiddenVideoCount = hiddenVideoCount,
                    hiddenVideos = hiddenVideos,
                    onUnhideVideo = libraryViewModel::unhideVideo,
                    onRestoreHiddenVideos = libraryViewModel::restoreHiddenVideos,
                    missingVideoCount = missingVideoCount,
                    onClearMissingVideos = libraryViewModel::clearMissingVideos,
                    onClearPlaybackHistory = {
                        libraryViewModel.clearAllPlaybackHistory()
                        coroutineScope.launch { PlayerManager.savedQueue(context).clear() } // it says what was watched too
                    },
                    onExportBackup = {
                        exportBackupLauncher.launch(ApturaBackupCoordinator.defaultBackupFileName())
                    },
                    onRestoreBackup = {
                        restoreBackupLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
                    },
                    onUpdatePrivateMode = { enabled ->
                        coroutineScope.launch { settingsRepository.updatePrivateMode(enabled) }
                    },
                    onUpdateMatchVideoOrientation = { enabled ->
                        coroutineScope.launch { settingsRepository.updateMatchVideoOrientation(enabled) }
                    },
                    onUpdateSwapSwipeGestures = { swap ->
                        coroutineScope.launch { settingsRepository.updateSwapSwipeGestures(swap) }
                    },
                    onUpdateSwipeToSeekEnabled = { enabled ->
                        coroutineScope.launch { settingsRepository.updateSwipeToSeekEnabled(enabled) }
                    },
                    onUpdateDoubleTapToSeekEnabled = { enabled ->
                        coroutineScope.launch { settingsRepository.updateDoubleTapToSeekEnabled(enabled) }
                    },
                    onUpdateVolumeGestureEnabled = { enabled ->
                        coroutineScope.launch { settingsRepository.updateVolumeGestureEnabled(enabled) }
                    },
                    onUpdateBrightnessGestureEnabled = { enabled ->
                        coroutineScope.launch { settingsRepository.updateBrightnessGestureEnabled(enabled) }
                    },
                    onUpdateHoldFor2xSpeedEnabled = { enabled ->
                        coroutineScope.launch { settingsRepository.updateHoldFor2xSpeedEnabled(enabled) }
                    },
                    onUpdateHoldToUnlockEnabled = { enabled ->
                        coroutineScope.launch { settingsRepository.updateHoldToUnlockEnabled(enabled) }
                    },
                    onBackClick = { popBackStack(backStack) },
                    onUpdateSpeed = { speed ->
                        coroutineScope.launch { settingsRepository.updateDefaultPlaybackSpeed(speed) }
                    },
                    onUpdateResizeMode = { mode ->
                        coroutineScope.launch { settingsRepository.updateDefaultResizeMode(mode) }
                    },
                    onUpdateSeekDelta = { delta ->
                        coroutineScope.launch { settingsRepository.updateSeekDeltaSeconds(delta) }
                    },
                    onUpdateBackgroundAudio = { bg ->
                        coroutineScope.launch { settingsRepository.updateBackgroundAudioEnabled(bg) }
                    },
                    onUpdateSkipSilence = { enabled ->
                        coroutineScope.launch { settingsRepository.updateSkipSilenceEnabled(enabled) }
                    },
                    onUpdateAutoAdvanceCountdown = { cd ->
                        coroutineScope.launch { settingsRepository.updateAutoAdvanceCountdown(cd) }
                    },
                    onResetPlaybackDefaults = {
                        coroutineScope.launch { settingsRepository.resetPlaybackDefaults() }
                    },
                    onUpdateDefaultAudioDelayMs = { delay ->
                        coroutineScope.launch { settingsRepository.updateDefaultAudioDelayMs(delay) }
                    },
                    onRescanClick = {
                        MediaScanScheduler.scheduleImmediateScan(context)
                        android.widget.Toast.makeText(context, "Scanning library for videos…", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    onReplayOnboardingClick = {
                        navigateSingleTop(backStack, Onboarding)
                    },
                    onOpenLicensesClick = {
                        navigateSingleTop(backStack, OpenSourceLicenses)
                    },
                    hasVideoAccess = hasVideoAccess,
                    isPartialVideoAccess = videoAccessLevel == MediaAccessLevel.LIMITED,
                    onVideoAccessClick = {
                        if (hasVideoAccess) {
                            // Allowed: the page where it can be taken back or changed.
                            context.safeStartActivity(appDetailsSettingsIntent(context), errorMessage = "Unable to open system settings")
                        } else {
                            permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
                        }
                    },
                    onSelectMoreVideosClick = {
                        permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
                    },
                    onUpdateDecoderStrategy = { strategy ->
                        // The Settings screen edits the DEFAULT; the player picks it up from the settings flow.
                        coroutineScope.launch { settingsRepository.updateDefaultDecoderStrategy(strategy) }
                    },
                    onUpdateThemeMode = { mode ->
                        coroutineScope.launch { settingsRepository.updateThemeMode(mode) }
                    },
                    onUpdateTrueBlack = { enabled ->
                        coroutineScope.launch { settingsRepository.updateTrueBlack(enabled) }
                    },
                    onUpdateAccentColor = { accent ->
                        coroutineScope.launch { settingsRepository.updateAccentColor(accent) }
                    },
                    onClearThumbnailCache = {
                        coroutineScope.launch(Dispatchers.IO) {
                            try {
                                ThumbnailRepository.clearCache(context)
                            } catch (e: Exception) {
                                ApturaDiagnostics.logEvent(
                                    code = EventCode.EV_008,
                                    payload = mapOf("action" to "clearThumbnailCache", "error" to e.javaClass.simpleName)
                                )
                            }
                        }
                    },
                    onAddFolderClick = { folderPickerLauncher.launch(null) },
                    onRemoveSafFolder = { folderUriStr ->
                        try {
                            context.contentResolver.releasePersistableUriPermission(
                                folderUriStr.toUri(),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            )
                        } catch (_: Exception) {
                            try {
                                context.contentResolver.releasePersistableUriPermission(
                                    folderUriStr.toUri(),
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            } catch (e: Exception) {
                                ApturaDiagnostics.logEvent(
                                    code = EventCode.EV_006,
                                    payload = mapOf("action" to "releasePersistableUriPermission", "error" to e.javaClass.simpleName)
                                )
                            }
                        }
                        coroutineScope.launch {
                            settingsRepository.removeSafFolder(folderUriStr)
                            mediaRepository.removeVideosByUriPrefix(folderUriStr)
                            MediaScanScheduler.scheduleImmediateScan(context)
                        }
                    }
                )
            }

            entry<OpenSourceLicenses> {
                LicensesScreen(onBackClick = { popBackStack(backStack) })
            }

            entry<PlayerKey>(metadata = PlayerRouteMetadata) { playerKey ->
                // Playback is a dark room whatever the app theme is. The theme is scoped to this entry, so the
                // library beneath it (a transition, a predictive back swipe) keeps the app's own colours.
                ApturaTheme(
                    themeMode = themeModeForRoute(isPlayerRouteActive = true, appThemeMode = settings.themeMode),
                    accentColor = settings.accentColor
                ) {
                    PlayerRouteFrame(closingColor = appBackground) {
                        LaunchedEffect(playerKey.videoUri) {
                            playerViewModel.openRouteVideo(playerKey.videoUri)
                        }

                        val uiState by playerViewModel.uiState.collectAsStateWithLifecycle()

                        // Check for recently downloaded subtitles when returning to the app from external search
                        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                        androidx.compose.runtime.DisposableEffect(lifecycleOwner, uiState.cleanSearchQuery) {
                            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                                    // The process can be killed any time after this; make sure the position is on disk.
                                    playerViewModel.persistProgress()
                                }
                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && uiState.cleanSearchQuery.isNotBlank()) {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        try {
                                            val recent = org.aptura.player.data.repository.SidecarSubtitleDetector.findRecentDownloads(
                                                context = context,
                                                searchQuery = uiState.cleanSearchQuery
                                            )
                                            if (recent.isNotEmpty()) {
                                                withContext(Dispatchers.Main) {
                                                    playerViewModel.setRecentDownloadedSubtitle(recent.first())
                                                }
                                            }
                                        } catch (e: Exception) {
                                            ApturaDiagnostics.logEvent(
                                                code = EventCode.EV_015,
                                                payload = mapOf("action" to "findRecentDownloads", "error" to e.javaClass.simpleName)
                                            )
                                        }
                                    }
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(observer)
                            }
                        }

                        val positionState = playerViewModel.positionState.collectAsStateWithLifecycle()
                        val playbackStatsState = playerViewModel.playbackStats.collectAsStateWithLifecycle()

                        PlayerScreen(
                            uiState = uiState,
                            positionProvider = { positionState.value },
                            statsProvider = { playbackStatsState.value },
                            player = playbackController.player,
                            isPipMode = isPipMode,
                            pipSupported = pipSupported,
                            orientationSupported = orientationSupported,
                            onEnterPip = onEnterPip,
                            onBackClick = { handleBack(backStack, dismissPlayerAndResetOrientation) },
                            onPlayPauseClick = playerViewModel::togglePlayPause,
                            onSeekRelative = { delta -> playerViewModel.seekRelative(delta) },
                            onSeekRelativeWithSide = playerViewModel::seekRelative,
                            onHorizontalSwipeSeekStart = playerViewModel::onHorizontalSwipeSeekStart,
                            onHorizontalSwipeSeek = playerViewModel::onHorizontalSwipeSeek,
                            onHorizontalSwipeSeekCommit = playerViewModel::onHorizontalSwipeSeekCommit,
                            onHorizontalSwipeSeekCancel = playerViewModel::onHorizontalSwipeSeekCancel,
                            onTriggerLockHint = playerViewModel::triggerLockHint,
                            onTwoFingerTap = playerViewModel::togglePlayPause,
                            onScrubStart = playerViewModel::onScrubStart,
                            onScrubMove = playerViewModel::onScrubMove,
                            onScrubEnd = playerViewModel::onScrubEnd,
                            onControlsVisibilityToggle = playerViewModel::toggleControlsVisibility,
                            onKeyboardNavigation = playerViewModel::showControls,
                            onLockToggle = playerViewModel::toggleLock,
                            onSpeedSelected = playerViewModel::setPlaybackSpeed,
                            onResetSpeedToDefault = playerViewModel::resetSpeedToDefault,
                            onStartHoldSpeed = playerViewModel::startHoldSpeedBoost,
                            onEndHoldSpeed = playerViewModel::endHoldSpeedBoost,
                            onResizeModeToggle = playerViewModel::toggleResizeMode,
                            onResizeModeSelected = playerViewModel::setResizeMode,
                            onResetResizeModeToDefault = playerViewModel::resetResizeModeToDefault,
                            onSpeedSheetVisible = playerViewModel::setSpeedSheetVisible,
                            onAudioSheetVisible = playerViewModel::setAudioSheetVisible,
                            onSubtitleSheetVisible = playerViewModel::setSubtitleSheetVisible,
                            onAudioTrackSelected = playerViewModel::selectAudioTrack,
                            onSubtitleTrackSelected = playerViewModel::selectSubtitleTrack,
                            onVolumePercentChanged = playerViewModel::setVolumePercent,
                            onBrightnessPercentChanged = playerViewModel::setBrightnessPercent,
                            onRetryPlayback = playerViewModel::retryPlayback,
                            onAccessibilityPolicyChanged = playerViewModel::setAccessibilityControlsPolicy,
                            onPlayModeToggle = playerViewModel::togglePlayMode,
                            onSkipNext = playerViewModel::skipToNext,
                            onSkipPrevious = playerViewModel::skipToPrevious,
                            onAdvancedSheetVisible = playerViewModel::setAdvancedSheetVisible,
                            onSubtitleDelayChanged = playerViewModel::setSubtitleDelay,
                            onAudioDelayChanged = playerViewModel::setAudioDelay,
                            onApplyAudioDelayToAll = playerViewModel::applyAudioDelayToAllVideos,
                            onResetAudioDelayToDefault = playerViewModel::resetAudioDelayToDefault,
                            onStartSleepTimer = playerViewModel::startSleepTimer,
                            onCancelSleepTimer = playerViewModel::cancelSleepTimer,
                            onExtendSleepTimer = playerViewModel::extendSleepTimer,
                            onSleepAtEndOfVideo = playerViewModel::startSleepAtEndOfVideo,
                            onDelayStepChanged = playerViewModel::setDelayStep,
                            onEqualizerEnabledChanged = playerViewModel::setEqualizerEnabled,
                            onEqualizerPresetSelected = playerViewModel::setEqualizerPreset,
                            onEqualizerBandChanged = playerViewModel::setEqualizerBandLevel,
                            onBassBoostChanged = playerViewModel::setBassBoost,
                            onVirtualizerChanged = playerViewModel::setVirtualizer,
                            onLoudnessBoostChanged = playerViewModel::setLoudnessBoost,
                            onContrastChanged = playerViewModel::setContrast,
                            onSaturationChanged = playerViewModel::setSaturation,
                            onNightModeToggle = { enabled -> playerViewModel.setNightMode(enabled) },
                            onNightModeWarmthChanged = { warmth -> playerViewModel.setNightMode(true, warmth) },
                            onRotationChanged = playerViewModel::setRotationDegrees,
                            onMirrorToggle = { playerViewModel.toggleMirrorFlip() },
                            onResetPictureAdjustment = playerViewModel::resetPictureAdjustments,
                            onSetAbPointA = playerViewModel::setAbPointA,
                            onSetAbPointB = playerViewModel::setAbPointB,
                            onClearAbRepeat = playerViewModel::clearAbRepeat,
                            onStepFrame = playerViewModel::stepFrame,
                            onCancelAutoAdvance = playerViewModel::cancelAutoAdvance,
                            onPlayNextImmediately = playerViewModel::playNextImmediately,
                            onExternalSubtitleSelected = { uri, mimeType, label ->
                                playerViewModel.addExternalSubtitle(uri.toString(), mimeType, label)
                            },
                            onRemoveExternalSubtitle = playerViewModel::removeExternalSubtitle,
                            onSubtitleFontSizeChanged = playerViewModel::setSubtitleFontSize,
                            onSubtitleTextColorChanged = playerViewModel::setSubtitleTextColor,
                            onSubtitleBackgroundChanged = playerViewModel::setSubtitleBackgroundEnabled,
                            onSubtitleBackgroundOpacityChanged = playerViewModel::setSubtitleBackgroundOpacityPercent,
                            onSubtitleBottomOffsetChanged = playerViewModel::setSubtitleBottomOffsetPercent,
                            onSubtitleUseSystemStyleChanged = playerViewModel::setSubtitleUseSystemStyle,
                            onSubtitleEncodingChanged = playerViewModel::setSubtitleEncoding,
                            onAddBookmark = playerViewModel::addBookmark,
                            onDeleteBookmark = playerViewModel::deleteBookmark,
                            onUpdateBookmarkNote = playerViewModel::updateBookmarkNote,
                            // In the player the choice belongs to this video only (it used to also overwrite the global default).
                            onDecoderStrategyChanged = playerViewModel::setDecoderStrategy,
                            onDismissCompatibilityNotice = playerViewModel::dismissCompatibilityNotice,
                            onSearchWebClick = { playerViewModel.showWebSearchDialog(true) },
                            onDismissWebSearchDialog = { playerViewModel.showWebSearchDialog(false) },
                            onLaunchWebSearch = { query, provider ->
                                playerViewModel.checkpointPlayback()
                                playerViewModel.showWebSearchDialog(false)
                                val targetUrl = when (provider) {
                                    0 -> org.aptura.player.core.media.SubtitleQuerySanitizer.buildSubdlUrl(query)
                                    1 -> org.aptura.player.core.media.SubtitleQuerySanitizer.buildOpenSubtitlesUrl(query)
                                    else -> org.aptura.player.core.media.SubtitleQuerySanitizer.buildGoogleSearchUrl(query)
                                }
                                val browserIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(targetUrl)).apply {
                                    addCategory(Intent.CATEGORY_BROWSABLE)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.safeStartActivity(browserIntent, errorMessage = "No web browser found to open link")
                            },
                            onAttachRecentSubtitle = { sidecar ->
                                playerViewModel.addExternalSubtitle(sidecar.uri, sidecar.mimeType, sidecar.displayName)
                                playerViewModel.setRecentDownloadedSubtitle(null)
                                android.widget.Toast.makeText(context, "Attached: ${sidecar.displayName}", android.widget.Toast.LENGTH_SHORT).show()
                            },
                            onDismissRecentSubtitle = {
                                playerViewModel.setRecentDownloadedSubtitle(null)
                            },
                            onDismissAutoPairToast = playerViewModel::dismissAutoPairToast,
                            onQueueSheetVisible = playerViewModel::showQueueSheet,
                            onJumpToQueueItem = playerViewModel::jumpToQueueItem,
                            onMoveQueueItem = playerViewModel::moveQueueItem,
                            onRemoveQueueItem = playerViewModel::removeFromQueue,
                            onClearQueue = playerViewModel::clearQueue,
                            onUndoClearQueue = playerViewModel::undoClearQueue,
                            onReplayCurrentItem = playerViewModel::replayCurrentItem,
                            onToggleStatsOverlay = playerViewModel::toggleStatsOverlay,
                            onWhyCompatibilityClick = { playerViewModel.setWhyCompatibilitySheetVisible(true) },
                            onDismissWhyCompatibilitySheet = { playerViewModel.setWhyCompatibilitySheetVisible(false) },
                            onResetVideoPreferences = playerViewModel::resetVideoPreferences,
                            onAudioOnlyChanged = playerViewModel::setAudioOnly,
                            onSkipSilenceChanged = playerViewModel::setSkipSilenceEnabled,
                            onSeekToPreviousChapter = playerViewModel::seekToPreviousChapter,
                            onSeekToNextChapter = playerViewModel::seekToNextChapter,
                            onChaptersSheetVisible = playerViewModel::setChaptersSheetVisible,
                            onCloseAllSheets = playerViewModel::closeAllSheets,
                            onPauseAutoHide = playerViewModel::pauseAutoHide
                        )
                    }
                }

            }
        }
    )

    AddToPlaylistHost(playlistsViewModel)
}

@Composable
internal fun ObserveVideoAccessTransitions(
    videoAccessLevel: MediaAccessLevel,
    onAccessLevelChanged: (MediaAccessLevel) -> Unit,
    onAccessExpanded: () -> Unit
) {
    val currentOnAccessLevelChanged by androidx.compose.runtime.rememberUpdatedState(onAccessLevelChanged)
    val currentOnAccessExpanded by androidx.compose.runtime.rememberUpdatedState(onAccessExpanded)
    var lastSeenLevel by remember { mutableStateOf(videoAccessLevel) }
    LaunchedEffect(videoAccessLevel) {
        currentOnAccessLevelChanged(videoAccessLevel)
        if (didVideoAccessExpand(previous = lastSeenLevel, current = videoAccessLevel)) {
            currentOnAccessExpanded()
        }
        lastSeenLevel = videoAccessLevel
    }
}

internal fun didVideoAccessExpand(previous: MediaAccessLevel, current: MediaAccessLevel): Boolean =
    (previous == MediaAccessLevel.NONE && current != MediaAccessLevel.NONE) ||
        (previous == MediaAccessLevel.LIMITED && current == MediaAccessLevel.FULL)
