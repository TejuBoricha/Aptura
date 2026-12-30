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
import androidx.compose.ui.unit.dp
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
        title = "Rename video",
        message = "This changes the file name on your device. The extension is kept.",
        confirmLabel = "Rename",
        confirmEnabled = isValid,
        onConfirm = { if (isValid) onConfirm(text.trim()) }
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            label = { Text("Video title") },
            isError = hasIllegalChars,
            textStyle = ApturaTypography.bodyLarge,
            supportingText = if (hasIllegalChars) {
                { Text("A name can't contain / \\ : * ? \" < > |", color = ApturaColors.StatusError) }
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
    val subject = if (itemCount > 1) "$itemCount videos" else "“$itemTitle”"
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.DeleteOutline,
        iconTone = ApturaTone.Destructive,
        title = if (itemCount > 1) "Delete $itemCount videos from device?" else "Delete from device?",
        message = if (allowTrash) {
            "$subject can go to Android's trash, where you can restore ${if (itemCount > 1) "them" else "it"} " +
                "later. Deleting permanently cannot be undone. " +
                "Android may ask you to confirm either action."
        } else {
            "$subject will be permanently deleted from your device's storage. This frees up space and can't be " +
                "undone. Android may ask you to confirm."
        },
        // The recoverable action is the default; permanent deletion is an explicit red alternative.
        confirmLabel = if (allowTrash) "Move to trash" else "Delete permanently",
        confirmTone = if (allowTrash) ApturaTone.Accent else ApturaTone.Destructive,
        onConfirm = if (allowTrash) onTrashClick else onConfirm,
        alternative = if (allowTrash) {
            DialogAlternative("Delete permanently", onConfirm, ApturaTone.Destructive)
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
        title = "Hide from library?",
        message = "“$itemTitle” stays on your device but won't appear in Aptura, even after a rescan. " +
            "You can restore hidden videos in Settings.",
        confirmLabel = "Hide",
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
        title = "Remove missing video?",
        message = "Remove “$itemTitle” from your library? The file is already unavailable, so nothing on disk " +
            "will be deleted. Its saved playback position and bookmarks will be removed. If the file comes back " +
            "later, it will be added as a new video.",
        confirmLabel = "Remove",
        confirmTone = ApturaTone.Destructive,
        onConfirm = onConfirm
    )
}
