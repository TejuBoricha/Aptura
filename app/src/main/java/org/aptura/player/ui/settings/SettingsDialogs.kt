package org.aptura.player.ui.settings

import android.content.Intent
import android.widget.Toast
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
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
            title = stringResource(R.string.settings_diagnostic_report),
            message = stringResource(R.string.settings_review_the_redacted_event_log_before),
            confirmLabel = stringResource(R.string.common_share),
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
                    chooserTitle = AppText.get(R.string.settings_export_diagnostic_report),
                    errorMessage = AppText.get(R.string.settings_no_app_available_to_export_diagnostic)
                )
            },
            alternative = DialogAlternative(
                label = stringResource(R.string.settings_copy_report),
                onClick = {
                    clipboard.setText(AnnotatedString(markdown))
                    Toast.makeText(context, AppText.get(R.string.settings_report_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                }
            ),
            dismissLabel = stringResource(R.string.common_close)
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
                    text = diagnosticMarkdown?.ifBlank { stringResource(R.string.settings_no_events_logged_yet) } ?: stringResource(R.string.settings_preparing_the_report),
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
            title = stringResource(R.string.settings_delete_diagnostic_data_2),
            message = stringResource(R.string.settings_this_erases_the_error_log_and),
            confirmLabel = stringResource(R.string.common_delete),
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onDeleteDiagnosticData()
                Toast.makeText(context, AppText.get(R.string.settings_diagnostic_data_deleted), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.RESET_PLAYBACK) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Refresh,
            title = stringResource(R.string.settings_reset_playback_defaults),
            message = stringResource(R.string.settings_this_restores_the_default_speed_aspect),
            confirmLabel = stringResource(R.string.common_reset),
            onConfirm = {
                onDismiss()
                onResetPlaybackDefaults()
                Toast.makeText(context, AppText.get(R.string.settings_playback_defaults_restored), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.CLEAR_HISTORY) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.History,
            title = stringResource(R.string.settings_clear_watch_history),
            message = stringResource(R.string.settings_this_resets_playback_progress_across_all),
            confirmLabel = stringResource(R.string.common_clear),
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onClearPlaybackHistory()
                Toast.makeText(context, AppText.get(R.string.settings_watch_history_cleared), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.CLEAR_MISSING) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.DeleteOutline,
            title = stringResource(R.string.settings_remove_missing_videos),
            message = pluralStringResource(R.plurals.settings_remove_missing_message, missingVideoCount, missingVideoCount),
            confirmLabel = stringResource(R.string.common_remove),
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onClearMissingVideos()
                Toast.makeText(context, AppText.get(R.string.settings_missing_videos_removed), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.REMOVE_SAF_FOLDER && folderToRemove != null) {
        val folder = folderToRemove
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Folder,
            title = stringResource(R.string.settings_remove_folder_from_library),
            message = stringResource(R.string.settings_videos_in_will_be_removed_from, folderDisplayName(folder)),
            confirmLabel = stringResource(R.string.common_remove),
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                onDismiss()
                onRemoveSafFolder(folder)
                Toast.makeText(context, AppText.get(R.string.settings_folder_removed_from_library), Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (dialog == SettingsDialog.PRIVACY_POLICY) {
        ApturaDialog(
            onDismissRequest = onDismiss,
            icon = Icons.Default.Security,
            title = stringResource(R.string.settings_privacy_policy_2),
            message = stringResource(R.string.settings_aptura_is_an_offline_video_player, SUPPORT_EMAIL),
            confirmLabel = stringResource(R.string.settings_view_on_github),
            onConfirm = {
                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/TejuBoricha/Aptura/blob/main/docs/PRIVACY.md"))
                context.safeStartActivity(intent, errorMessage = AppText.get(R.string.common_no_web_browser_found_to_open))
            },
            dismissLabel = stringResource(R.string.common_close)
        )
    }
}

internal fun folderDisplayName(folderUri: String): String =
    android.net.Uri.decode(folderUri).substringAfterLast(':').substringAfterLast('/').ifBlank { folderUri }
