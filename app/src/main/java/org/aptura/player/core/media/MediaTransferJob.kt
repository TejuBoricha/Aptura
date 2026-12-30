package org.aptura.player.core.media

import kotlinx.serialization.Serializable

/** Why a transfer stopped before the copy phase completed. Per-file failures live in [MediaTransferJob.failedUris]. */
@Serializable
enum class MediaTransferFailure {
    NOT_ENOUGH_SPACE,
    PROVIDER,
    UNKNOWN
}

/**
 * A transfer journal, persisted before the first byte is written. It is the single source of truth for a transfer
 * that outlives the library screen: WorkManager can restart the worker after process death, and the next run resumes
 * from [copiedUris] instead of writing the same videos again.
 *
 * [id] is the transfer's identity and stays stable across WorkManager retries; it is deliberately not the WorkRequest
 * UUID, because a resumed run is a new request.
 */
@Serializable
data class MediaTransferJob(
    val id: String,
    val sources: List<String>,
    val destination: String,
    val isMove: Boolean,
    val fromClipboard: Boolean,
    val copiedUris: List<String> = emptyList(),
    val failedUris: List<String> = emptyList(),
    val inProgressSource: String? = null,
    val inProgressDestination: String? = null,
    val inProgressBytes: Long = 0L,
    val inProgressSourceSize: Long = 0L,
    val copyFinished: Boolean = false,
    val cancelled: Boolean = false,
    val failure: MediaTransferFailure? = null,
    val requiredBytes: Long? = null,
    val availableBytes: Long? = null
) {
    val totalFiles: Int get() = sources.distinct().size

    /** Sources that still need a destination document. */
    val remainingUris: List<String> get() = sources.distinct() - copiedUris.toSet()
}
