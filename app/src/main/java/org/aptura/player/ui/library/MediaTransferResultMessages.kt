package org.aptura.player.ui.library

import androidx.annotation.StringRes
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.core.net.toUri
import org.aptura.player.R
import org.aptura.player.core.media.MediaTransferFailure
import org.aptura.player.core.media.MediaTransferJob
import org.aptura.player.core.platform.AppText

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
 * retry, which would duplicate every file. This builder needs no composition, so the wording is unit-tested without one.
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
    if (deleted == total && notCopied == 0) {
        return TransferResultMessage(
            title = AppText.get(R.string.transfer_move_complete),
            message = sentences(
                AppText.count(R.plurals.transfer_moved_of, total, deleted, total),
                AppText.get(R.string.transfer_originals_removed)
            )
        )
    }
    return TransferResultMessage(
        title = AppText.get(if (deleted == 0) R.string.transfer_copied_originals_kept else R.string.transfer_move_partial),
        message = sentences(
            AppText.count(R.plurals.transfer_copied_of, total, copied, total),
            if (deleted > 0) AppText.count(R.plurals.transfer_originals_deleted, deleted, deleted) else null,
            if (kept > 0) {
                AppText.count(R.plurals.transfer_not_deleted, kept, kept, describeVideoUris(notDeletedUris, titlesByUri))
            } else {
                null
            },
            if (kept > 0) AppText.count(R.plurals.transfer_in_both_places, kept) else null,
            if (notCopied > 0) {
                AppText.get(R.string.transfer_not_copied, describeVideoUris(job.failedUris, titlesByUri))
            } else {
                null
            },
            if (kept > 0) AppText.get(R.string.transfer_delete_after_checking) else null
        )
    )
}

internal fun cancelledMessage(job: MediaTransferJob): TransferResultMessage {
    val copied = job.copiedUris.size
    val unfinished = copied < job.totalFiles
    return TransferResultMessage(
        title = AppText.get(R.string.transfer_cancelled),
        message = sentences(
            AppText.count(R.plurals.transfer_before_cancel, job.totalFiles, copied, job.totalFiles),
            AppText.get(if (unfinished) R.string.transfer_unfinished_removed else R.string.transfer_all_copied_before_cancel),
            AppText.get(originalsAreSafe(job)),
            if (job.fromClipboard && unfinished) AppText.get(R.string.transfer_clipboard_kept) else null
        )
    )
}

internal fun failedMessage(job: MediaTransferJob): TransferResultMessage =
    if (job.failure == MediaTransferFailure.NOT_ENOUGH_SPACE) notEnoughSpaceMessage(job) else TransferResultMessage(
        title = AppText.get(if (job.isMove) R.string.transfer_move_not_completed else R.string.transfer_copy_not_completed),
        message = sentences(
            AppText.get(R.string.transfer_could_not_complete),
            if (job.copiedUris.isEmpty()) {
                AppText.get(R.string.transfer_nothing_copied)
            } else {
                AppText.count(R.plurals.transfer_were_copied, job.totalFiles, job.copiedUris.size, job.totalFiles)
            },
            AppText.get(originalsAreSafe(job))
        )
    )

private fun notEnoughSpaceMessage(job: MediaTransferJob): TransferResultMessage {
    val required = MediaFormatters.formatFileSize(job.requiredBytes ?: 0L)
    val available = MediaFormatters.formatFileSize(job.availableBytes ?: 0L)
    val remaining = job.remainingUris.size
    val nothingCopied = job.copiedUris.isEmpty()
    val folderHas = AppText.get(R.string.transfer_folder_has, available)
    val need = if (nothingCopied) {
        sentences(folderHas, AppText.count(R.plurals.transfer_needs, job.totalFiles, required))
    } else {
        sentences(
            folderHas,
            AppText.count(R.plurals.transfer_already_copied, job.totalFiles, job.copiedUris.size, job.totalFiles),
            AppText.count(R.plurals.transfer_remaining_needs, remaining, remaining, required)
        )
    }
    val outcome = sentences(
        AppText.get(if (nothingCopied) R.string.transfer_nothing_copied else R.string.transfer_nothing_else_copied),
        if (!nothingCopied && job.isMove) AppText.get(R.string.transfer_no_originals_deleted) else null,
        AppText.get(R.string.transfer_choose_other)
    )
    return TransferResultMessage(title = AppText.get(R.string.transfer_no_space), message = "$need\n\n$outcome")
}

