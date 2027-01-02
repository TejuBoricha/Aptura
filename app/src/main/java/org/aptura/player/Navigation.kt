package org.aptura.player

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.platform.AccessReply
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.AppVersion
import org.aptura.player.core.platform.MediaAccessLevel
import org.aptura.player.core.platform.PermissionHelper
import org.aptura.player.core.platform.keepTreeAccess
import org.aptura.player.core.platform.openAppDetailsSettings
import org.aptura.player.core.platform.rememberVideoAccessLevel
import org.aptura.player.core.platform.replyToVideoAccessRequest
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.data.playback.PlayerManager
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTheme
import org.aptura.player.theme.ApturaWindowChrome
import org.aptura.player.theme.ThemeMode
import org.aptura.player.theme.themeModeForRoute
import org.aptura.player.ui.library.LibrarySortOrder
import org.aptura.player.ui.library.MediaDetailsRoute
import org.aptura.player.ui.library.MediaLibraryUiState
import org.aptura.player.ui.library.MediaLibraryViewModel
import org.aptura.player.ui.library.NowPlaying
import org.aptura.player.ui.onboarding.OnboardingScreen
import org.aptura.player.ui.player.PlayerUiState
import org.aptura.player.ui.player.PlayerViewModel
import org.aptura.player.ui.playlist.AddToPlaylistHost
import org.aptura.player.ui.playlist.PlaylistRoute
import org.aptura.player.ui.playlist.PlaylistsRoute
import org.aptura.player.ui.playlist.PlaylistsViewModel
import org.aptura.player.ui.settings.LicensesScreen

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

/**
 * Runs [block]. A failure is logged under [action] with its kind and nothing else, since its text can hold a file's name
 * (PRIV-01), and is then handed to [onFailure]. Being cancelled is not a failure.
 */
