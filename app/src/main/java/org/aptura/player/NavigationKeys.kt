package org.aptura.player

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.ui.library.continueWatching

@Serializable data object MediaLibrary : NavKey
@Serializable data object Onboarding : NavKey
@Serializable data object Settings : NavKey
@Serializable data object OpenSourceLicenses : NavKey
@Serializable data object PlaylistsKey : NavKey
@Serializable data class PlaylistKey(val playlistId: Long) : NavKey
@Serializable data class PlayerKey(val videoUri: String) : NavKey
@Serializable data class MediaDetailsKey(val videoUri: String) : NavKey

/**
 * The player route to open for the playback notification's tap, or null when nothing should be pushed (audit FUNC-05).
 *
 * The route is for the video that is loaded in the player, not one read from the notification, and it is only a way to
 * look at it: opening the route does not load or restart anything (see `PlayerViewModel.openRouteVideo`). Nothing is
 * pushed when nothing is loaded, or when the player is already the screen the person is looking at.
 */
internal fun playerKeyToShow(requested: Boolean, currentVideoUri: String?, topOfStack: NavKey?): PlayerKey? =
    if (requested && !currentVideoUri.isNullOrBlank() && topOfStack !is PlayerKey) PlayerKey(currentVideoUri) else null

/** What the launcher shortcut and the widget do (launch audit ADD-09). */
internal sealed interface ContinueWatchingStep {
    /** The player still has this video: show it, and let it go on from where it is. */
    data class ShowLoaded(val uri: String) : ContinueWatchingStep

    data class Resume(val video: DomainMediaItem) : ContinueWatchingStep
}

/** The first video of the library's "Continue watching" row, or null when nothing in [library] was started. */
internal fun continueWatchingStep(library: List<DomainMediaItem>, loadedUri: String?): ContinueWatchingStep? {
    val video = library.continueWatching(limit = 1).firstOrNull() ?: return null
    return if (video.uri == loadedUri) ContinueWatchingStep.ShowLoaded(video.uri) else ContinueWatchingStep.Resume(video)
}
