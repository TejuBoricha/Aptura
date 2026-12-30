package org.aptura.player.ui.settings

import android.content.Intent
import android.widget.Toast
import org.aptura.player.core.platform.safeStartActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aptura.player.core.media.CodecSupportReport
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.DialogAlternative

enum class SettingsDialog {
    DELETE_DIAGNOSTICS,
    RESET_PLAYBACK,
    CLEAR_HISTORY,
    CLEAR_MISSING,
    REMOVE_SAF_FOLDER,
    CODEC_SUPPORT,
    NOT_INCLUDED,
    PRIVACY_POLICY,
    DIAGNOSTIC_REPORT
}

/**
 * The questions and reports Settings opens over itself. Which one is open belongs to the screen, so it is still open
 * after the phone is turned.
 */
@Composable
internal fun SettingsDialogHost(
    dialog: SettingsDialog?,
    codecReport: CodecSupportReport?,
    diagnosticMarkdown: String?,
    missingVideoCount: Int,
    folderToRemove: String?,
    onDismiss: () -> Unit,
    onDeleteDiagnosticData: () -> Unit,
    onResetPlaybackDefaults: () -> Unit,
    onClearPlaybackHistory: () -> Unit,
    onClearMissingVideos: () -> Unit,
    onRemoveSafFolder: (String) -> Unit
) {
    val context = LocalContext.current
    if (dialog == SettingsDialog.NOT_INCLUDED) NotIncludedDialog(onDismiss = onDismiss)

    if (dialog == SettingsDialog.CODEC_SUPPORT) {
        CodecSupportDialog(
            report = codecReport,
            onDismiss = onDismiss
        )
    }

    if (dialog == SettingsDialog.DIAGNOSTIC_REPORT) {
        val markdown = diagnosticMarkdown ?: ""
        @Suppress("DEPRECATION")
        val clipboard = LocalClipboardManager.current
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Description,
            title = "Diagnostic report",
            message = "Review the redacted event log before sharing. File names, video titles, and personal paths are stripped.",
            confirmLabel = "Share",
            confirmEnabled = diagnosticMarkdown != null,
            onConfirm = {
                onDismiss()
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                    putExtra(Intent.EXTRA_SUBJECT, "Aptura Redacted Diagnostic Report")
                    putExtra(Intent.EXTRA_TEXT, markdown)
                }
                context.safeStartActivity(
                    intent = shareIntent,
                    chooserTitle = "Export Diagnostic Report",
                    errorMessage = "No app available to export diagnostic report."
                )
            },
            alternative = DialogAlternative(
                label = "Copy report",
                onClick = {
                    clipboard.setText(AnnotatedString(markdown))
                    Toast.makeText(context, "Report copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            ),
            dismissLabel = "Close"
        ) {
            // As tall as the report: the dialog scrolls, so every line can be read before it is shared (BUG-09).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ApturaColors.SurfaceBase)
                    .border(1.dp, ApturaColors.BorderSubtle, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = diagnosticMarkdown?.ifBlank { "No events logged yet." } ?: "Preparing the report…",
                    style = ApturaTypography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    ),
                    color = ApturaColors.TextMediumEmphasis
                )
            }
        }
    }

    if (dialog == SettingsDialog.DELETE_DIAGNOSTICS) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.DeleteForever,
            title = "Delete diagnostic data?",
            message = "This erases the error log and crash reports Aptura keeps on this device. " +
                "Nothing was ever sent anywhere, and this can't be undone.",
            confirmLabel = "Delete",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onDeleteDiagnosticData()
                Toast.makeText(context, "Diagnostic data deleted", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.RESET_PLAYBACK) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Refresh,
            title = "Reset playback defaults?",
            message = "This restores the default speed, aspect ratio, double-tap skip, gestures, background audio, " +
                "up next countdown, audio sync and decoder strategy. It also forgets the audio and subtitle languages you chose.",
            confirmLabel = "Reset",
            onConfirm = {
                onDismiss()
                onResetPlaybackDefaults()
                Toast.makeText(context, "Playback defaults restored", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.CLEAR_HISTORY) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.History,
            title = "Clear watch history?",
            message = "This resets playback progress across all videos and empties Continue Watching. Your video files and bookmarks are not affected.",
            confirmLabel = "Clear",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onClearPlaybackHistory()
                Toast.makeText(context, "Watch history cleared", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.CLEAR_MISSING) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.DeleteOutline,
            title = "Remove missing videos?",
            message = "This removes $missingVideoCount missing video records from your library, including their saved playback progress and bookmarks. Files on disk are never deleted.",
            confirmLabel = "Remove",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onClearMissingVideos()
                Toast.makeText(context, "Missing videos removed", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.REMOVE_SAF_FOLDER && folderToRemove != null) {
        val folder = folderToRemove
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Folder,
            title = "Remove folder from library?",
            message = "Videos in '${folderDisplayName(folder)}' will be removed from your library, together with their progress, favorites and bookmarks. Adding the folder again does not bring those back. Your files will not be deleted.",
            confirmLabel = "Remove",
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onRemoveSafFolder(folder)
                Toast.makeText(context, "Folder removed from library", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.PRIVACY_POLICY) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Security,
            title = "Privacy Policy",
            message = "Aptura is an offline video player that keeps everything on your phone and collects nothing:\n\n" +
                "• No Network Permission: Aptura does not request android.permission.INTERNET and cannot open any network connection.\n\n" +
                "• 100% On-Device: Your files, playback progress, bookmarks, and settings never leave your device.\n\n" +
                "• Zero Tracking: No analytics, crash reporting, advertising SDKs, or accounts.\n\n" +
                "• Scoped Storage: Aptura sees only the videos Android lets it read and folders you add yourself.\n\n" +
                "Questions: $SUPPORT_EMAIL",
            confirmLabel = "View on GitHub",
            onConfirm = {
                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura/blob/main/docs/PRIVACY.md"))
                context.safeStartActivity(intent, errorMessage = "No web browser found to open link")
            },
            dismissLabel = "Close"
        )
    }
}

internal fun folderDisplayName(folderUri: String): String =
    android.net.Uri.decode(folderUri).substringAfterLast(':').substringAfterLast('/').ifBlank { folderUri }
