package org.aptura.player.domain.usecase

import org.aptura.player.domain.model.TrackLanguages
import org.aptura.player.domain.model.DomainMediaItem
import kotlin.math.abs

/** The Settings defaults a video follows unless it has a choice of its own. */
data class PlaybackDefaults(
    val speed: Float = 1.0f,
    val decoderStrategy: Int = 0,
    val audioDelayMs: Long = 0L
)

/**
 * How one video starts: its own saved choices, the Settings defaults where it has none, and the place to resume from.
 * The one place for these rules, so the player (which applies them) and the screen (which shows them) always agree.
 */
data class ItemStartSettings(
    val speed: Float,
    val speedIsOwn: Boolean,
    val decoderStrategy: Int,
    val decoderIsOwn: Boolean,
    val audioDelayMs: Long,
    val audioDelayIsOwn: Boolean,
    val subtitleDelayMs: Long,
    /** Where to resume, or null to start from the beginning. */
    val startPositionMs: Long?,
    /** What was last chosen by hand in this video's folder. */
    val languages: TrackLanguages = TrackLanguages()
) {
    companion object {
        fun of(
            item: DomainMediaItem,
            defaults: PlaybackDefaults,
            languages: TrackLanguages = TrackLanguages()
        ): ItemStartSettings {
            val speedIsOwn = item.speedOverridden ||
                (item.playbackSpeed > 0f && abs(item.playbackSpeed - 1.0f) > 0.001f)
            val audioDelayIsOwn = item.audioDelayOverridden || item.audioDelayMs != 0L
            return ItemStartSettings(
                speed = if (speedIsOwn && item.playbackSpeed > 0f) item.playbackSpeed else defaults.speed,
                speedIsOwn = speedIsOwn,
                decoderStrategy = item.decoderStrategy ?: defaults.decoderStrategy,
                decoderIsOwn = item.decoderStrategy != null,
                audioDelayMs = if (audioDelayIsOwn) item.audioDelayMs else defaults.audioDelayMs,
                audioDelayIsOwn = audioDelayIsOwn,
                subtitleDelayMs = item.subtitleDelayMs,
                startPositionMs = ResumeRules.resumeStartMs(item.playbackPositionMs, item.durationMs, item.isCompleted),
                languages = languages
            )
        }
    }
}
