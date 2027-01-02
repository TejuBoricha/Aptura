package org.aptura.player

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.navigation3.runtime.NavKey
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.ui.library.buildPlayQueueRequest
import org.aptura.player.ui.player.PlayerViewModel

/**
 * Every way into the player and the way out of it, so that each of them does the same things in the same order.
 *
 * [externalLaunch] is true while the player shows a video another app opened: leaving the player then goes back to that
 * app. Whatever is opened from inside Aptura clears it.
 */
internal class PlayerNavigator(
    private val backStack: MutableList<NavKey>,
    private val playerViewModel: PlayerViewModel,
    private val externalLaunch: MutableState<Boolean>,
    private val activity: Activity?
) {
    /** Plays [item], with the rest of [items] after it. */
    fun play(item: DomainMediaItem, items: List<DomainMediaItem>, audioOnly: Boolean = false) {
        val request = buildPlayQueueRequest(item, items)
        playerViewModel.playQueue(request.items, request.startIndex, audioOnly)
        show(item.uri)
    }

    /** Like [play], from where [item] was left. */
    fun resume(item: DomainMediaItem, items: List<DomainMediaItem>) {
        val request = buildPlayQueueRequest(item, items)
        playerViewModel.resumeQueue(request.items, request.startIndex)
        show(item.uri)
    }

    /** Plays [items] exactly as they are, from [index]. */
    fun playQueue(items: List<DomainMediaItem>, index: Int) {
        playerViewModel.playQueue(items, index)
        show(items[index].uri)
    }

    /** Plays one file the person picked. */
    fun playFile(uri: String) {
        playerViewModel.loadAndPlay(uri)
        show(uri)
    }

    /** Plays a video another app opened. A player that is already on screen is replaced (F-17). */
    fun playForOtherApp(uri: String) {
        playerViewModel.loadAndPlay(uri)
        closePlayerOnTop()
        show(uri, forOtherApp = true)
    }

    /** Opens the player for [uri], which it already has or has just been given. */
    fun show(uri: String, forOtherApp: Boolean = false) {
        externalLaunch.value = forOtherApp
        navigateSingleTop(backStack, PlayerKey(uri))
    }

    /** Opens the player for the video that is loaded, unless it is on screen already. Never loads or restarts one. */
    fun showLoaded(uri: String?) {
        externalLaunch.value = false
        playerKeyToShow(requested = true, currentVideoUri = uri, topOfStack = backStack.lastOrNull())
            ?.let { navigateSingleTop(backStack, it) }
    }

    fun closePlayerOnTop() {
        if (backStack.lastOrNull() is PlayerKey) popBackStack(backStack)
    }

    /** The player was left, by any route. */
    fun onLeft() {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        playerViewModel.onPlayerDismissed(staysInApp = !externalLaunch.value)
        if (externalLaunch.value) {
            externalLaunch.value = false
            activity?.finish()
        }
    }
}

/** What the system asks of the app from outside: a video to open, the notification's tap, the shortcut and the widget. */
@Composable
internal fun LaunchRequests(
    initialLaunchUri: String?,
    onLaunchUriConsumed: () -> Unit,
    showPlayerRequested: Boolean,
    onShowPlayerHandled: () -> Unit,
    continueWatchingRequested: Boolean,
    onContinueWatchingHandled: () -> Unit,
    player: PlayerNavigator,
    loadedVideoUri: () -> String?,
    library: suspend () -> List<DomainMediaItem>,
    onPlayLoaded: () -> Unit
) {
    LaunchedEffect(initialLaunchUri) {
        if (initialLaunchUri != null) {
            player.playForOtherApp(initialLaunchUri)
            onLaunchUriConsumed()
        }
    }

    LaunchedEffect(showPlayerRequested) {
        if (showPlayerRequested) {
            player.showLoaded(loadedVideoUri())
            onShowPlayerHandled()
        }
    }

    // With nothing started, the app simply opens.
    LaunchedEffect(continueWatchingRequested) {
        if (!continueWatchingRequested) return@LaunchedEffect
        val videos = library()
        when (val next = continueWatchingStep(videos, loadedVideoUri())) {
            null -> Unit
            is ContinueWatchingStep.ShowLoaded -> {
                onPlayLoaded()
                player.showLoaded(next.uri)
            }
            is ContinueWatchingStep.Resume -> {
                player.closePlayerOnTop()
                player.resume(next.video, videos)
            }
        }
        onContinueWatchingHandled()
    }
}
