@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import java.util.Locale
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DecoderStrategy
import org.aptura.player.domain.model.PlaybackStatsInfo

/**
 * Listens to what the decoders do and turns it into the figures of the stats overlay.
 *
 * @param onChanged called when a figure may have changed, so the owner can publish a new [snapshot]
 */
internal class PlaybackStatsTracker(
    private val player: Player,
    private val onChanged: () -> Unit
) : AnalyticsListener {

    /** The name of the video decoder in use, or blank before there is one. */
    var videoDecoderName = ""
        private set
    private var audioDecoderName = ""
    private var isVideoHardware = true

    /** The last format the video decoder was given. It survives an error, when the player no longer has one. */
    var lastVideoFormat: Format? = null
        private set
    private var lastAudioFormat: Format? = null

    private var droppedFrames = 0

    /** Frames rendered by video renderers that have since been disabled (a decoder change starts a new counter). */
    private var finishedRendererFrames = 0

    /** The enabled video renderer's live counters, and how much of them belongs to earlier items. */
    private var videoCounters: DecoderCounters? = null
    private var videoCountersBaseline = 0

    /** The format of the video that is playing, as well as it is known. */
    val videoFormat: Format? get() = (player as? ExoPlayer)?.videoFormat ?: lastVideoFormat

    /** Starts the counts again for the next video. Its renderer stays enabled and its counter goes on from where it was. */
    fun startNewItem() {
        droppedFrames = 0
        finishedRendererFrames = 0
        videoCountersBaseline = videoCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount } ?: 0
    }

    /** Frames rendered for the current item so far: finished renderers plus the live one. */
    private fun renderedFramesNow(): Int {
        val live = videoCounters?.let { counters ->
            counters.ensureUpdated()
            (counters.renderedOutputBufferCount - videoCountersBaseline).coerceAtLeast(0)
        } ?: 0
        return finishedRendererFrames + live
    }

    fun snapshot(decoderStrategy: Int, audioDelayMs: Long, subtitleDelayMs: Long): PlaybackStatsInfo {
        val video = videoFormat
        val audio = (player as? ExoPlayer)?.audioFormat ?: lastAudioFormat
        val size: VideoSize? = player.videoSize
        val width = video?.width?.takeIf { it > 0 } ?: size?.width ?: 0
        val height = video?.height?.takeIf { it > 0 } ?: size?.height ?: 0
        return PlaybackStatsInfo(
            decoderPath = decoderPath(decoderStrategy),
            isHardwareAccelerated = isVideoHardware && decoderStrategy != DecoderStrategy.SOFTWARE,
            videoDecoderName = videoDecoderName,
            videoMimeType = video?.sampleMimeType.orEmpty(),
            videoCodec = codecOf(video),
            videoResolution = if (width > 0 && height > 0) "${width}x${height}" else "",
            frameRate = video?.frameRate?.takeIf { it > 0f } ?: 0f,
            videoBitrateKbps = kbpsOf(video),
            droppedFrames = droppedFrames,
            dropPercentage = dropPercentage(droppedFrames, renderedFramesNow()),
            audioDecoderName = audioDecoderName,
            audioMimeType = audio?.sampleMimeType.orEmpty(),
            audioCodec = codecOf(audio),
            audioChannels = channelsOf(audio),
            audioSampleRateHz = audio?.sampleRate?.takeIf { it > 0 } ?: 0,
            audioBitrateKbps = kbpsOf(audio),
            audioDelayMs = audioDelayMs,
            subtitleDelayMs = subtitleDelayMs,
            hdrFormat = hdrFormatOf(video)
        )
    }

    private fun decoderPath(strategy: Int): String = AppText.get(
        when {
            strategy == DecoderStrategy.SOFTWARE -> R.string.player_software_override
            !isVideoHardware -> R.string.player_software_fallback
            strategy == DecoderStrategy.HARDWARE -> R.string.player_hardware_forced
            else -> R.string.player_auto_hardware
        }
    )

    private fun codecOf(format: Format?): String =
        format?.codecs ?: format?.sampleMimeType?.substringAfter('/') ?: ""

    private fun kbpsOf(format: Format?): Int = format?.bitrate?.takeIf { it > 0 }?.div(1000) ?: 0

    private fun channelsOf(format: Format?): String = when (format?.channelCount) {
        1 -> AppText.get(R.string.player_mono_1_ch)
        2 -> AppText.get(R.string.player_stereo_2_ch)
        6 -> AppText.get(R.string.common_5_1_surround_6_ch)
        8 -> AppText.get(R.string.common_7_1_surround_8_ch)
        null -> AppText.get(R.string.common_unknown)
        else -> "${format.channelCount} ch"
    }

    private fun hdrFormatOf(format: Format?): String {
        val isDolbyVision = format?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
            format?.codecs?.let { it.startsWith("dvhe") || it.startsWith("dvh1") || it.startsWith("dav1") } == true
        return when {
            isDolbyVision -> "Dolby Vision"
            format?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ)"
            format?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HDR (HLG)"
            else -> "SDR"
        }
    }

    override fun onVideoEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        videoCounters = decoderCounters
        videoCountersBaseline = 0
    }

    override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        // Keep what this renderer drew, so a decoder change in the middle of an item does not zero the count.
        finishedRendererFrames = renderedFramesNow()
        videoCounters = null
        videoCountersBaseline = 0
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long
    ) {
        videoDecoderName = decoderName
        isVideoHardware = !isSoftwareDecoderName(decoderName)
        onChanged()
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long
    ) {
        audioDecoderName = decoderName
        onChanged()
    }

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        this.droppedFrames += droppedFrames
        onChanged()
    }

    override fun onVideoSizeChanged(eventTime: AnalyticsListener.EventTime, videoSize: VideoSize) = onChanged()

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?
    ) {
        lastVideoFormat = format
        onChanged()
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?
    ) {
        lastAudioFormat = format
        onChanged()
    }
}

private fun isSoftwareDecoderName(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return lower.startsWith("c2.android.") || lower.startsWith("omx.google.") ||
        lower.contains(".sw.") || lower.endsWith(".sw") || lower.contains("software") || lower.contains("ffmpeg")
}

/** Fewer frames than this (about a second of video) say nothing about a rate. */
internal const val MIN_FRAMES_FOR_DROP_RATE = 30

/**
 * Share of frames dropped, as a percentage, for the stats overlay (audit FUNC-10). The overlay turns the line into a
 * warning above 5%, so a rate from the first few frames (one drop in two would read 50%) is held back until there are
 * [MIN_FRAMES_FOR_DROP_RATE] frames to judge by; the count of dropped frames is shown regardless.
 */
internal fun dropPercentage(dropped: Int, rendered: Int): Float {
    val total = dropped + rendered
    if (total < MIN_FRAMES_FOR_DROP_RATE || dropped <= 0) return 0f
    val raw = dropped.toFloat() / total.toFloat() * 100f
    return kotlin.math.round(raw * 10f) / 10f
}