internal inline fun reportingFailure(
    action: String,
    code: EventCode = EventCode.EV_006,
    onFailure: (Exception) -> Unit = {},
    block: () -> Unit
) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ApturaDiagnostics.logEvent(code = code, payload = mapOf("action" to action, "error" to e.javaClass.simpleName))
        onFailure(e)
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
    val container = remember { AppContainer(context) }
    val settingsRepository = container.settings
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
                    container = container,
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
    container: AppContainer,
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
    val settingsRepository = container.settings
    val mediaRepository = container.media
    val playlistRepository = container.playlists

    val settings by settingsRepository.settingsFlow.collectAsStateWithLifecycle(initialValue = initialSettings)

    // Installs from before the guide recorded a version adopt the current build silently. Without this, the first
    // launch after updating to this build would look like an update and replay the guide for everyone.
    LaunchedEffect(settings.onboardingCompleted, settings.lastSeenGuideVersion, currentVersionCode) {
        if (settings.onboardingCompleted && settings.lastSeenGuideVersion == 0 && currentVersionCode > 0) {
            settingsRepository.setLastSeenGuideVersion(currentVersionCode)
        }
    }

    val libraryViewModel: MediaLibraryViewModel = viewModel {
        MediaLibraryViewModel(
            mediaRepository,
            scanActivity = MediaScanScheduler.isScanning(context.applicationContext),
            // The sort the user last picked, so the library opens the way it was left.
            initialSort = LibrarySortOrder.entries.firstOrNull { it.name == initialSettings.librarySortName }
        )
    }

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
            loadSavedQueue = PlayerManager.savedQueue(context)::load,
            saveProgress = PlayerManager::saveProgress
        )
    }

    val backStack = rememberNavBackStack(startKey)

    // Whether Aptura may list the videos, as the system says now: read again every time the app comes back to the front,
    // so access given or taken away in the system's settings is noticed without closing and opening the app.
    var videoAccessLevel by rememberVideoAccessLevel()
    val activity = context as? Activity

    val markGuideSeen: () -> Unit = {
        coroutineScope.launch {
            settingsRepository.setOnboardingCompleted(true)
            settingsRepository.setLastSeenGuideVersion(currentVersionCode)
        }
    }

    val requestVideoAccess = rememberVideoAccessRequest(activity) { level, reply ->
        videoAccessLevel = level
        libraryViewModel.setMediaAccessLevel(level)
        when (reply) {
            AccessReply.GRANTED -> {
                if (level == MediaAccessLevel.LIMITED) {
                    MediaScanScheduler.scheduleScansAfterAccessGranted(context)
                }
                markGuideSeen()
                leaveGuide(backStack)
            }
            AccessReply.DENIED -> Unit
            AccessReply.OPEN_SETTINGS -> {
                // The system no longer shows its dialog; its settings page is the only place left to allow it.
                Toast.makeText(context, AppText.get(R.string.app_allow_video_access_in_the_apps), Toast.LENGTH_LONG).show()
                context.openAppDetailsSettings()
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

    val externalLaunch = rememberSaveable { mutableStateOf(initialLaunchUri != null) }
    val player = remember(backStack, playerViewModel, activity) {
        PlayerNavigator(backStack, playerViewModel, externalLaunch, activity)
    }
    val onBack: () -> Unit = { handleBack(backStack, player::onLeft) }

    // SAF Document File Picker Launcher (Limited Storage Mode, SCR-012)
    // Single-file one-off picks use transient URI grants rather than consuming Android's persisted URI quota (audit DAT-10).
    val filePickerContract = remember { ActivityResultContracts.OpenDocument() }
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = filePickerContract
    ) { uri ->
        if (uri != null) player.playFile(uri.toString())
    }

    // SAF Directory Tree Picker Launcher (Custom Storage Folders & SD Card, FR-LIB-005)
    val folderPickerContract = remember { ActivityResultContracts.OpenDocumentTree() }
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = folderPickerContract
    ) { treeUri ->
        if (treeUri != null && context.keepTreeAccess(treeUri)) {
            coroutineScope.launch {
                settingsRepository.addSafFolder(treeUri.toString())
                MediaScanScheduler.scheduleImmediateScan(context)
            }
        }
    }
    val pickFolder: () -> Unit = { folderPickerLauncher.launch(null) }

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

    LaunchRequests(
        initialLaunchUri = initialLaunchUri,
        onLaunchUriConsumed = onLaunchUriConsumed,
        showPlayerRequested = showPlayerRequested,
        onShowPlayerHandled = onShowPlayerHandled,
        continueWatchingRequested = continueWatchingRequested,
        onContinueWatchingHandled = onContinueWatchingHandled,
        player = player,
        loadedVideoUri = { playbackController.playbackQueue.value.currentItem?.uri },
        // Before the welcome guide is finished there is nothing to go on with, and the guide must not be covered.
        library = { if (settings.onboardingCompleted) mediaRepository.getAllVideos().first() else emptyList() },
        onPlayLoaded = { if (!playbackController.player.isPlaying) playerViewModel.togglePlayPause() }
    )

    LaunchedEffect(backStack.lastOrNull()) {
        if (backStack.lastOrNull() !is PlayerKey) externalLaunch.value = false
    }

    NavDisplay(
        backStack = backStack,
        onBack = onBack,
        transitionSpec = { appTransition() },
        popTransitionSpec = { appPopTransition() },
        predictivePopTransitionSpec = { swipeEdge -> appPredictivePopTransition(swipeEdge) },
        entryProvider = entryProvider {
            entry<Onboarding> {
                // Finishing (by the button or by skipping) counts as seen, so the guide does not return next launch.
                val finishGuide: () -> Unit = {
                    markGuideSeen()
                    leaveGuide(backStack)
                }
                // The library page of the guide shows the person's own videos when there are enough of them (the replay
                // from Settings), and drawn samples otherwise (the first run, before anything is scanned).
                val libraryForGuide by libraryViewModel.uiState.collectAsStateWithLifecycle()
                OnboardingScreen(
                    libraryState = libraryForGuide as? MediaLibraryUiState.Success,
                    hasStorageAccess = videoAccessLevel != MediaAccessLevel.NONE,
                    seekDeltaSeconds = settings.seekDeltaSeconds,
                    onRequestPermissionClick = requestVideoAccess,
                    onContinueWithoutPermissionClick = {
                        libraryViewModel.setPermissionDenied(true)
                        finishGuide()
                    },
                    onFinishClick = finishGuide,
                    // Reaching the last page counts as having seen the guide, even if the app is closed right there.
                    onReachedLastPage = markGuideSeen
                )
            }

            entry<MediaLibrary> {
                LibraryRoute(
                    libraryViewModel = libraryViewModel,
                    playerViewModel = playerViewModel,
                    playlistsViewModel = playlistsViewModel,
                    settings = settings,
                    settingsRepository = settingsRepository,
                    transfers = container.transfers,
                    backStack = backStack,
                    player = player,
                    scope = coroutineScope,
                    onPickFile = { filePickerLauncher.launch(arrayOf("video/*")) },
                    onPickFolder = pickFolder,
                    onRequestVideoAccess = requestVideoAccess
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
                    onPlay = player::playQueue,
                    // Asked for by the page itself when its playlist is gone, so only the page on top may be closed.
                    onBackClick = { if (backStack.lastOrNull() == key) popBackStack(backStack) }
                )
            }

            entry<MediaDetailsKey> { detailsKey ->
                MediaDetailsRoute(
                    initialVideoUri = detailsKey.videoUri,
                    libraryViewModel = libraryViewModel,
                    onClose = { popBackStack(backStack) },
                    onPlayVideo = { item, items, audioOnly -> player.play(item, items, audioOnly) },
                    onPlayNext = playerViewModel::playNext,
                    onAddToQueue = playerViewModel::addToQueue
                )
            }

            entry<Settings> {
                SettingsRoute(
                    libraryViewModel = libraryViewModel,
                    playerViewModel = playerViewModel,
                    settings = settings,
                    settingsRepository = settingsRepository,
                    mediaRepository = mediaRepository,
                    backups = container.backups,
                    videoAccessLevel = videoAccessLevel,
                    backStack = backStack,
                    scope = coroutineScope,
                    onPickFolder = pickFolder,
                    onRequestVideoAccess = requestVideoAccess
                )
            }

            entry<OpenSourceLicenses> {
                LicensesScreen(onBackClick = { popBackStack(backStack) })
            }

            entry<PlayerKey>(metadata = PlayerRouteMetadata) { key ->
                // Playback is a dark room whatever the app theme is. The theme is scoped to this entry, so the
                // library beneath it (a transition, a predictive back swipe) keeps the app's own colours.
                ApturaTheme(
                    themeMode = themeModeForRoute(isPlayerRouteActive = true, appThemeMode = settings.themeMode),
                    accentColor = settings.accentColor
                ) {
                    PlayerRouteFrame(closingColor = appBackground) {
                        PlayerRoute(
                            videoUri = key.videoUri,
                            playerViewModel = playerViewModel,
                            player = { playbackController.player },
                            scope = coroutineScope,
                            isPipMode = isPipMode,
                            pipSupported = pipSupported,
                            orientationSupported = orientationSupported,
                            onEnterPip = onEnterPip,
                            onBack = onBack
                        )
                    }
                }
            }
        }
    )

    AddToPlaylistHost(playlistsViewModel)
}

