@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.core.media

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import androidx.annotation.VisibleForTesting
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import java.util.Locale
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

/**
 * Pre-playback compatibility assessment for a local media file against this device's decoders (audit PROD-G3).
 * Never blocks Play (containers and OEM aliases can still surprise), and never guesses when inspection or the codec
 * inventory is unavailable ([Unknown]).
 */
sealed interface MediaPlayability {
    data object Unknown : MediaPlayability
    data object Playable : MediaPlayability
    data class VideoUnsupported(val codecLabel: String) : MediaPlayability
    data class AudioUnsupported(val unsupportedCodecs: List<String>) : MediaPlayability
}

/** One MIME type the platform can decode, with the best decoder the device exposes for it. */
data class CodecSupportEntry(
    val mime: String,
    val label: String,
    val decoderName: String,
    val hardware: Boolean
)

/**
 * Read-only snapshot of this device's MediaCodec capabilities.
 *
 * Aptura deliberately ships **no software video decoders** (ADR-010: patent-pool safe, LGPL-clean build). Video is
 * therefore always platform-decoded; this report is the honest answer to "will my phone play this?", and the data a
 * support report needs. It never touches the network and contains no file paths.
 */
data class CodecSupportReport(
    val deviceLabel: String,
    val video: List<CodecSupportEntry>,
    val audio: List<CodecSupportEntry>,
    /** libavcodec's identification string (for example `Lavc63.1.102`) when the bundled audio extension loaded, or null when it did not. */
    val ffmpegVersion: String? = null
) {
    /**
     * Whether the bundled audio extension is really there. A release build can lose it without any crash (the native
     * library is found by name), so the report says so instead of leaving a support conversation to guess.
     */
    fun ffmpegStatusLine(): String =
        ffmpegVersionNumber?.let { "FFmpeg audio extension: loaded (libavcodec $it)" } ?: "FFmpeg audio extension: not loaded"

    /** "63.1.102" of `Lavc63.1.102`, or null when the extension did not load. */
    val ffmpegVersionNumber: String? get() = ffmpegVersion?.removePrefix("Lavc")

    fun toPlainText(): String = buildString {
        appendLine("Aptura device codec report")
        appendLine(deviceLabel)
        appendLine()
        appendLine("Video decoders (platform MediaCodec)")
        if (video.isEmpty()) {
            appendLine("  none reported")
        } else {
            video.forEach { entry ->
                appendLine("  ${entry.label} - ${if (entry.hardware) "hardware" else "software"} - ${entry.decoderName}")
            }
        }
        appendLine()
        appendLine("Audio decoders (platform MediaCodec)")
        if (audio.isEmpty()) {
            appendLine("  none reported")
        } else {
            audio.forEach { entry ->
                appendLine("  ${entry.label} - ${if (entry.hardware) "hardware" else "software"} - ${entry.decoderName}")
            }
        }
        appendLine()
        appendLine(ffmpegStatusLine())
        appendLine(FFMPEG_NOTE)
    }

    companion object {
        /**
         * What the bundled extension decodes (spec/11B D2, DEC-020, DEC-021): only the audio formats that are free to ship and
         * that Android does not guarantee on every device. Everything else is the device's own decoder (E-AC-3 is held back on
         * purpose), and the wording names formats factually without claiming a capability or a licence (spec/11B section 6).
         * ExoPlayer prefers the platform decoder when there is one, hence "used when the device has no decoder of its own".
         */
        const val FFMPEG_NOTE =
            "Bundled FFmpeg extension: audio only, and only ALAC, AC-3 and G.711 A-law and mu-law, used when the device " +
                "has no decoder of its own for them. Every other format, " +
                "including AAC, E-AC-3, DTS, TrueHD, FLAC and MP3, is decoded by this device itself. " +
                "No software video decoders are bundled; video codecs the device cannot decode here can be " +
                "opened in an external player."
    }
}

object DeviceCodecSupport {

    private val videoOrder = listOf(
        "video/avc",
        "video/hevc",
        "video/x-vnd.on2.vp9",
        "video/x-vnd.on2.vp8",
        "video/av01",
        "video/mp4v-es",
        "video/mpeg2",
        "video/3gpp",
        "video/dolby-vision"
    )

