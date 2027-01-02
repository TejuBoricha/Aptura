@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import org.aptura.player.R
import org.aptura.player.core.media.MediaLanguageLabels
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainTrackInfo

/*
 * The player groups its tracks; the app numbers the audio tracks, and the subtitle tracks, from 0 across all groups.
 * Everything that turns one into the other is here, so a number always means the same track.
 */

/** One track in the player's own terms. */
private class TrackPosition(val group: Tracks.Group, val indexInGroup: Int) {
    val format: Format get() = group.getTrackFormat(indexInGroup)
    val isSelected: Boolean get() = group.isTrackSelected(indexInGroup)

    /**
     * Exceeding the device's capabilities still plays (ExoPlayer selects such tracks by default); "unsupported" means
     * there is no decoder for it at all (audit FUNC-10).
     */
    val isSupported: Boolean get() = group.isTrackSupported(indexInGroup, /* allowExceedsCapabilities = */ true)
}

private fun Tracks.ofType(trackType: @C.TrackType Int): List<TrackPosition> =
    groups.filter { it.type == trackType }.flatMap { group -> (0 until group.length).map { TrackPosition(group, it) } }

internal fun Tracks.toAudioTracks(): List<DomainTrackInfo> =
    ofType(C.TRACK_TYPE_AUDIO).mapIndexed { index, track -> track.toDomainTrack(index, mimeType = track.format.sampleMimeType) }

/** @param externalLabels the labels of the subtitles that came from a file beside the video */
internal fun Tracks.toSubtitleTracks(externalLabels: Set<String>): List<DomainTrackInfo> =
    ofType(C.TRACK_TYPE_TEXT).mapIndexed { index, track ->
        track.toDomainTrack(index, mimeType = subtitleMimeType(track.format))
            .let { it.copy(isExternal = it.label in externalLabels) }
    }

private fun TrackPosition.toDomainTrack(index: Int, mimeType: String?) = DomainTrackInfo(
    id = format.id ?: "${group.mediaTrackGroup.id}_$indexInGroup",
    index = index,
    label = trackLabel(format, ordinal = index + 1),
    language = format.language,
    isSelected = isSelected,
    isSupported = isSupported,
    mimeType = mimeType
)

/** The file's own name for the track, else its language, else its number; with the channels when they are known. */
private fun trackLabel(format: Format, ordinal: Int): String {
    val ownLabel = format.label
    if (!ownLabel.isNullOrBlank() && !ownLabel.equals("und", ignoreCase = true)) return ownLabel

    val language = MediaLanguageLabels.displayName(format.language)
    val channels = when (format.channelCount) {
        1 -> AppText.get(R.string.player_mono)
        2 -> AppText.get(R.string.player_stereo)
        6 -> AppText.get(R.string.player_5_1_surround)
        8 -> AppText.get(R.string.player_7_1_surround)
        else -> null
    }
    return when {
        language != null -> if (channels != null) "$language ($channels)" else language
        channels != null -> AppText.get(R.string.player_track_2, ordinal, channels)
        else -> AppText.get(R.string.player_track, ordinal)
    }
}

/** Media3 reports subtitles it has already parsed as its own cue format and keeps the original type in the codecs. */
private fun subtitleMimeType(format: Format): String? {
    val reported = format.sampleMimeType.orEmpty()
    val codecs = format.codecs
    return if (reported.equals("application/x-media3-cues", ignoreCase = true) && !codecs.isNullOrBlank()) {
        codecs
    } else {
        reported.takeIf { it.isNotBlank() }
    }
}

/**
 * Makes the player use the track with this number.
 *
 * @return false when the device has no decoder for it, and then nothing changes: it would leave the video silent, or
 * without the subtitles that were asked for. True also when the player lists no such track (yet).
 */
internal fun Player.overrideTrack(trackType: @C.TrackType Int, index: Int): Boolean {
    val track = currentTracks.ofType(trackType).getOrNull(index) ?: return true
    if (!track.isSupported) return false
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.indexInGroup))
        .setTrackTypeDisabled(trackType, false)
        .build()
    return true
}
