package org.aptura.player.data.transfer

import org.aptura.player.R
import org.aptura.player.core.media.MediaTransferFailure
import org.aptura.player.core.media.MediaTransferJob
import android.content.Context
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.aptura.player.core.media.MediaFileTransfer
import org.aptura.player.core.media.MediaTransferProgress
import org.aptura.player.core.media.PartialDestination
import org.aptura.player.core.platform.AppText

/**
 * Copies a batch into a SAF tree, resuming from [MediaTransferJournal] after WorkManager restarts the process or
 * preempts a long run. Checkpointed partial destination files are retained across WorkManager's 10-minute slices and
 * resumed by verified byte offset (audit DATA-03, DEC-016). It intentionally does not post a notification: R1 posts no
 * non-media notifications, because that would break the media-session `POST_NOTIFICATIONS` exemption (FR-PLAT-002).
 * Progress and Cancel live in the library's dock; the journal keeps the job safe while the library is gone.
 */
class MediaTransferWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    @VisibleForTesting
    internal var onCheckpointForTesting: (suspend (verifiedBytes: Long) -> Unit)? = null

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val jobId = inputData.getString(KEY_JOB_ID) ?: return@withContext Result.failure()
        val checkpointBytes = inputData.getLong(
            KEY_CHECKPOINT_BYTES,
            MediaFileTransfer.DEFAULT_CHECKPOINT_BYTES
        )
        val initial = MediaTransferJournal.read(applicationContext)
            ?.takeIf { it.id == jobId }
            ?: return@withContext Result.failure()
        if (initial.cancelled) {
            removePartialFromPreviousRun(initial)
            return@withContext Result.failure()
        }
        if (initial.copyFinished) return@withContext Result.success()

        try {
            val candidatePartial = initial.resumablePartial()
            val verifiedAllocatedBytes = if (candidatePartial != null) {
                MediaFileTransfer.verifiedPartialBytesOnDisk(applicationContext, candidatePartial)
            } else {
                0L
            }
            val activeResumePartial = if (candidatePartial != null && verifiedAllocatedBytes > 0L) {
                candidatePartial
            } else {
                removePartialFromPreviousRun(initial)
                null
            }

            val remaining = initial.remainingUris
            if (remaining.isEmpty()) {
                complete(jobId) { it.copy(copyFinished = true) }
                return@withContext Result.success()
            }

            // Ask the destination before writing a byte, subtracting bytes already held by a verified partial file.
            // A provider that reports no quota is allowed to try.
            val space = MediaFileTransfer.measureSpace(
                context = applicationContext,
                sourceUris = remaining,
                destination = initial.destination,
                alreadyAllocatedBytes = verifiedAllocatedBytes
            )
            if (!space.hasEnoughSpace) {
                activeResumePartial?.let {
                    MediaFileTransfer.deletePartial(applicationContext, it.destinationUri)
                }
                MediaTransferJournal.update(applicationContext) { current ->
                    if (current.id != jobId) current else current.copy(
                        copyFinished = true,
                        failure = MediaTransferFailure.NOT_ENOUGH_SPACE,
                        requiredBytes = space.requiredBytes,
                        availableBytes = space.availableBytes,
                        inProgressSource = null,
                        inProgressDestination = null,
                        inProgressBytes = 0L,
                        inProgressSourceSize = 0L
                    )
                }
                return@withContext Result.failure()
            }

            val result = MediaFileTransfer.copy(
                context = applicationContext,
                sourceUris = initial.sources,
                destination = initial.destination,
                skipCopied = initial.copiedUris.toSet(),
                resumePartial = activeResumePartial,
                retainPartialOnCancel = true,
                checkpointIntervalBytes = checkpointBytes,
                onDocumentCreated = { source, destination ->
                    update(jobId) {
                        it.copy(
                            inProgressSource = source,
                            inProgressDestination = destination.toString(),
                            inProgressBytes = 0L,
                            inProgressSourceSize = 0L
                        )
                    }
                },
                onPartialCheckpoint = { source, destination, verifiedBytes, expectedSourceSize ->
                    update(jobId) {
                        it.copy(
                            inProgressSource = source,
                            inProgressDestination = destination.toString(),
                            inProgressBytes = verifiedBytes,
                            inProgressSourceSize = expectedSourceSize
                        )
                    }
                    onCheckpointForTesting?.invoke(verifiedBytes)
                },
                onPartialDiscarded = { source ->
                    update(jobId) {
                        if (it.inProgressSource == source) {
                            it.copy(
                                inProgressSource = null,
                                inProgressDestination = null,
                                inProgressBytes = 0L,
                                inProgressSourceSize = 0L
                            )
                        } else {
                            it
                        }
                    }
                },
                onSourceCopied = { source, _ ->
                    update(jobId) {
                        it.copy(
                            copiedUris = (it.copiedUris + source).distinct(),
                            inProgressSource = null,
                            inProgressDestination = null,
                            inProgressBytes = 0L,
                            inProgressSourceSize = 0L
                        )
                    }
                },
                onProgress = { progress -> setProgress(progress.toWorkData()) }
            )

            MediaTransferJournal.update(applicationContext) { current ->
                if (current.id != jobId) current else current.copy(
                    copiedUris = result.copiedUris,
                    failedUris = result.failedUris,
                    copyFinished = true,
                    inProgressSource = null,
                    inProgressDestination = null,
                    inProgressBytes = 0L,
                    inProgressSourceSize = 0L,
                    failure = null
                )
            }
            Result.success()
        } catch (cancel: CancellationException) {
            // If the user explicitly cancelled (or 0 bytes were checkpointed), remove any partial destination.
            // Otherwise WorkManager preempted a long run: retain the flushed partial file and its byte checkpoint
            // so the next run continues where this one stopped (audit DATA-03, DEC-016).
            val latest = MediaTransferJournal.read(applicationContext)?.takeIf { it.id == jobId }
            if (latest?.cancelled == true || (latest != null && latest.inProgressBytes <= 0L)) {
                latest.inProgressDestination?.let { partial ->
                    MediaFileTransfer.deletePartial(applicationContext, partial.toUri())
                }
                MediaTransferJournal.update(applicationContext) { current ->
                    if (current.id != jobId) current else current.copy(
                        inProgressSource = null,
                        inProgressDestination = null,
                        inProgressBytes = 0L,
                        inProgressSourceSize = 0L
                    )
                }
            }
            throw cancel
        } catch (error: Exception) {
            MediaTransferJournal.read(applicationContext)
                ?.takeIf { it.id == jobId }
                ?.inProgressDestination
                ?.let { partial -> MediaFileTransfer.deletePartial(applicationContext, partial.toUri()) }
            MediaTransferJournal.update(applicationContext) { current ->
                if (current.id != jobId) current else current.copy(
                    copyFinished = true,
                    failure = if (current.failure == MediaTransferFailure.NOT_ENOUGH_SPACE) {
                        current.failure
                    } else {
                        MediaTransferFailure.PROVIDER
                    },
                    inProgressSource = null,
                    inProgressDestination = null,
                    inProgressBytes = 0L,
                    inProgressSourceSize = 0L
                )
            }
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: AppText.get(R.string.media_transfer_failed))))
        }
    }

    private suspend fun removePartialFromPreviousRun(job: MediaTransferJob) {
        val partial = job.inProgressDestination ?: return
        withContext(Dispatchers.IO) {
            MediaFileTransfer.deletePartial(applicationContext, partial.toUri())
        }
        update(job.id) {
            it.copy(
                inProgressSource = null,
                inProgressDestination = null,
                inProgressBytes = 0L,
                inProgressSourceSize = 0L
            )
        }
    }

    private fun MediaTransferJob.resumablePartial(): PartialDestination? {
        val source = inProgressSource ?: return null
        val destination = inProgressDestination ?: return null
        if (inProgressBytes <= 0L || source !in remainingUris) return null
        return PartialDestination(
            sourceUri = source,
            destinationUri = destination.toUri(),
            verifiedBytes = inProgressBytes,
            expectedSourceSize = inProgressSourceSize
        )
    }

    private suspend fun update(jobId: String, transform: (MediaTransferJob) -> MediaTransferJob) {
        MediaTransferJournal.update(applicationContext) { current ->
            if (current.id == jobId) transform(current) else current
        }
    }

    private suspend fun complete(jobId: String, transform: (MediaTransferJob) -> MediaTransferJob) {
        update(jobId, transform)
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
        const val KEY_CHECKPOINT_BYTES = "checkpoint_bytes"
        const val KEY_ERROR = "error"
        const val KEY_COMPLETED_FILES = "completed_files"
        const val KEY_TOTAL_FILES = "total_files"
        const val KEY_COPIED_BYTES = "copied_bytes"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_CURRENT_NAME = "current_name"

        fun progressFrom(data: Data): MediaTransferProgress? {
            val total = data.getInt(KEY_TOTAL_FILES, 0)
            if (total <= 0) return null
            return MediaTransferProgress(
                completedFiles = data.getInt(KEY_COMPLETED_FILES, 0),
                totalFiles = total,
                copiedBytes = data.getLong(KEY_COPIED_BYTES, 0L),
                totalBytes = data.getLong(KEY_TOTAL_BYTES, 0L),
                currentName = data.getString(KEY_CURRENT_NAME).orEmpty()
            )
        }
    }
}

internal fun MediaTransferProgress.toWorkData(): Data = workDataOf(
    MediaTransferWorker.KEY_COMPLETED_FILES to completedFiles,
    MediaTransferWorker.KEY_TOTAL_FILES to totalFiles,
    MediaTransferWorker.KEY_COPIED_BYTES to copiedBytes,
    MediaTransferWorker.KEY_TOTAL_BYTES to totalBytes,
    MediaTransferWorker.KEY_CURRENT_NAME to currentName
)
