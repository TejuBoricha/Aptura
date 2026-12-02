@file:OptIn(
    coil3.annotation.ExperimentalCoilApi::class
)

package org.aptura.player

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import org.aptura.player.ui.components.StableStatusBars
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.core.net.toUri
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.core.backup.ApturaBackupCoordinator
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
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.media.ApturaMediaFileManager
import org.aptura.player.core.media.MediaRenameResult
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.ui.library.DeleteFromDeviceDialog
import org.aptura.player.ui.library.HideFromLibraryDialog
import org.aptura.player.ui.library.RemoveMissingVideoDialog
import org.aptura.player.ui.library.MediaDetailsContent
import org.aptura.player.ui.library.LibrarySortOrder
import org.aptura.player.ui.library.LibraryViewPrefs
import org.aptura.player.ui.library.MediaLibraryScreen
import org.aptura.player.ui.library.MediaLibraryUiState
import org.aptura.player.ui.library.MediaLibraryViewModel
import org.aptura.player.ui.library.RenameVideoDialog
import org.aptura.player.ui.library.buildPlayQueueRequest
import org.aptura.player.ui.library.canMoveToSystemTrash
import org.aptura.player.ui.library.rememberMediaDeleteFlow
import org.aptura.player.ui.library.rememberMediaTrashFlow
import org.aptura.player.ui.onboarding.OnboardingScreen
import org.aptura.player.ui.player.PlayerScreen
import org.aptura.player.ui.player.PlayerViewModel
import org.aptura.player.ui.settings.LicensesScreen
import org.aptura.player.ui.settings.SettingsScreen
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
        accentColor = themeSettings?.accentColor ?: AccentColor.CYAN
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
            ownsAudioEnhancement = false
        )
    }

    val backStack = rememberNavBackStack(startKey)

    // Whether Aptura may list the videos, as the system says now: read again every time the app comes back to the front,
    // so access given or taken away in the system's settings is noticed without closing and opening the app.
    var videoAccessLevel by rememberVideoAccessLevel()
    val hasVideoAccess = videoAccessLevel != MediaAccessLevel.NONE
    val hostActivity = context as? Activity

    // Permission Request Launcher (SCR-001)
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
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
                if (backStack.lastOrNull() == Onboarding) {
                    popBackStack(backStack)
                    if (backStack.isEmpty()) navigateSingleTop(backStack, MediaLibrary)
                }
            }
            AccessReply.DENIED -> Unit
            AccessReply.OPEN_SETTINGS -> {
                // The system no longer shows its dialog; its settings page is the only place left to allow it.
                Toast.makeText(context, "Allow video access in the app's permissions", Toast.LENGTH_LONG).show()
                context.safeStartActivity(appDetailsSettingsIntent(context), errorMessage = "Unable to open system settings")
            }
        }
    }

    // The library follows the access, and a grant starts a scan, wherever the grant came from (the dialog, or the
    // system's settings). Not on the first look: the scan at process start covers an app that already had access.
    var lastSeenAccess by remember { mutableStateOf(hasVideoAccess) }
    LaunchedEffect(videoAccessLevel) {
        libraryViewModel.setMediaAccessLevel(videoAccessLevel)
        if (hasVideoAccess && !lastSeenAccess) MediaScanScheduler.scheduleScansAfterAccessGranted(context)
        lastSeenAccess = hasVideoAccess
    }

    var isExternalLaunch by rememberSaveable { mutableStateOf(initialLaunchUri != null) }

    // SAF Document File Picker Launcher (Limited Storage Mode, SCR-012)
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val uriString = uri.toString()
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                ApturaDiagnostics.logEvent(
                    code = EventCode.EV_006,
                    payload = mapOf("action" to "takePersistableUriPermission_file", "error" to e.javaClass.simpleName)
                )
            }
            isExternalLaunch = false
            playerViewModel.loadAndPlay(uriString)
            navigateSingleTop(backStack, PlayerKey(uriString))
        }
    }

    // SAF Directory Tree Picker Launcher (Custom Storage Folders & SD Card, FR-LIB-005)
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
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

    LaunchedEffect(backStack.lastOrNull()) {
        if (backStack.lastOrNull() !is PlayerKey) {
            isExternalLaunch = false
        }
    }

    val activity = context as? Activity
    val dismissPlayerAndResetOrientation: () -> Unit = {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        playerViewModel.onPlayerDismissed()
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
                // Leaves the guide: back to Settings when it was replayed from there, otherwise on to the library.
                // Finishing (by the button or by skipping) counts as seen, so the guide does not return next launch.
                val finishGuide: () -> Unit = {
                    coroutineScope.launch {
                        settingsRepository.setOnboardingCompleted(true)
                        settingsRepository.setLastSeenGuideVersion(currentVersionCode)
                    }
                    popBackStack(backStack)
                    if (backStack.isEmpty()) navigateSingleTop(backStack, MediaLibrary)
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
                MediaLibraryScreen(
                    uiState = uiState,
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
                    onOpenFilePicker = {
                        filePickerLauncher.launch(arrayOf("video/*"))
                    },
                    onRequestPermission = {
                        permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
                    },
                    onOpenAppSettings = {
                        context.safeStartActivity(appDetailsSettingsIntent(context), errorMessage = "Unable to open system settings")
                    },
                    onRemoveVideo = libraryViewModel::hideVideo,
                    onUnhideVideo = libraryViewModel::unhideVideo,
                    onVideoDeleted = libraryViewModel::onVideoDeleted,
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

            entry<MediaDetailsKey> { detailsKey ->
                val coroutineScope = rememberCoroutineScope()
                var currentVideoUri by rememberSaveable(detailsKey.videoUri) { mutableStateOf(detailsKey.videoUri) }
                val uiState by libraryViewModel.uiState.collectAsStateWithLifecycle()
                val domainItems = (uiState as? MediaLibraryUiState.Success)?.videos?.map { it.rawItem } ?: emptyList()
                val item = domainItems.find { it.uri == currentVideoUri }
                    ?: remember(currentVideoUri) {
                        val seg = currentVideoUri.substringAfterLast('/')
                        DomainMediaItem(
                            uri = currentVideoUri,
                            title = if (seg.isNotBlank() && !seg.all { it.isDigit() }) seg else "External Video",
                            durationMs = 0L,
                            sizeBytes = 0L,
                            mimeType = "video/*"
                        )
                    }

                var itemToRename by remember { mutableStateOf<DomainMediaItem?>(null) }
                var itemToDelete by remember { mutableStateOf<DomainMediaItem?>(null) }
                var itemToHide by remember { mutableStateOf<DomainMediaItem?>(null) }
                var itemToRemoveMissing by remember { mutableStateOf<DomainMediaItem?>(null) }
                var pendingRenameUri by rememberSaveable { mutableStateOf<String?>(null) }
                var pendingRenameTitle by rememberSaveable { mutableStateOf<String?>(null) }
                val renameLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartIntentSenderForResult()
                ) { result ->
                    val uri = pendingRenameUri
                    val title = pendingRenameTitle
                    if (result.resultCode == Activity.RESULT_OK && uri != null && title != null) {
                        coroutineScope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                ApturaMediaFileManager.renameMediaFile(
                                    context = context,
                                    uri = Uri.parse(uri),
                                    newNameWithExt = title
                                )
                            }
                            when (outcome) {
                                is MediaRenameResult.Renamed -> {
                                    currentVideoUri = outcome.uri.toString()
                                    libraryViewModel.renameVideo(
                                        uri = uri,
                                        newName = title,
                                        newUri = outcome.uri.toString(),
                                        newDisplayName = outcome.displayName
                                    )
                                    Toast.makeText(context, "Renamed to \"$title\"", Toast.LENGTH_SHORT).show()
                                }

                                is MediaRenameResult.PermissionRequired,
                                MediaRenameResult.Failed -> {
                                    Toast.makeText(context, "Android did not allow the rename.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    } else if (result.resultCode != Activity.RESULT_OK) {
                        Toast.makeText(context, "Rename cancelled. The file name was not changed.", Toast.LENGTH_SHORT).show()
                    }
                    pendingRenameUri = null
                    pendingRenameTitle = null
                }
                val deleteFlow = rememberMediaDeleteFlow(onDeleted = { uri ->
                    coroutineScope.launch(Dispatchers.IO) {
                        ThumbnailRepository.deleteThumbnail(context, uri)
                    }
                    libraryViewModel.onVideoDeleted(uri)
                    popBackStack(backStack)
                })
                val trashFlow = rememberMediaTrashFlow { uris ->
                    uris.forEach { uri ->
                        coroutineScope.launch(Dispatchers.IO) {
                            ThumbnailRepository.deleteThumbnail(context, uri)
                        }
                        libraryViewModel.onVideoDeleted(uri)
                    }
                    popBackStack(backStack)
                }

                MediaDetailsContent(
                    item = item,
                    onClose = { popBackStack(backStack) },
                    onPlayClick = {
                        isExternalLaunch = false
                        val request = buildPlayQueueRequest(item, domainItems)
                        playerViewModel.playQueue(request.items, request.startIndex)
                        navigateSingleTop(backStack, PlayerKey(item.uri))
                    },
                    onPlayAudioOnlyClick = {
                        isExternalLaunch = false
                        val request = buildPlayQueueRequest(item, domainItems)
                        playerViewModel.playQueue(request.items, request.startIndex, audioOnly = true)
                        navigateSingleTop(backStack, PlayerKey(item.uri))
                    },
                    onOpenWithClick = {
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(item.uri.toUri(), item.mimeType ?: "video/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.safeStartActivity(viewIntent, "Open Video With...", "No app available to open this video")
                    },
                    onShareClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = item.mimeType ?: "video/*"
                            putExtra(Intent.EXTRA_STREAM, item.uri.toUri())
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.safeStartActivity(shareIntent, "Share Video", "No app available to share this video")
                    },
                    onResetProgressClick = {
                        libraryViewModel.resetVideoProgress(item.uri)
                    },
                    onUndoResetProgressClick = { pos, completed ->
                        libraryViewModel.restoreVideoProgress(item.uri, pos, completed)
                    },
                    onRenameClick = {
                        itemToRename = item
                    },
                    onHideClick = {
                        itemToHide = item
                    },
                    onDeleteClick = {
                        itemToDelete = item
                    },
                    onRemoveMissingClick = {
                        itemToRemoveMissing = item
                    },
                    onPlayNextClick = {
                        playerViewModel.playNext(item)
                        android.widget.Toast.makeText(context, "Will play next: ${item.title}", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    onAddToQueueClick = {
                        playerViewModel.addToQueue(item)
                        android.widget.Toast.makeText(context, "Added to queue: ${item.title}", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    showCloseButton = true,
                    modifier = Modifier
                        // A page slides over the one beneath it (NavigationTransitions.kt), so it has to paint its own
                        // background: this one had none and showed the library through it.
                        .fillMaxSize()
                        .background(ApturaColors.SurfaceBase)
                        // Stable while the player hides and restores the bars (see the library Scaffold).
                        .windowInsetsPadding(StableStatusBars)
                        .padding(top = 8.dp)
                )

                itemToRename?.let { target ->
                    RenameVideoDialog(
                        itemTitle = target.title,
                        onConfirm = { newName ->
                            coroutineScope.launch {
                                val outcome = withContext(Dispatchers.IO) {
                                    ApturaMediaFileManager.renameMediaFile(
                                        context = context,
                                        uri = target.uri.toUri(),
                                        newNameWithExt = newName
                                    )
                                }
                                when (outcome) {
                                    is MediaRenameResult.Renamed -> {
                                        currentVideoUri = outcome.uri.toString()
                                        libraryViewModel.renameVideo(
                                            uri = target.uri,
                                            newName = newName,
                                            newUri = outcome.uri.toString(),
                                            newDisplayName = outcome.displayName
                                        )
                                        Toast.makeText(context, "Renamed to \"$newName\"", Toast.LENGTH_SHORT).show()
                                    }

                                    is MediaRenameResult.PermissionRequired -> {
                                        pendingRenameUri = target.uri
                                        pendingRenameTitle = newName
                                        renameLauncher.launch(
                                            IntentSenderRequest.Builder(outcome.intentSender).build()
                                        )
                                    }

                                    MediaRenameResult.Failed -> {
                                        Toast.makeText(context, "Could not rename this video file.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            itemToRename = null
                        },
                        onDismiss = { itemToRename = null }
                    )
                }

                itemToHide?.let { target ->
                    HideFromLibraryDialog(
                        itemTitle = target.title,
                        onConfirm = {
                            libraryViewModel.hideVideo(target.uri)
                            itemToHide = null
                            popBackStack(backStack)
                        },
                        onDismiss = { itemToHide = null }
                    )
                }

                itemToRemoveMissing?.let { target ->
                    RemoveMissingVideoDialog(
                        itemTitle = target.title,
                        onConfirm = {
                            libraryViewModel.removeMissingVideo(target.uri)
                            itemToRemoveMissing = null
                            popBackStack(backStack)
                        },
                        onDismiss = { itemToRemoveMissing = null }
                    )
                }

                itemToDelete?.let { target ->
                    DeleteFromDeviceDialog(
                        itemTitle = target.title,
                        onConfirm = {
                            // Real deletion (system consent when required); the screen closes only on success.
                            deleteFlow.delete(target.uri)
                            itemToDelete = null
                        },
                        allowTrash = canMoveToSystemTrash(listOf(target.uri)),
                        onTrashClick = {
                            if (trashFlow.trash(listOf(target.uri))) itemToDelete = null
                        },
                        onDismiss = { itemToDelete = null }
                    )
                }
            }

            entry<Settings> {
                val libraryStats by remember(mediaRepository) {
                    mediaRepository.observeLibraryStatistics()
                }.collectAsStateWithLifecycle(initialValue = LibraryStatistics())

                val exportBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri != null) {
                        coroutineScope.launch {
                            try {
                                val mediaItems = withContext(Dispatchers.IO) { database.mediaItemDao().getAllVideosRaw() }
                                val bookmarks = withContext(Dispatchers.IO) { database.bookmarkDao().getAllBookmarksRaw() }
                                withContext(Dispatchers.IO) {
                                    context.contentResolver.openOutputStream(uri)?.use { os ->
                                        ApturaBackupCoordinator.exportToStream(os, settings, mediaItems, bookmarks)
                                    }
                                }
                                Toast.makeText(context, "Backup exported successfully", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                ApturaDiagnostics.logEvent(
                                    code = EventCode.EV_006,
                                    payload = mapOf("action" to "exportBackup", "error" to e.javaClass.simpleName)
                                )

                                Toast.makeText(context, "Export failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                val restoreBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        coroutineScope.launch {
                            try {
                                val summary = withContext(Dispatchers.IO) {
                                    context.contentResolver.openInputStream(uri)?.use { inputStream ->
                                        ApturaBackupCoordinator.restoreFromStream(inputStream, settingsRepository, database)
                                    }
                                }
                                if (summary != null) {
                                    Toast.makeText(
                                        context,
                                        "Restored: ${summary.videosRestored} videos, ${summary.bookmarksRestored} bookmarks",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } catch (e: Exception) {
                                ApturaDiagnostics.logEvent(
                                    code = EventCode.EV_006,
                                    payload = mapOf("action" to "restoreBackup", "error" to e.javaClass.simpleName)
                                )

                                Toast.makeText(context, "Restore failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                val hiddenVideoCount by libraryViewModel.hiddenVideoCount.collectAsStateWithLifecycle()
                val missingVideoCount by libraryViewModel.missingVideoCount.collectAsStateWithLifecycle()
                SettingsScreen(
                    settings = settings,
                    libraryStats = libraryStats,
                    hiddenVideoCount = hiddenVideoCount,
                    onRestoreHiddenVideos = libraryViewModel::restoreHiddenVideos,
                    missingVideoCount = missingVideoCount,
                    onClearMissingVideos = libraryViewModel::clearMissingVideos,
                    onClearPlaybackHistory = libraryViewModel::clearAllPlaybackHistory,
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
                            playerViewModel.setSubtitleFontSize(settings.subtitleFontSizeSp)
                            playerViewModel.setSubtitleTextColor(settings.subtitleTextColorHex)
                            playerViewModel.setSubtitleBackgroundEnabled(settings.subtitleBackgroundEnabled)
                            playerViewModel.setSubtitleUseSystemStyle(settings.subtitleUseSystemStyle)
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
                            onLockToggle = playerViewModel::toggleLock,
                            onSpeedSelected = playerViewModel::setPlaybackSpeed,
                            onStartHoldSpeed = playerViewModel::startHoldSpeedBoost,
                            onEndHoldSpeed = playerViewModel::endHoldSpeedBoost,
                            onResizeModeToggle = playerViewModel::toggleResizeMode,
                            onResizeModeSelected = playerViewModel::setResizeMode,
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
                            onSubtitleFontSizeChanged = { sizeSp ->
                                playerViewModel.setSubtitleFontSize(sizeSp)
                                coroutineScope.launch { settingsRepository.updateSubtitleFontSize(sizeSp) }
                            },
                            onSubtitleTextColorChanged = { colorHex ->
                                playerViewModel.setSubtitleTextColor(colorHex)
                                coroutineScope.launch { settingsRepository.updateSubtitleTextColor(colorHex) }
                            },
                            onSubtitleBackgroundChanged = { enabled ->
                                playerViewModel.setSubtitleBackgroundEnabled(enabled)
                                coroutineScope.launch { settingsRepository.updateSubtitleBackground(enabled) }
                            },
                            onSubtitleUseSystemStyleChanged = { enabled ->
                                playerViewModel.setSubtitleUseSystemStyle(enabled)
                                coroutineScope.launch { settingsRepository.updateSubtitleUseSystemStyle(enabled) }
                            },
                            onSubtitleEncodingChanged = { encoding ->
                                playerViewModel.setSubtitleEncoding(encoding)
                                coroutineScope.launch { settingsRepository.updateSubtitleEncoding(encoding) }
                            },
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
}
