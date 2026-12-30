@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.core.diagnostics

import androidx.media3.common.PlaybackException
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

/**
 * Stable, privacy-preserving Error Taxonomy per spec/04 FR-PLAY-003 and FR-PLAY-004.
 *
 * Maps low-level Media3/ExoPlayer exceptions and codec dumps into user-understandable,
 * searchable taxonomy codes and honest explanations. Never displays raw class dumps,
 * stack traces, or internal format descriptor strings to end users.
 */
data class TaxonomyError(
    val code: String,
    val title: String,
    val whatHappened: String,
    val whatWasTried: String,
    val suggestedActions: List<String>,
    val canSwitchToSoftware: Boolean = false,
    val isRecoverable: Boolean = true
)

object ErrorTaxonomy {

    fun isAudioError(exception: PlaybackException): Boolean {
        val errorCode = exception.errorCode
        if (
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED
        ) {
            return true
        }
        val combinedMessage = "${exception.message.orEmpty()} ${exception.cause?.message.orEmpty()}"
        val isDecoderErrorCode =
            errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        return isDecoderErrorCode && (
            combinedMessage.contains("MediaCodecAudioRenderer", ignoreCase = true) ||
                combinedMessage.contains("AudioTrack", ignoreCase = true) ||
                combinedMessage.contains("audio/", ignoreCase = true) ||
                combinedMessage.contains("FfmpegAudioRenderer", ignoreCase = true) ||
                combinedMessage.contains("FfmpegDecoder", ignoreCase = true)
            )
    }

    /**
     * The video was opened and asked to play, and nothing played. There is no exception to map: the player simply never
     * got going (see the start watchdog in the playback controller). Said plainly, with what is left to try.
     */
    fun playbackNotStarted(seconds: Long, isSoftwareAlreadyAttempted: Boolean, hardwareOnly: Boolean = false): TaxonomyError =
        TaxonomyError(
            code = "PLAYBACK_STALLED",
            title = AppText.get(R.string.error_playback_did_not_start),
            whatHappened = if (isSoftwareAlreadyAttempted) {
                AppText.get(R.string.error_the_video_opened_but_did_not_2, seconds)
            } else {
                AppText.get(R.string.error_the_video_opened_but_did_not, seconds)
            },
            whatWasTried = when {
                isSoftwareAlreadyAttempted -> AppText.get(R.string.error_hardware_decoding_and_then_platform_software)
                // Hardware is the person's choice: the app does not switch decoders behind their back (audit FUNC-10).
                hardwareOnly -> AppText.get(R.string.error_hardware_decoding_only_is_selected_so)
                else -> AppText.get(R.string.error_playback_was_requested_and_the_player)
            },
            suggestedActions = listOfNotNull(
                if (hardwareOnly) AppText.get(R.string.error_choose_software_under_decoder_in_the) else null,
                AppText.get(R.string.error_retry_playback),
                AppText.get(R.string.error_open_video_in_an_external_player),
                AppText.get(R.string.error_copy_diagnostic_report)
            ),
            canSwitchToSoftware = false,
            isRecoverable = true
        )

