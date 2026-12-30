package org.aptura.player.ui.library

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.core.net.toUri
import org.aptura.player.core.media.MediaTransferFailure
import org.aptura.player.core.media.MediaTransferJob

internal data class TransferResultMessage(val title: String, val message: String) {
    companion object {
        /** Keeps an unread result when Android recreates the screen. */
        val Saver: Saver<TransferResultMessage?, Any> = listSaver(
            save = { result -> result?.let { listOf(it.title, it.message) }.orEmpty() },
            restore = { saved -> saved.takeIf { it.size == 2 }?.let { TransferResultMessage(it[0], it[1]) } }
        )
    }
}

/**
 * The move outcome must account for both halves of the operation. The copy phase can succeed while Android denies
 * deletion of the originals; saying only "Move not completed" hides the copies that now exist and invites the user to
 * retry, which would duplicate every file. This builder is pure so the wording is unit-tested without a composition.
 */
internal fun moveResultMessage(
    job: MediaTransferJob,
    deletedUris: List<String>,
    notDeletedUris: List<String>,
    titlesByUri: Map<String, String>
): TransferResultMessage {
    val total = job.totalFiles
    val copied = job.copiedUris.size
    val deleted = deletedUris.size
    val kept = notDeletedUris.size
    val notCopied = job.failedUris.size
    val title = when {
        deleted == total && notCopied == 0 -> "Move complete"
        deleted == 0 -> "Copied, originals kept"
        else -> "Move partially complete"
    }
    val message = buildString {
        if (title == "Move complete") {
            append("$deleted of $total ${videoWord(total)} moved to the selected folder. ")
            append("The originals were removed from the library.")
        } else {
            append("$copied of $total ${videoWord(total)} copied to the selected folder. ")
            if (deleted > 0) {
                append("$deleted ${originalWord(deleted)} deleted. ")
            }
            if (kept > 0) {
                append("Android did not delete $kept ${originalWord(kept)}: ")
                append("${describeVideoUris(notDeletedUris, titlesByUri)}. ")
                append(
                    if (kept == 1) {
                        "That video remains in your library and now exists in both places. "
                    } else {
                        "Those videos remain in your library and now exist in both places. "
                    }
                )
            }
            if (notCopied > 0) {
                append("Not copied (originals kept): ${describeVideoUris(job.failedUris, titlesByUri)}. ")
            }
            if (kept > 0) {
                append("Delete the originals from the library after checking the copies.")
            }
        }
    }.trim()
    return TransferResultMessage(title = title, message = message)
}

internal fun cancelledMessage(job: MediaTransferJob): TransferResultMessage {
    val copied = job.copiedUris.size
    return TransferResultMessage(
        title = "Transfer cancelled",
        message = buildString {
            append("$copied of ${job.totalFiles} ${if (job.totalFiles == 1) "video was" else "videos were"} copied before cancellation. ")
            append(if (copied < job.totalFiles) "The unfinished file was removed. " else "Every video was copied before cancellation. ")
            append(if (job.isMove) "No originals were deleted." else "Your original files are unchanged.")
            if (job.fromClipboard && copied < job.totalFiles) append(" The clipboard still holds every item.")
        }
    )
}

internal fun failedMessage(job: MediaTransferJob): TransferResultMessage =
    if (job.failure == MediaTransferFailure.NOT_ENOUGH_SPACE) notEnoughSpaceMessage(job) else TransferResultMessage(
        title = if (job.isMove) "Move not completed" else "Copy not completed",
        message = buildString {
            append("The transfer could not be completed. ")
            append(if (job.copiedUris.isEmpty()) "Nothing was copied. " else "${job.copiedUris.size} of ${job.totalFiles} videos were copied. ")
            append(if (job.isMove) "No originals were deleted." else "Your original files are unchanged.")
        }
    )

private fun notEnoughSpaceMessage(job: MediaTransferJob): TransferResultMessage {
    val required = MediaFormatters.formatFileSize(job.requiredBytes ?: 0L)
    val available = MediaFormatters.formatFileSize(job.availableBytes ?: 0L)
    val remaining = job.remainingUris.size
    return TransferResultMessage(
        title = "Not enough space",
        message = buildString {
            append("The selected folder has $available available. ")
            if (job.copiedUris.isEmpty()) {
                append(if (job.totalFiles == 1) "This video needs " else "These videos need ")
                append("$required in total.\n\nNothing was copied.")
            } else {
                append("${job.copiedUris.size} of ${job.totalFiles} videos were already copied. ")
                append("The remaining $remaining ${if (remaining == 1) "video needs" else "videos need"} $required in total.")
                append("\n\nNothing else was copied.")
                if (job.isMove) append(" No originals were deleted.")
            }
            append(" Choose a different folder, or free up space and try again.")
        }
    )
}

/** How a copy ended, or a move that copied nothing. A move that copied something goes on to its originals first. */
internal fun copiedMessage(job: MediaTransferJob, titlesByUri: Map<String, String>): TransferResultMessage {
    val notCopied = describeVideoUris(job.failedUris, titlesByUri)
    if (job.isMove) {
        return TransferResultMessage(
            title = "Move not completed",
            message = "No originals were deleted. These videos could not be copied and remain in the library: $notCopied."
        )
    }
    return TransferResultMessage(
        title = when {
            job.copiedUris.isEmpty() -> "Copy not completed"
            job.failedUris.isEmpty() -> "Copy complete"
            else -> "Copy partially complete"
        },
        message = buildString {
            append("${job.copiedUris.size} ${videoWord(job.copiedUris.size)} copied to the selected folder.")
            if (job.failedUris.isNotEmpty()) append("\nNot copied (originals kept): $notCopied.")
        }
    )
}

/** The copies are made and the person chose to keep the originals. */
internal fun originalsKeptMessage(job: MediaTransferJob): TransferResultMessage {
    val copied = job.copiedUris.size
    val failed = job.failedUris.size
    return TransferResultMessage(
        title = "Originals kept",
        message = when {
            failed > 0 -> "$copied of ${job.totalFiles} videos were copied. $failed failed to copy. The originals were kept in place."
            copied == 1 -> "The video was copied to the destination folder. The original was kept in place."
            else -> "All $copied videos were copied to the destination folder. The originals were kept in place."
        }
    )
}

/** A move within one storage volume, where no copy is made. Null when there is nothing to report. */
internal fun movedInPlaceMessage(batch: MoveBatchResult, folderLabel: String): TransferResultMessage? {
    val moved = batch.movedCount
    val total = moved + batch.failedCount
    return when {
        moved > 0 -> TransferResultMessage(
            title = if (batch.failedCount > 0) "Move partially complete" else "Move complete",
            message = if (total == 1) "Moved 1 video to $folderLabel." else "$moved of $total ${videoWord(total)} moved to $folderLabel."
        )
        batch.failedCount > 0 -> TransferResultMessage(
            title = "Move failed",
            message = "Could not move the selected ${videoWord(batch.failedCount)} to $folderLabel."
        )
        else -> null
    }
}

/** A compact, bounded list: the dialog must not grow with a batch of hundreds of files. */
internal fun describeVideoUris(uris: List<String>, titlesByUri: Map<String, String>): String {
    val names = uris.map { uri ->
        titlesByUri[uri] ?: uri.toUri().lastPathSegment ?: "Unknown video"
    }
    val displayed = names.take(3).joinToString()
    return if (names.size > 3) "$displayed, and ${names.size - 3} more" else displayed
}

private fun videoWord(count: Int) = if (count == 1) "video" else "videos"

private fun originalWord(count: Int) = if (count == 1) "original" else "originals"
