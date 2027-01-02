package org.aptura.player

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.media.SubtitleQuerySanitizer
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.safeStartActivity
import org.aptura.player.data.repository.SidecarSubtitleDetector
import org.aptura.player.ui.player.PlayerEvent
import org.aptura.player.ui.player.PlayerScreen
import org.aptura.player.ui.player.PlayerViewModel
import org.aptura.player.ui.player.onEvent

/** The player for [videoUri]. [scope] belongs to the app, as in the other routes. */
@Composable
internal fun PlayerRoute(
    videoUri: String,
    playerViewModel: PlayerViewModel,
    player: () -> Player,
    scope: CoroutineScope,
    isPipMode: Boolean,
    pipSupported: Boolean,
    orientationSupported: Boolean,
    onEnterPip: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(videoUri) {
        playerViewModel.openRouteVideo(videoUri)
    }

    val uiState by playerViewModel.uiState.collectAsStateWithLifecycle()

    // Check for recently downloaded subtitles when returning to the app from external search
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, uiState.cleanSearchQuery) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // The process can be killed any time after this; make sure the position is on disk.
                playerViewModel.persistProgress()
            }
            if (event == Lifecycle.Event.ON_RESUME && uiState.cleanSearchQuery.isNotBlank()) {
                scope.launch(Dispatchers.IO) {
                    reportingFailure("findRecentDownloads", EventCode.EV_015) {
                        val recent = SidecarSubtitleDetector.findRecentDownloads(context, searchQuery = uiState.cleanSearchQuery)
                        if (recent.isNotEmpty()) {
                            withContext(Dispatchers.Main) { playerViewModel.setRecentDownloadedSubtitle(recent.first()) }
                        }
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
        player = player(),
        onEvent = { event ->
            when (event) {
                PlayerEvent.Back -> onBack()
                PlayerEvent.EnterPip -> onEnterPip()
                is PlayerEvent.SearchWebForSubtitles -> {
                    playerViewModel.checkpointPlayback()
                    playerViewModel.showWebSearchDialog(false)
                    context.searchWebForSubtitles(event)
                }
                is PlayerEvent.AttachRecentSubtitle -> {
                    val subtitle = event.subtitle
                    playerViewModel.addExternalSubtitle(subtitle.uri, subtitle.mimeType, subtitle.displayName)
                    playerViewModel.setRecentDownloadedSubtitle(null)
                    Toast.makeText(context, AppText.get(R.string.app_attached, subtitle.displayName), Toast.LENGTH_SHORT).show()
                }
                else -> playerViewModel.onEvent(event)
            }
        },
        isPipMode = isPipMode,
        pipSupported = pipSupported,
        orientationSupported = orientationSupported,
        positionProvider = { positionState.value },
        statsProvider = { playbackStatsState.value }
    )
}

private fun Context.searchWebForSubtitles(search: PlayerEvent.SearchWebForSubtitles) {
    val address = when (search.provider) {
        0 -> SubtitleQuerySanitizer.buildSubdlUrl(search.query)
        1 -> SubtitleQuerySanitizer.buildOpenSubtitlesUrl(search.query)
        else -> SubtitleQuerySanitizer.buildGoogleSearchUrl(search.query)
    }
    val browser = Intent(Intent.ACTION_VIEW, address.toUri()).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    safeStartActivity(browser, errorMessage = AppText.get(R.string.common_no_web_browser_found_to_open))
}