    private val labels = mapOf(
        "video/avc" to "H.264 / AVC",
        "video/hevc" to "H.265 / HEVC",
        "video/x-vnd.on2.vp8" to "VP8",
        "video/x-vnd.on2.vp9" to "VP9",
        "video/av01" to "AV1",
        "video/mp4v-es" to "MPEG-4 Part 2",
        "video/mpeg2" to "MPEG-2",
        "video/3gpp" to "H.263",
        "video/dolby-vision" to "Dolby Vision",
        "video/x-ms-wmv" to "WMV / VC-1",
        "audio/mp4a-latm" to "AAC",
        "audio/ac3" to "AC-3",
        "audio/eac3" to "E-AC-3",
        "audio/vnd.dts" to "DTS",
        "audio/vnd.dts.hd" to "DTS-HD",
        "audio/true-hd" to "TrueHD",
        "audio/flac" to "FLAC",
        "audio/alac" to "ALAC",
        "audio/mpeg" to "MP3",
        "audio/opus" to "Opus",
        "audio/vorbis" to "Vorbis",
        "audio/raw" to "PCM",
        "audio/pcm" to "PCM"
    )

    /** Human label for a MediaCodec MIME type, falling back to the subtype so unknown codecs stay readable. */
    internal fun labelFor(mime: String): String =
        labels[mime] ?: mime.substringAfter('/').replace('-', ' ').replaceFirstChar { it.uppercase() }

    @Volatile
    private var cachedSnapshot: CodecSupportReport? = null

    /**
     * Cached device decoder snapshot for repeated details-sheet checks; a device's platform codecs do not change
     * within a running app process.
     */
    fun cachedReport(): CodecSupportReport {
        cachedSnapshot?.let { return it }
        return report().also { snapshot ->
            if (snapshot.video.isNotEmpty() || snapshot.audio.isNotEmpty()) {
                cachedSnapshot = snapshot
            }
        }
    }

    @VisibleForTesting
    internal fun clearCacheForTesting() {
        cachedSnapshot = null
    }

    private val bundledFfmpegAudioMimes = setOf(
        "audio/alac",
        "audio/ac3",
        "audio/g711-alaw",
        "audio/g711-mlaw"
    )

    private val nativePcmAudioMimes = setOf(
        "audio/raw",
        "audio/pcm"
    )

    private val videoMimeAliases: Map<String, Set<String>> = mapOf(
        "video/wvc1" to setOf("video/wvc1", "video/vc1", "video/x-ms-wmv"),
        "video/vc1" to setOf("video/vc1", "video/wvc1", "video/x-ms-wmv"),
        "video/x-ms-wmv" to setOf("video/x-ms-wmv", "video/wvc1", "video/vc1"),
        "video/mpeg" to setOf("video/mpeg", "video/mpeg2"),
        "video/mpeg2" to setOf("video/mpeg2", "video/mpeg"),
        "video/mp4" to setOf("video/mp4v-es", "video/avc"),
        "video/xvid" to setOf("video/mp4v-es", "video/xvid"),
        "video/divx" to setOf("video/mp4v-es", "video/divx", "video/x-divx"),
        "video/x-divx" to setOf("video/mp4v-es", "video/x-divx", "video/divx")
    )

    private val audioMimeAliases: Map<String, Set<String>> = mapOf(
        "audio/aac" to setOf("audio/mp4a-latm", "audio/aac"),
        "audio/mp4a-latm" to setOf("audio/mp4a-latm", "audio/aac"),
        "audio/dts" to setOf("audio/vnd.dts", "audio/dts"),
        "audio/vnd.dts" to setOf("audio/vnd.dts", "audio/dts"),
        "audio/mp3" to setOf("audio/mpeg", "audio/mp3"),
        "audio/mpeg" to setOf("audio/mpeg", "audio/mp3"),
        "audio/eac3-joc" to setOf("audio/eac3", "audio/eac3-joc")
    )