/** How a copy ended, or a move that copied nothing. A move that copied something goes on to its originals first. */
internal fun copiedMessage(job: MediaTransferJob, titlesByUri: Map<String, String>): TransferResultMessage {
    val notCopied = describeVideoUris(job.failedUris, titlesByUri)
    if (job.isMove) {
        return TransferResultMessage(
            title = AppText.get(R.string.transfer_move_not_completed),
            message = AppText.get(R.string.transfer_move_failed_all, notCopied)
        )
    }
    return TransferResultMessage(
        title = AppText.get(
            when {
                job.copiedUris.isEmpty() -> R.string.transfer_copy_not_completed
                job.failedUris.isEmpty() -> R.string.transfer_copy_complete
                else -> R.string.transfer_copy_partial
            }
        ),
        message = listOfNotNull(
            AppText.count(R.plurals.transfer_copied, job.copiedUris.size, job.copiedUris.size),
            if (job.failedUris.isNotEmpty()) AppText.get(R.string.transfer_not_copied, notCopied) else null
        ).joinToString("\n")
    )
}

/** The copies are made and the person chose to keep the originals. */
internal fun originalsKeptMessage(job: MediaTransferJob): TransferResultMessage {
    val copied = job.copiedUris.size
    val failed = job.failedUris.size
    return TransferResultMessage(
        title = AppText.get(R.string.transfer_originals_kept),
        message = if (failed > 0) {
            sentences(
                AppText.count(R.plurals.transfer_were_copied, job.totalFiles, copied, job.totalFiles),
                AppText.count(R.plurals.transfer_failed_to_copy, failed, failed),
                AppText.get(R.string.transfer_originals_in_place)
            )
        } else {
            AppText.count(R.plurals.transfer_kept_all, copied, copied)
        }
    )
}

/** A move within one storage volume, where no copy is made. Null when there is nothing to report. */
internal fun movedInPlaceMessage(batch: MoveBatchResult, folderLabel: String): TransferResultMessage? {
    val moved = batch.movedCount
    val total = moved + batch.failedCount
    return when {
        moved > 0 -> TransferResultMessage(
            title = AppText.get(if (batch.failedCount > 0) R.string.transfer_move_partial else R.string.transfer_move_complete),
            message = AppText.count(R.plurals.transfer_moved_to, total, moved, total, folderLabel)
        )
        batch.failedCount > 0 -> TransferResultMessage(
            title = AppText.get(R.string.transfer_move_failed),
            message = AppText.count(R.plurals.transfer_could_not_move, batch.failedCount, folderLabel)
        )
        else -> null
    }
}

@StringRes
private fun originalsAreSafe(job: MediaTransferJob): Int =
    if (job.isMove) R.string.transfer_no_originals_deleted else R.string.transfer_originals_unchanged

private fun sentences(vararg parts: String?): String = parts.filterNotNull().joinToString(" ")

/** A compact, bounded list: the dialog must not grow with a batch of hundreds of files. */
internal fun describeVideoUris(uris: List<String>, titlesByUri: Map<String, String>): String {
    val names = uris.map { uri ->
        titlesByUri[uri] ?: uri.toUri().lastPathSegment ?: AppText.get(R.string.transfer_unknown_video)
    }
    val displayed = names.take(3).joinToString()
    return if (names.size > 3) AppText.get(R.string.transfer_and_more, displayed, names.size - 3) else displayed
}
