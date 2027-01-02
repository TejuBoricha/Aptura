package org.aptura.player

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.aptura.player.core.backup.ApturaBackupCoordinator
import org.aptura.player.core.backup.BackupFile
import org.aptura.player.core.backup.BackupFiles
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.MediaAccessLevel
import org.aptura.player.core.platform.openAppDetailsSettings
import org.aptura.player.core.platform.releaseTreeAccess
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.data.playback.PlayerManager
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.ui.library.MediaLibraryViewModel
import org.aptura.player.ui.library.showMainThreadToast
import org.aptura.player.ui.player.PlayerViewModel
import org.aptura.player.ui.settings.RestoreBackupDialog
import org.aptura.player.ui.settings.SettingsScreen
import org.aptura.player.ui.settings.restoreFailureText
import org.aptura.player.ui.settings.restoreSummaryText

/** Settings. [scope] belongs to the app, so an export or a restore goes on when Settings is left. */
@Composable
internal fun SettingsRoute(
    libraryViewModel: MediaLibraryViewModel,
    playerViewModel: PlayerViewModel,
    settings: ApturaSettings,
    settingsRepository: ApturaSettingsRepository,
    mediaRepository: MediaRepository,
    backups: BackupFiles,
    videoAccessLevel: MediaAccessLevel,
    backStack: MutableList<NavKey>,
    scope: CoroutineScope,
    onPickFolder: () -> Unit,
    onRequestVideoAccess: () -> Unit
) {
    val context = LocalContext.current
    val hasVideoAccess = videoAccessLevel != MediaAccessLevel.NONE
    val libraryStats by remember(mediaRepository) {
        mediaRepository.observeLibraryStatistics()
    }.collectAsStateWithLifecycle(initialValue = LibraryStatistics())

    val backup = rememberBackupActions(
        backups = backups,
        scope = scope,
        onRestored = { summary ->
            if (summary.settingsRestored) playerViewModel.reloadAudioEffects()
            if (summary.videosWaiting > 0) MediaScanScheduler.scheduleImmediateScan(context)
        }
    )
    // Every choice is one small write. The screen shows it once it comes back through [settings].
    val save: (suspend ApturaSettingsRepository.() -> Unit) -> Unit = { change ->
        scope.launch { settingsRepository.change() }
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
            scope.launch { PlayerManager.savedQueue(context).clear() } // it says what was watched too
        },
        onExportBackup = backup.export,
        onRestoreBackup = backup.restore,
        onUpdatePrivateMode = { save { updatePrivateMode(it) } },
        onUpdateMatchVideoOrientation = { save { updateMatchVideoOrientation(it) } },
        onUpdateSwapSwipeGestures = { save { updateSwapSwipeGestures(it) } },
        onUpdateSwipeToSeekEnabled = { save { updateSwipeToSeekEnabled(it) } },
        onUpdateDoubleTapToSeekEnabled = { save { updateDoubleTapToSeekEnabled(it) } },
        onUpdateVolumeGestureEnabled = { save { updateVolumeGestureEnabled(it) } },
        onUpdateBrightnessGestureEnabled = { save { updateBrightnessGestureEnabled(it) } },
        onUpdateHoldFor2xSpeedEnabled = { save { updateHoldFor2xSpeedEnabled(it) } },
        onUpdateHoldToUnlockEnabled = { save { updateHoldToUnlockEnabled(it) } },
        onBackClick = { popBackStack(backStack) },
        onUpdateSpeed = { save { updateDefaultPlaybackSpeed(it) } },
        onUpdateResizeMode = { save { updateDefaultResizeMode(it) } },
        onUpdateSeekDelta = { save { updateSeekDeltaSeconds(it) } },
        onUpdateBackgroundAudio = { save { updateBackgroundAudioEnabled(it) } },
        onUpdateSkipSilence = { save { updateSkipSilenceEnabled(it) } },
        onUpdateAutoAdvanceCountdown = { save { updateAutoAdvanceCountdown(it) } },
        onResetPlaybackDefaults = { save { resetPlaybackDefaults() } },
        onUpdateDefaultAudioDelayMs = { save { updateDefaultAudioDelayMs(it) } },
        onRescanClick = { MediaScanScheduler.scheduleImmediateScan(context) },
        onReplayOnboardingClick = { navigateSingleTop(backStack, Onboarding) },
        onOpenLicensesClick = { navigateSingleTop(backStack, OpenSourceLicenses) },
        hasVideoAccess = hasVideoAccess,
        isPartialVideoAccess = videoAccessLevel == MediaAccessLevel.LIMITED,
        onVideoAccessClick = {
            // Allowed: the page where it can be taken back or changed.
            if (hasVideoAccess) context.openAppDetailsSettings() else onRequestVideoAccess()
        },
        onSelectMoreVideosClick = onRequestVideoAccess,
        // Settings edits the DEFAULT; the player picks it up from the settings flow.
        onUpdateDecoderStrategy = { save { updateDefaultDecoderStrategy(it) } },
        onUpdateThemeMode = { save { updateThemeMode(it) } },
        onUpdateTrueBlack = { save { updateTrueBlack(it) } },
        onUpdateAccentColor = { save { updateAccentColor(it) } },
        onClearThumbnailCache = {
            scope.launch(Dispatchers.IO) {
                reportingFailure("clearThumbnailCache", EventCode.EV_008) { ThumbnailRepository.clearCache(context) }
            }
        },
        onAddFolderClick = onPickFolder,
        onRemoveSafFolder = { folder ->
            context.releaseTreeAccess(folder.toUri())
            scope.launch {
                settingsRepository.removeSafFolder(folder)
                mediaRepository.removeVideosByUriPrefix(folder)
                MediaScanScheduler.scheduleImmediateScan(context)
            }
        }
    )
}

