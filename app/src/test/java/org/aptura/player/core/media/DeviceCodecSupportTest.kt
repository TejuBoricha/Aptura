package org.aptura.player.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The decoder report is user-facing support data; its labels and honesty notes must stay stable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceCodecSupportTest {

    @Test
    fun mimeTypes_getHumanLabels() {
        assertEquals("H.264 / AVC", DeviceCodecSupport.labelFor("video/avc"))
        assertEquals("H.265 / HEVC", DeviceCodecSupport.labelFor("video/hevc"))
        assertEquals("VP9", DeviceCodecSupport.labelFor("video/x-vnd.on2.vp9"))
        assertEquals("AV1", DeviceCodecSupport.labelFor("video/av01"))
        assertEquals("DTS", DeviceCodecSupport.labelFor("audio/vnd.dts"))
        // Unknown MIME types stay readable instead of disappearing.
        assertEquals("Xyzzy", DeviceCodecSupport.labelFor("video/xyzzy"))
    }

    @Test
    fun report_isSafeOnDevicesWithoutMediaCodecData() {
        val report = DeviceCodecSupport.report()

        assertTrue(report.deviceLabel.contains("Android"))
        assertTrue(report.toPlainText().contains("Video decoders"))
        assertTrue(report.toPlainText().contains("Audio decoders"))
    }

    @Test
    fun report_statesTheNoBundledVideoDecoderPolicy() {
        val text = DeviceCodecSupport.report().toPlainText()

        assertTrue(text.contains("audio only"))
        assertTrue(text.contains("No software video decoders are bundled"))
        assertTrue(CodecSupportReport.FFMPEG_NOTE.contains("external player"))
    }

    /**
     * The bundle holds exactly the decoders in tools/ffmpeg/approved_decoders.txt (spec/11B D2, DEC-020). The note is what a
     * person reads about it, so it must name those and must not say the bundle decodes anything else.
     */
    @Test
    fun ffmpegNote_namesOnlyWhatTheBundleDecodes() {
        val note = CodecSupportReport.FFMPEG_NOTE
        assertTrue(note.contains("ALAC"))
        assertTrue("AC-3 is in the bundle since DEC-021", note.substringBefore("Every other format").contains("AC-3"))
        assertTrue(note.contains("A-law"))
        assertTrue(note.contains("mu-law"))
        // Formats that are left to the device's own decoders are named only as such, in the sentence that says so.
        val leftToTheDevice = note.substringAfter("Every other format")
        for (format in listOf("AAC", "E-AC-3", "DTS", "TrueHD", "FLAC", "MP3")) {
            assertFalse("$format must only appear as decoded by the device", note.substringBefore("Every other format").contains(format))
            assertTrue("$format should be named as the device's own", leftToTheDevice.contains(format))
        }
        assertTrue(note.contains("decoded by this device itself"))
    }

    @Test
    fun ffmpegStatus_saysWhetherTheExtensionLoaded() {
        val empty = CodecSupportReport("device", emptyList(), emptyList())
        assertEquals("FFmpeg audio extension: not loaded", empty.ffmpegStatusLine())
        assertTrue(empty.toPlainText().contains("FFmpeg audio extension: not loaded"))

        val loaded = CodecSupportReport("device", emptyList(), emptyList(), ffmpegVersion = "Lavc63.1.102")
        assertEquals("FFmpeg audio extension: loaded (libavcodec 63.1.102)", loaded.ffmpegStatusLine())
        assertTrue(loaded.toPlainText().contains("loaded (libavcodec 63.1.102)"))
    }

    // --- PROD-G3: pre-playback codec playability assessment ---

    private fun sampleReport(ffmpegVersion: String? = "Lavc63.1.102") = CodecSupportReport(
        deviceLabel = "Pixel - Android 35",
        video = listOf(
            CodecSupportEntry("video/avc", "H.264 / AVC", "c2.exynos.h264.decoder", hardware = true),
            CodecSupportEntry("video/hevc", "H.265 / HEVC", "c2.exynos.hevc.decoder", hardware = true)
        ),
        audio = listOf(
            CodecSupportEntry("audio/mp4a-latm", "AAC", "c2.android.aac.decoder", hardware = false),
            CodecSupportEntry("audio/opus", "Opus", "c2.android.opus.decoder", hardware = false)
        ),
        ffmpegVersion = ffmpegVersion
    )

    @Test
    fun assessPlayability_returnsUnknownWhenUninspectedOrCodecInventoryEmpty() {
        val report = sampleReport()
        assertEquals(
            MediaPlayability.Unknown,
            DeviceCodecSupport.assessPlayability(MediaExtendedMetadata(inspected = false, videoMime = "video/wvc1"), report)
        )
        assertEquals(
            MediaPlayability.Unknown,
            DeviceCodecSupport.assessPlayability(
                MediaExtendedMetadata(inspected = true, videoMime = "video/wvc1"),
                CodecSupportReport("robolectric", emptyList(), emptyList())
            )
        )
    }

    @Test
    fun assessPlayability_identifiesUnsupportedVideoAndUnsupportedAudioAndBundledFfmpegFallbacks() {
        val withFfmpeg = sampleReport(ffmpegVersion = "Lavc63.1.102")
        val withoutFfmpeg = sampleReport(ffmpegVersion = null)

        // Supported H.264 + AAC
        val h264Aac = MediaExtendedMetadata(
            videoCodec = "H.264 / AVC",
            videoMime = "video/avc",
            audioTracks = listOf(AudioTrackMetadata(1, "AAC", 2, 48_000, mime = "audio/aac")),
            inspected = true
        )
        assertEquals(MediaPlayability.Playable, DeviceCodecSupport.assessPlayability(h264Aac, withFfmpeg))

        // Unsupported VC-1 / WMV video
        val vc1 = MediaExtendedMetadata(
            videoCodec = "VC-1 / WMV",
            videoMime = "video/wvc1",
            audioTracks = listOf(AudioTrackMetadata(1, "AAC", 2, 48_000, mime = "audio/mp4a-latm")),
            inspected = true
        )
        assertEquals(MediaPlayability.VideoUnsupported("VC-1 / WMV"), DeviceCodecSupport.assessPlayability(vc1, withFfmpeg))

        // Unsupported DTS audio on a device with no OEM DTS decoder
        val dtsOnly = MediaExtendedMetadata(
            videoCodec = "H.265 / HEVC",
            videoMime = "video/hevc",
            audioTracks = listOf(AudioTrackMetadata(1, "DTS", 6, 48_000, mime = "audio/vnd.dts")),
            inspected = true
        )
        assertEquals(
            MediaPlayability.AudioUnsupported(listOf("DTS")),
            DeviceCodecSupport.assessPlayability(dtsOnly, withFfmpeg)
        )

        // AC-3 is playable when bundled FFmpeg audio extension loaded, and unsupported when not loaded & absent on device
        val ac3 = MediaExtendedMetadata(
            videoCodec = "H.264 / AVC",
            videoMime = "video/avc",
            audioTracks = listOf(AudioTrackMetadata(1, "Dolby Digital (AC-3)", 6, 48_000, mime = "audio/ac3")),
            inspected = true
        )
        assertEquals(MediaPlayability.Playable, DeviceCodecSupport.assessPlayability(ac3, withFfmpeg))
        assertEquals(
            MediaPlayability.AudioUnsupported(listOf("Dolby Digital (AC-3)")),
            DeviceCodecSupport.assessPlayability(ac3, withoutFfmpeg)
        )

        // Multi-track MKV (TrueHD unsupported + AC-3 supported via FFmpeg): overall file is Playable
        val dualTrack = MediaExtendedMetadata(
            videoCodec = "H.265 / HEVC",
            videoMime = "video/hevc",
            audioTracks = listOf(
                AudioTrackMetadata(1, "Dolby TrueHD", 8, 48_000, mime = "audio/true-hd"),
                AudioTrackMetadata(2, "Dolby Digital (AC-3)", 6, 48_000, mime = "audio/ac3")
            ),
            inspected = true
        )
        assertEquals(MediaPlayability.Playable, DeviceCodecSupport.assessPlayability(dualTrack, withFfmpeg))
        assertFalse(DeviceCodecSupport.isAudioMimeSupported("audio/true-hd", withFfmpeg))
        assertTrue(DeviceCodecSupport.isAudioMimeSupported("audio/ac3", withFfmpeg))
    }
}