/** Asks for access to the videos. [onReply] gets the access there is afterwards and what to do about it (SCR-001). */
@Composable
private fun rememberVideoAccessRequest(
    activity: Activity?,
    onReply: (MediaAccessLevel, AccessReply) -> Unit
): () -> Unit {
    val context = LocalContext.current
    val contract = remember { ActivityResultContracts.RequestMultiplePermissions() }
    val launcher = rememberLauncherForActivityResult(contract) { _ ->
        // The system's own answer decides, not the reply the dialog sent back: on the phone where the library stayed
        // empty after access was granted, the reply was what had not arrived.
        val level = PermissionHelper.getMediaAccessLevel(context)
        val canAskAgain = activity != null && PermissionHelper.getRequiredPermissions().any { permission ->
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        }
        onReply(level, replyToVideoAccessRequest(level != MediaAccessLevel.NONE, canAskAgain))
    }
    return { launcher.launch(PermissionHelper.getRequiredPermissions()) }
}

@Composable
internal fun ObserveVideoAccessTransitions(
    videoAccessLevel: MediaAccessLevel,
    onAccessLevelChanged: (MediaAccessLevel) -> Unit,
    onAccessExpanded: () -> Unit
) {
    val currentOnAccessLevelChanged by rememberUpdatedState(onAccessLevelChanged)
    val currentOnAccessExpanded by rememberUpdatedState(onAccessExpanded)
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