/** What the two backup rows of Settings do. */
private class BackupActions(val export: () -> Unit, val restore: () -> Unit)

/** Asks for the file, and for a restore also for a confirmation: picking a file only reads and checks it. */
@Composable
private fun rememberBackupActions(
    backups: BackupFiles,
    scope: CoroutineScope,
    onRestored: (ApturaBackupCoordinator.RestoreSummary) -> Unit
): BackupActions {
    val context = LocalContext.current
    var backupToConfirm by remember { mutableStateOf<BackupFile?>(null) }
    val onRestoreFailed: (Exception) -> Unit = { showMainThreadToast(context, restoreFailureText(it), Toast.LENGTH_LONG) }

    val exportContract = remember { ActivityResultContracts.CreateDocument("application/json") }
    val exportLauncher = rememberLauncherForActivityResult(exportContract) { uri ->
        if (uri != null) {
            scope.launch {
                reportingFailure(
                    action = "exportBackup",
                    onFailure = { showMainThreadToast(context, AppText.get(R.string.app_export_failed), Toast.LENGTH_LONG) }
                ) {
                    backups.export(uri)
                    showMainThreadToast(context, AppText.get(R.string.app_backup_exported_successfully), Toast.LENGTH_SHORT)
                }
            }
        }
    }

    val restoreContract = remember { ActivityResultContracts.OpenDocument() }
    val restoreLauncher = rememberLauncherForActivityResult(restoreContract) { uri ->
        if (uri != null) {
            scope.launch {
                reportingFailure("restoreBackup", onFailure = onRestoreFailed) { backupToConfirm = backups.read(uri) }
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
                scope.launch {
                    reportingFailure("restoreBackup", onFailure = onRestoreFailed) {
                        val summary = backups.restore(backup)
                        onRestored(summary)
                        showMainThreadToast(context, restoreSummaryText(summary), Toast.LENGTH_LONG)
                    }
                }
            },
            onDismiss = { backupToConfirm = null }
        )
    }

    return BackupActions(
        export = { exportLauncher.launch(ApturaBackupCoordinator.defaultBackupFileName()) },
        restore = { restoreLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }
    )
}