    fun isVideoMimeSupported(mime: String?, report: CodecSupportReport): Boolean {
        val clean = mime?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return true
        if (report.video.isEmpty() && report.audio.isEmpty()) return true
        val accepted = videoMimeAliases[clean] ?: setOf(clean)
        return report.video.any { it.mime.lowercase(Locale.US) in accepted }
    }

    fun isAudioMimeSupported(mime: String?, report: CodecSupportReport): Boolean {
        val clean = mime?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return true
        if (report.video.isEmpty() && report.audio.isEmpty()) return true
        if (clean in nativePcmAudioMimes) return true
        if (report.ffmpegVersion != null && clean in bundledFfmpegAudioMimes) return true
        val accepted = audioMimeAliases[clean] ?: setOf(clean)
        return report.audio.any { it.mime.lowercase(Locale.US) in accepted }
    }

    /**
     * Evaluates whether [metadata] uses a video or audio codec absent from [report] (audit PROD-G3).
     * Returns [MediaPlayability.Unknown] when the file could not be inspected or when the runtime exposes no codec list.
     */
    fun assessPlayability(metadata: MediaExtendedMetadata, report: CodecSupportReport): MediaPlayability {
        if (!metadata.inspected) return MediaPlayability.Unknown
        if (report.video.isEmpty() && report.audio.isEmpty()) return MediaPlayability.Unknown

        val videoMime = metadata.videoMime?.takeIf { it.isNotBlank() }
        if (videoMime != null && !isVideoMimeSupported(videoMime, report)) {
            val label = metadata.videoCodec?.takeIf { it.isNotBlank() } ?: labelFor(videoMime)
            return MediaPlayability.VideoUnsupported(label)
        }

        if (metadata.audioTracks.isNotEmpty() &&
            metadata.audioTracks.none { isAudioMimeSupported(it.mime, report) }
        ) {
            val codecs = metadata.audioTracks
                .map { track ->
                    track.codec.takeIf { it.isNotBlank() }
                        ?: track.mime?.let(::labelFor)
                        ?: AppText.get(R.string.common_unknown)
                }
                .distinct()
            return MediaPlayability.AudioUnsupported(codecs)
        }

        return MediaPlayability.Playable
    }

    fun report(): CodecSupportReport = runCatching {
        val infos = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .filter { !it.isEncoder }
            .filterNot { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && it.isAlias }

        val video = decodeEntries(infos, "video/").sortedWith(
            compareBy(
                { entry -> videoOrder.indexOf(entry.mime).let { if (it < 0) Int.MAX_VALUE else it } },
                { it.label }
            )
        )
        val audio = decodeEntries(infos, "audio/").sortedBy { it.label }

        CodecSupportReport(
            deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL} - Android ${Build.VERSION.SDK_INT}",
            video = video,
            audio = audio,
            ffmpegVersion = ffmpegVersion()
        )
    }.getOrElse {
        CodecSupportReport(
            deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL} - Android ${Build.VERSION.SDK_INT}",
            video = emptyList(),
            audio = emptyList(),
            ffmpegVersion = ffmpegVersion()
        )
    }

    /** FFmpeg's version when its native libraries loaded in this process, otherwise null. Never throws. */
    private fun ffmpegVersion(): String? = runCatching {
        if (FfmpegLibrary.isAvailable()) FfmpegLibrary.getVersion() ?: "unknown version" else null
    }.getOrNull()

    private fun decodeEntries(infos: List<MediaCodecInfo>, prefix: String): List<CodecSupportEntry> {
        val byMime = linkedMapOf<String, CodecSupportEntry>()
        infos.forEach { info ->
            info.supportedTypes.filter { it.startsWith(prefix) }.forEach { mime ->
                val candidate = CodecSupportEntry(
                    mime = mime,
                    label = labelFor(mime),
                    decoderName = info.name,
                    hardware = isHardware(info)
                )
                val existing = byMime[mime]
                // Prefer a hardware decoder when the device exposes both kinds for the same MIME.
                if (existing == null || (!existing.hardware && candidate.hardware)) {
                    byMime[mime] = candidate
                }
            }
        }
        return byMime.values.toList()
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            // Pre-Q has no capability flag; Google's software codecs are the only reliable naming convention.
            !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
        }
}
