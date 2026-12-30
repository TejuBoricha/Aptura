package org.aptura.player.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.core.backup.ApturaBackupCoordinator
import org.aptura.player.core.backup.InvalidBackupException
import org.aptura.player.core.platform.AppText
import org.aptura.player.ui.components.ApturaDialog
import java.text.DateFormat
import java.util.Date

/** Asks before a restore replaces anything, and says what is in the chosen file. */
@Composable
fun RestoreBackupDialog(
    videoCount: Int,
    bookmarkCount: Int,
    hasSettings: Boolean,
    exportedAtMs: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    ApturaDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_restore_this_backup),
        message = restoreQuestionText(videoCount, bookmarkCount, hasSettings, exportedAtMs),
        confirmLabel = stringResource(R.string.settings_restore),
        onConfirm = onConfirm,
        dismissLabel = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    )
}

internal fun restoreQuestionText(
    videoCount: Int,
    bookmarkCount: Int,
    hasSettings: Boolean,
    exportedAtMs: Long
): String {
    val videos = videosCounted(videoCount)
    val bookmarks = bookmarksCounted(bookmarkCount)
    val contains = if (exportedAtMs > 0L) {
        val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(exportedAtMs))
        AppText.get(R.string.settings_restore_contains_dated, videos, bookmarks, date)
    } else {
        AppText.get(R.string.settings_restore_contains, videos, bookmarks)
    }
    val replaces = AppText.get(
        if (hasSettings) R.string.settings_restore_replaces_settings else R.string.settings_restore_replaces
    )
    return "$contains $replaces"
}

internal fun restoreSummaryText(summary: ApturaBackupCoordinator.RestoreSummary): String = listOfNotNull(
    AppText.get(
        R.string.settings_restored_summary,
        videosCounted(summary.videosRestored),
        bookmarksCounted(summary.bookmarksRestored)
    ),
    summary.videosWaiting.takeIf { it > 0 }?.let { AppText.count(R.plurals.settings_restored_waiting, it, it) },
    summary.bookmarksSkipped.takeIf { it > 0 }?.let { AppText.count(R.plurals.settings_restored_skipped, it, it) }
).joinToString(". ")

internal fun restoreFailureText(error: Exception): String {
    val reason = (error as? InvalidBackupException)?.message ?: AppText.get(R.string.settings_restore_failed)
    return AppText.get(R.string.settings_nothing_was_changed, reason)
}

private fun videosCounted(count: Int) = AppText.count(R.plurals.common_videos, count, count)

private fun bookmarksCounted(count: Int) = AppText.count(R.plurals.settings_bookmarks_count, count, count)