    fun mapException(
        exception: PlaybackException,
        isSoftwareAlreadyAttempted: Boolean = false
    ): TaxonomyError {
        val errorCode = exception.errorCode
        val rawMessage = exception.message.orEmpty()

        if (isAudioError(exception)) {
            return TaxonomyError(
                code = "AUDIO_INIT_FAILED",
                title = AppText.get(R.string.error_audio_track_incompatible),
                whatHappened = AppText.get(R.string.error_this_videos_audio_stream_uses_a),
                whatWasTried = AppText.get(R.string.error_platform_mediacodec_audio_decoders_and_audio),
                suggestedActions = listOf(
                    AppText.get(R.string.error_switch_to_another_audio_track_if),
                    AppText.get(R.string.error_open_video_in_an_external_player),
                    AppText.get(R.string.error_copy_diagnostic_report)
                ),
                canSwitchToSoftware = false,
                isRecoverable = true
            )
        }

        val isUnsupportedProfileOrExceedsCapabilities = errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            rawMessage.contains("hevc", ignoreCase = true) ||
            rawMessage.contains("hvc1", ignoreCase = true) ||
            rawMessage.contains("10-bit", ignoreCase = true) ||
            rawMessage.contains("L120", ignoreCase = true) ||
            rawMessage.contains("Main10", ignoreCase = true) ||
            rawMessage.contains("Hi10P", ignoreCase = true) ||
            rawMessage.contains("Hi444P", ignoreCase = true) ||
            rawMessage.contains("avc1.F", ignoreCase = true) ||
            rawMessage.contains("NO_EXCEEDS_CAPABILITIES", ignoreCase = true)

        return when {
            errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> {
                if (isUnsupportedProfileOrExceedsCapabilities) {
                    TaxonomyError(
                        code = "UNSUPPORTED_PROFILE",
                        title = AppText.get(R.string.error_decoder_profile_incompatible),
                        whatHappened = if (isSoftwareAlreadyAttempted) {
                            AppText.get(R.string.error_neither_hardware_nor_platform_software_decoders)
                        } else {
                            AppText.get(R.string.error_your_device_hardware_decoder_could_not)
                        },
                        whatWasTried = if (isSoftwareAlreadyAttempted) {
                            AppText.get(R.string.error_hardware_decode_and_platform_software_fallback)
                        } else {
                            AppText.get(R.string.error_hardware_decode_and_automated_fallback_paths)
                        },
                        suggestedActions = if (isSoftwareAlreadyAttempted) {
                            listOf(
                                AppText.get(R.string.error_open_video_in_an_external_player),
                                AppText.get(R.string.error_copy_diagnostic_report)
                            )
                        } else {
                            listOf(
                                AppText.get(R.string.error_try_switching_to_software_decoder),
                                AppText.get(R.string.error_open_video_in_an_external_player),
                                AppText.get(R.string.error_copy_diagnostic_report)
                            )
                        },
                        canSwitchToSoftware = !isSoftwareAlreadyAttempted,
                        isRecoverable = true
                    )
                } else {
                    TaxonomyError(
                        code = "DECODER_FAILURE",
                        title = AppText.get(R.string.error_video_decoder_failed),
                        whatHappened = if (isSoftwareAlreadyAttempted) {
                            AppText.get(R.string.error_both_hardware_and_platform_software_decoders)
                        } else {
                            AppText.get(R.string.error_the_device_video_decoder_encountered_an)
                        },
                        whatWasTried = if (isSoftwareAlreadyAttempted) {
                            AppText.get(R.string.error_platform_hardware_and_software_codec_initializations)
                        } else {
                            AppText.get(R.string.error_platform_codec_initialization_was_attempted)
                        },
                        suggestedActions = if (isSoftwareAlreadyAttempted) {
                            listOf(
                                AppText.get(R.string.error_open_video_in_an_external_player),
                                AppText.get(R.string.error_retry_playback),
                                AppText.get(R.string.error_copy_diagnostic_report)
                            )
                        } else {
                            listOf(
                                AppText.get(R.string.error_try_switching_to_software_decoder),
                                AppText.get(R.string.error_open_video_in_an_external_player),
                                AppText.get(R.string.error_retry_playback)
                            )
                        },
                        canSwitchToSoftware = !isSoftwareAlreadyAttempted,
                        isRecoverable = errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                    )
                }
            }

            errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK -> {
                TaxonomyError(
                    code = "RENDERER_RUNTIME_ERROR",
                    title = AppText.get(R.string.error_display_surface_lost),
                    whatHappened = AppText.get(R.string.error_the_video_rendering_surface_was_detached),
                    whatWasTried = AppText.get(R.string.error_surface_composition_was_re_evaluated),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_resume_playback),
                        AppText.get(R.string.error_open_video_in_an_external_player)
                    ),
                    canSwitchToSoftware = false,
                    isRecoverable = true
                )
            }

            errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> {
                TaxonomyError(
                    code = "UNSUPPORTED_CONTAINER",
                    title = AppText.get(R.string.error_unsupported_container),
                    whatHappened = AppText.get(R.string.error_the_file_format_or_container_structure),
                    whatWasTried = AppText.get(R.string.error_iso_bmff_and_matroska_extractors_were),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_verify_file_integrity),
                        AppText.get(R.string.error_open_video_in_an_external_player)
                    ),
                    canSwitchToSoftware = false,
                    isRecoverable = false
                )
            }

            errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
            errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> {
                TaxonomyError(
                    code = "CORRUPT_MEDIA",
                    title = AppText.get(R.string.error_corrupted_media_file),
                    whatHappened = AppText.get(R.string.error_the_media_file_contains_invalid_or),
                    whatWasTried = AppText.get(R.string.error_media_parsers_attempted_best_effort_stream),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_check_source_file_for_damage),
                        AppText.get(R.string.error_re_copy_or_re_download_the_2)
                    ),
                    canSwitchToSoftware = false,
                    isRecoverable = false
                )
            }

            errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> {
                TaxonomyError(
                    code = "CORRUPT_MEDIA",
                    title = AppText.get(R.string.error_truncated_or_incomplete_file),
                    whatHappened = AppText.get(R.string.error_the_media_file_ended_unexpectedly_before),
                    whatWasTried = AppText.get(R.string.error_direct_stream_read_at_the_requested),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_check_source_file_for_damage),
                        AppText.get(R.string.error_re_copy_or_re_download_the)
                    ),
                    canSwitchToSoftware = false,
                    isRecoverable = false
                )
            }

            errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ||
            errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> {
                val isPermission = errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION
                TaxonomyError(
                    code = if (isPermission) "PERMISSION_LOST" else "IO_STORAGE_UNAVAILABLE",
                    title = if (isPermission) AppText.get(R.string.error_storage_permission_missing) else AppText.get(R.string.error_storage_inaccessible),
                    whatHappened = if (isPermission) {
                        AppText.get(R.string.error_aptura_does_not_have_permission_to)
                    } else {
                        AppText.get(R.string.error_the_media_file_could_not_be)
                    },
                    whatWasTried = AppText.get(R.string.error_direct_storage_read_via_platform_contentresolver),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_grant_storage_permission_in_app_info),
                        AppText.get(R.string.error_rescan_library_or_re_import_the)
                    ),
                    canSwitchToSoftware = false,
                    isRecoverable = false
                )
            }

            errorCode == PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED ||
            errorCode == PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED -> {
                TaxonomyError(
                    code = "DRM_PROTECTED",
                    title = AppText.get(R.string.error_protected_content),
                    whatHappened = AppText.get(R.string.error_this_media_is_protected_with_digital),
                    whatWasTried = AppText.get(R.string.error_drm_scheme_interrogation),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_use_the_provider_app_that_issued)
                    ),
                    canSwitchToSoftware = false,
                    isRecoverable = false
                )
            }

            else -> {
                TaxonomyError(
                    code = "UNKNOWN",
                    title = AppText.get(R.string.error_playback_error),
                    whatHappened = AppText.get(R.string.error_an_unexpected_error_occurred_during_playback, exception.errorCodeName),
                    whatWasTried = AppText.get(R.string.error_standard_media3_playback_pipeline_was_executed),
                    suggestedActions = listOf(
                        AppText.get(R.string.error_retry_playback),
                        AppText.get(R.string.error_open_video_in_an_external_player),
                        AppText.get(R.string.error_copy_diagnostic_report)
                    ),
                    canSwitchToSoftware = !isSoftwareAlreadyAttempted,
                    isRecoverable = true
                )
            }
        }
    }

    /**
     * Formats internal taxonomy codes into clean, human-readable user labels (P2-12).
     */
    fun formatTaxonomyLabel(code: String): String = when (code) {
        "UNSUPPORTED_PROFILE" -> AppText.get(R.string.error_unsupported_codec_profile)
        "DECODER_FAILURE" -> AppText.get(R.string.error_video_decoder_failure)
        "RENDERER_RUNTIME_ERROR" -> AppText.get(R.string.error_display_surface_error)
        "UNSUPPORTED_CONTAINER" -> AppText.get(R.string.error_unsupported_container)
        "CORRUPT_MEDIA" -> AppText.get(R.string.error_corrupted_media_file)
        "PERMISSION_LOST" -> AppText.get(R.string.error_storage_permission_missing)
        "IO_STORAGE_UNAVAILABLE" -> AppText.get(R.string.error_storage_inaccessible)
        "DRM_PROTECTED" -> AppText.get(R.string.error_drm_protected_content)
        "AUDIO_INIT_FAILED" -> AppText.get(R.string.error_audio_track_incompatible)
        "PLAYBACK_STALLED" -> AppText.get(R.string.error_playback_did_not_start)
        else -> code.replace('_', ' ').lowercase().split(' ').joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }
}
