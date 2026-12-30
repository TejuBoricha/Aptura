package org.aptura.player.ui.library

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.DialogAlternative

/**
 * Rename Video Dialog (FR-LIB-013).
 * Renames video files and title metadata across Scoped Storage, SAF, and Room database.
 */
@Composable
fun RenameVideoDialog(
    itemTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(itemTitle) }
    val isBlank = text.trim().isBlank()
    val hasIllegalChars = text.any { it in listOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') }
    val isValid = !isBlank && !hasIllegalChars && text.trim() != itemTitle.trim()

    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.Edit,
        title = stringResource(R.string.library_rename_video),
        message = stringResource(R.string.library_this_changes_the_file_name_on),
        confirmLabel = stringResource(R.string.common_rename),
        confirmEnabled = isValid,
        onConfirm = { if (isValid) onConfirm(text.trim()) }
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            label = { Text(stringResource(R.string.library_video_title)) },
            isError = hasIllegalChars,
            textStyle = ApturaTypography.bodyLarge,
            supportingText = if (hasIllegalChars) {
                { Text(AppText.get(R.string.library_a_name_cant_contain), color = ApturaColors.StatusError) }
            } else null,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ApturaColors.AccentPrimary,
                unfocusedBorderColor = ApturaColors.BorderSubtle,
                focusedContainerColor = ApturaColors.SurfaceElevated1,
                unfocusedContainerColor = ApturaColors.SurfaceElevated1,
                focusedTextColor = ApturaColors.TextHighEmphasis,
                unfocusedTextColor = ApturaColors.TextHighEmphasis,
                cursorColor = ApturaColors.AccentPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Native Android Platform Deletion Confirmation Dialog.
 * Transparently informs the user that the file will be physically removed from storage,
 * freeing device memory/space via Android's platform consent contract (DEC-001).
 * When the system trash exists it is the gentler, recoverable alternative and is offered alongside.
 */
@Composable
fun DeleteFromDeviceDialog(
    itemTitle: String,
    itemCount: Int = 1,
    onConfirm: () -> Unit,
    allowTrash: Boolean = false,
    onTrashClick: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val subject = if (itemCount > 1) pluralStringResource(R.plurals.common_videos, itemCount, itemCount) else stringResource(R.string.common_quoted, itemTitle)
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.DeleteOutline,
        iconTone = ApturaTone.Destructive,
        title = if (itemCount > 1) pluralStringResource(R.plurals.library_delete_videos_question, itemCount, itemCount) else stringResource(R.string.library_delete_from_device),
        message = when {
            !allowTrash -> stringResource(R.string.library_will_be_permanently_deleted_from_your, subject)
            itemCount > 1 -> pluralStringResource(R.plurals.library_trash_many, itemCount, itemCount)
            else -> stringResource(R.string.library_trash_one, subject)
        },
        // The recoverable action is the default; permanent deletion is an explicit red alternative.
        confirmLabel = if (allowTrash) stringResource(R.string.library_move_to_trash) else stringResource(R.string.library_delete_permanently),
        confirmTone = if (allowTrash) ApturaTone.Accent else ApturaTone.Destructive,
        onConfirm = if (allowTrash) onTrashClick else onConfirm,
        alternative = if (allowTrash) {
            DialogAlternative(stringResource(R.string.library_delete_permanently), onConfirm, ApturaTone.Destructive)
        } else {
            null
        }
    )
}

/**
 * Non-destructive Hide from Library Dialog.
 * Leaves the physical file intact on device storage while removing it from Aptura's index.
 */
@Composable
fun HideFromLibraryDialog(
    itemTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.VisibilityOff,
        title = stringResource(R.string.library_hide_from_library_2),
        message = stringResource(R.string.library_stays_on_your_device_but_wont, itemTitle),
        confirmLabel = stringResource(R.string.library_hide),
        onConfirm = onConfirm
    )
}

/**
 * Backward compatibility alias for existing callers.
 */
@Composable
fun RemoveFromLibraryDialog(
    itemTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    HideFromLibraryDialog(
        itemTitle = itemTitle,
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

/**
 * Removes an already-missing item from the index. Unlike Hide, this deletes the saved position and
 * bookmarks; unlike Delete, it does not touch (or fail on) a file that is no longer there.
 */
@Composable
fun RemoveMissingVideoDialog(
    itemTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.FolderOff,
        title = stringResource(R.string.library_remove_missing_video),
        message = stringResource(R.string.library_remove_from_your_library_the_file, itemTitle),
        confirmLabel = stringResource(R.string.common_remove),
        confirmTone = ApturaTone.Destructive,
        onConfirm = onConfirm
    )
}
