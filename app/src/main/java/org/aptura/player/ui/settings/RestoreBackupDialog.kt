package org.aptura.player.ui.settings

import androidx.compose.runtime.Composable
import org.aptura.player.core.backup.ApturaBackupCoordinator
import org.aptura.player.core.backup.InvalidBackupException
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
        title = "Restore this backup?",
        message = restoreQuestionText(videoCount, bookmarkCount, hasSettings, exportedAtMs),
        confirmLabel = "Restore",
        onConfirm = onConfirm,
        dismissLabel = "Cancel",
        onDismiss = onDismiss
    )
}

internal fun restoreQuestionText(
    videoCount: Int,
    bookmarkCount: Int,
    hasSettings: Boolean,
    exportedAtMs: Long
): String {
    val date = if (exportedAtMs > 0L) {
        " from " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(exportedAtMs))
    } else {
        ""
    }
    val settings = if (hasSettings) " and your app settings" else ""
    return "The backup$date has ${counted(videoCount, "video")} and ${counted(bookmarkCount, "bookmark")}. " +
        "It replaces the saved progress and options of those videos$settings. Other videos stay as they are."
}

internal fun restoreSummaryText(summary: ApturaBackupCoordinator.RestoreSummary): String = buildString {
    append("Restored: ${counted(summary.videosRestored, "video")}, ${counted(summary.bookmarksRestored, "bookmark")}")
    if (summary.videosWaiting > 0) {
        append(". ${counted(summary.videosWaiting, "video")} not found on this phone yet")
    }
    if (summary.bookmarksSkipped > 0) {
        append(". ${counted(summary.bookmarksSkipped, "bookmark")} could not be matched to a video")
    }
}

internal fun restoreFailureText(error: Exception): String {
    val reason = (error as? InvalidBackupException)?.message ?: "Restore failed"
    return "$reason. Nothing was changed."
}

private fun counted(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"
