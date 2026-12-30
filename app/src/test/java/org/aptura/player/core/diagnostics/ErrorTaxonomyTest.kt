@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.core.diagnostics

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ErrorTaxonomyTest {

    @Test
    fun mapException_hevc10BitDecodingFailed_mapsToUnsupportedProfile() {
        val rawMessage = "MediaCodecVideoRenderer error, index=0, format=Format(1, null, null, video/hevc, hvc1.4.10.L120.9E.08, -1, und, [1920, 1080, -1.0, null], [-1, -1]), format_supported=YES"
        val exception = PlaybackException(rawMessage, null, PlaybackException.ERROR_CODE_DECODING_FAILED)

        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("UNSUPPORTED_PROFILE", taxonomy.code)
        assertEquals("Decoder Profile Incompatible", taxonomy.title)
        assertTrue(taxonomy.canSwitchToSoftware)
        assertTrue(taxonomy.isRecoverable)
        assertTrue(taxonomy.whatHappened.contains("10-bit HEVC profile"))
        assertFalse("Must never leak raw Format string", taxonomy.whatHappened.contains("format=Format"))
        assertFalse("Must never leak raw renderer name", taxonomy.whatHappened.contains("MediaCodecVideoRenderer"))
    }

    @Test
    fun mapException_decoderInitFailure_mapsToDecoderFailureAndNotRecoverable() {
        val exception = PlaybackException("Decoder initialization failed", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("DECODER_FAILURE", taxonomy.code)
        assertTrue(taxonomy.canSwitchToSoftware)
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_decodingFailed_isRecoverable() {
        val exception = PlaybackException("Decoding frame failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("DECODER_FAILURE", taxonomy.code)
        assertTrue(taxonomy.canSwitchToSoftware)
        assertTrue(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_unsupportedContainer_mapsToUnsupportedContainer() {
        val exception = PlaybackException("No extractor found", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("UNSUPPORTED_CONTAINER", taxonomy.code)
        assertFalse(taxonomy.canSwitchToSoftware)
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_corruptMedia_mapsToCorruptMedia() {
        val exception = PlaybackException("Corrupt data", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("CORRUPT_MEDIA", taxonomy.code)
        assertEquals("Corrupted Media File", taxonomy.title)
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_truncatedMedia_readPositionOutOfRange_mapsToCorruptMediaNotStorageInaccessible() {
        // Truncated MP4 or premature EOF during media read (UX-04)
        val exception = PlaybackException("Position out of range", null, PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("CORRUPT_MEDIA", taxonomy.code)
        assertEquals("Truncated or Incomplete File", taxonomy.title)
        assertFalse("Must never mislead user to think storage is unmounted or permission lost", taxonomy.title.contains("Storage"))
        assertFalse(taxonomy.whatHappened.contains("storage may have unmounted"))
        assertTrue("Must advise checking file for damage or re-downloading", taxonomy.suggestedActions.contains("Check source file for damage"))
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_fileNotFound_mapsToStorageInaccessible() {
        val exception = PlaybackException("File missing", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("IO_STORAGE_UNAVAILABLE", taxonomy.code)
        assertEquals("Storage Inaccessible", taxonomy.title)
        assertTrue(taxonomy.whatHappened.contains("storage may have unmounted or the file was moved"))
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_permissionLost_mapsToPermissionLost() {
        val exception = PlaybackException("Permission denied", null, PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("PERMISSION_LOST", taxonomy.code)
        assertEquals("Storage Permission Missing", taxonomy.title)
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_drmProtected_mapsToDrmProtected() {
        val exception = PlaybackException("DRM unsupported", null, PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("DRM_PROTECTED", taxonomy.code)
        assertFalse(taxonomy.isRecoverable)
    }

    @Test
    fun mapException_whenSoftwareAlreadyAttempted_disablesSwitchToSoftware() {
        val rawMessage = "MediaCodecVideoRenderer error, format=Format(video/hevc, Main10)"
        val exception = PlaybackException(rawMessage, null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        val taxonomy = ErrorTaxonomy.mapException(exception, isSoftwareAlreadyAttempted = true)

        assertEquals("UNSUPPORTED_PROFILE", taxonomy.code)
        assertFalse("Must not allow switching to software if already attempted", taxonomy.canSwitchToSoftware)
        assertFalse("Suggested actions must not suggest software switch", taxonomy.suggestedActions.contains("Try switching to Software Decoder"))
        assertTrue("Must advise external player", taxonomy.suggestedActions.contains("Open video in an external player app"))
        assertTrue(taxonomy.whatHappened.contains("Neither hardware nor platform software decoders"))
    }

    @Test
    fun mapException_runtimeCheckFailed_mapsToRendererRuntimeError() {
        val exception = PlaybackException("Surface released", null, PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK)
        val taxonomy = ErrorTaxonomy.mapException(exception)

        assertEquals("RENDERER_RUNTIME_ERROR", taxonomy.code)
        assertEquals("Display Surface Lost", taxonomy.title)
        assertFalse(taxonomy.canSwitchToSoftware)
        assertTrue(taxonomy.isRecoverable)
        assertTrue(taxonomy.whatHappened.contains("rendering surface was detached"))
    }

    @Test
    fun formatTaxonomyLabel_convertsKnownCodesToHumanReadableLabels() {
        assertEquals("Unsupported Codec Profile", ErrorTaxonomy.formatTaxonomyLabel("UNSUPPORTED_PROFILE"))
        assertEquals("Video Decoder Failure", ErrorTaxonomy.formatTaxonomyLabel("DECODER_FAILURE"))
        assertEquals("Display Surface Error", ErrorTaxonomy.formatTaxonomyLabel("RENDERER_RUNTIME_ERROR"))
        assertEquals("Unsupported Container", ErrorTaxonomy.formatTaxonomyLabel("UNSUPPORTED_CONTAINER"))
        assertEquals("Corrupted Media File", ErrorTaxonomy.formatTaxonomyLabel("CORRUPT_MEDIA"))
        assertEquals("Storage Permission Missing", ErrorTaxonomy.formatTaxonomyLabel("PERMISSION_LOST"))
        assertEquals("Storage Inaccessible", ErrorTaxonomy.formatTaxonomyLabel("IO_STORAGE_UNAVAILABLE"))
        assertEquals("DRM Protected Content", ErrorTaxonomy.formatTaxonomyLabel("DRM_PROTECTED"))
        assertEquals("Audio Track Incompatible", ErrorTaxonomy.formatTaxonomyLabel("AUDIO_INIT_FAILED"))
        assertEquals("Custom Codec Error", ErrorTaxonomy.formatTaxonomyLabel("CUSTOM_CODEC_ERROR"))
    }

    @Test
    fun mapException_audioTrackInitOrDtsDecodeFailed_mapsToAudioInitFailed() {
        val dtsError = PlaybackException(
            "MediaCodecAudioRenderer error, format=Format(2, null, null, audio/vnd.dts, null, -1, en)",
            null,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        )
        val dtsTaxonomy = ErrorTaxonomy.mapException(dtsError)
        assertEquals("AUDIO_INIT_FAILED", dtsTaxonomy.code)
        assertEquals("Audio Track Incompatible", dtsTaxonomy.title)
        assertFalse("Audio errors should not offer video software decoder switch", dtsTaxonomy.canSwitchToSoftware)

        val audioTrackError = PlaybackException(
            "AudioTrack init failed",
            null,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
        )
        val trackTaxonomy = ErrorTaxonomy.mapException(audioTrackError)
        assertEquals("AUDIO_INIT_FAILED", trackTaxonomy.code)
    }
    // --- Audit FUNC-10: with Hardware chosen the software decoder is never tried by itself ---

    @Test
    fun playbackNotStarted_withHardwareOnly_saysTheSoftwareDecoderWasNotTried_andWhereToChooseIt() {
        val taxonomy = ErrorTaxonomy.playbackNotStarted(seconds = 8, isSoftwareAlreadyAttempted = false, hardwareOnly = true)

        assertEquals("PLAYBACK_STALLED", taxonomy.code)
        assertTrue(taxonomy.whatWasTried, taxonomy.whatWasTried.contains("Hardware"))
        assertTrue(taxonomy.whatWasTried, taxonomy.whatWasTried.contains("not tried"))
        assertTrue(taxonomy.suggestedActions.first(), taxonomy.suggestedActions.first().contains("Software"))
        assertFalse("it must not claim the software decoder was tried", taxonomy.whatHappened.contains("even after"))
    }

    @Test
    fun playbackNotStarted_withoutHardwareOnly_isAsBefore() {
        val auto = ErrorTaxonomy.playbackNotStarted(seconds = 8, isSoftwareAlreadyAttempted = false)
        val afterSoftware = ErrorTaxonomy.playbackNotStarted(seconds = 8, isSoftwareAlreadyAttempted = true)

        assertEquals("Playback was requested and the player was waited on.", auto.whatWasTried)
        assertTrue(afterSoftware.whatHappened.contains("even after switching to the software decoder"))
    }
}
