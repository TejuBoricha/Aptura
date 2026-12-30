package org.aptura.player.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.library.MediaFormatters

internal const val VIDEO_ACCESS_BUTTON_TAG = "settings_video_access_button"

/** What Aptura may see on this phone, and what it keeps to show it (SCR-014). */
@Composable
internal fun LibrarySection(
    settings: ApturaSettings,
    onRescanClick: () -> Unit,
    hasVideoAccess: Boolean,
    isPartialVideoAccess: Boolean,
    onVideoAccessClick: () -> Unit,
    onSelectMoreVideosClick: () -> Unit,
    onAddFolderClick: () -> Unit,
    hiddenVideoCount: Int,
    missingVideoCount: Int,
    cacheSizeBytes: Long,
    onRemoveFolderClick: (String) -> Unit,
    onShowHiddenVideos: () -> Unit,
    onClearCacheClick: () -> Unit,
    onDialog: (SettingsDialog) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Library & storage")
        SettingsPanel {
            // Whether Aptura may list the videos on this device. It used to be answerable only in the first-run
            // dialog, so there was no way to look at it, give it later or take it back.
            ActionRow(
                icon = Icons.Default.VideoLibrary,
                title = "Video access",
                subtitle = when {
                    isPartialVideoAccess -> "Selected videos only. You can pick more or allow all videos."
                    hasVideoAccess -> "Allowed. Aptura can list the videos on this device."
                    else -> "Not allowed. Aptura only sees videos you open or add."
                },
                trailing = {
                    PillButton(
                        text = when {
                            isPartialVideoAccess -> "Select more"
                            hasVideoAccess -> "Manage"
                            else -> "Allow"
                        },
                        onClick = if (isPartialVideoAccess) onSelectMoreVideosClick else onVideoAccessClick,
                        modifier = Modifier.testTag(VIDEO_ACCESS_BUTTON_TAG)
                    )
                }
            )
            PanelDivider()
            // Custom Storage Folders (SAF - FR-LIB-005)
            ActionRow(
                icon = Icons.Default.Folder,
                title = "Extra folders",
                subtitle = "Folders and SD cards Aptura can't find on its own",
                trailing = {
                    PillButton(
                        text = "Add",
                        onClick = onAddFolderClick,
                        leading = {
                            Icon(Icons.Default.Add, contentDescription = null, tint = ApturaColors.AccentPrimary, modifier = Modifier.size(16.dp))
                        }
                    )
                }
            )
            if (settings.persistedSafFolders.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    settings.persistedSafFolders.forEach { folderUri ->
                        FolderChip(
                            name = folderDisplayName(folderUri),
                            onRemove = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onRemoveFolderClick(folderUri)
                            }
                        )
                    }
                }
            }
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Refresh,
                title = "Rescan library",
                subtitle = "Find new, renamed or moved videos",
                onClick = {
                    onRescanClick()
                    Toast.makeText(context, "Scanning library for changes…", Toast.LENGTH_SHORT).show()
                }
            )
            if (hiddenVideoCount > 0) {
                PanelDivider()
                ActionRow(
                    icon = Icons.Default.VisibilityOff,
                    title = "Hidden videos",
                    subtitle = "$hiddenVideoCount hidden from your library",
                    trailing = { PillButton("Show", onShowHiddenVideos) }
                )
            }
            if (missingVideoCount > 0) {
                PanelDivider()
                ActionRow(
                    icon = Icons.Default.DeleteOutline,
                    title = "Missing videos",
                    subtitle = "$missingVideoCount no longer found on this device",
                    trailing = { PillButton("Remove all", onClick = { onDialog(SettingsDialog.CLEAR_MISSING) }, tint = ApturaColors.StatusError) }
                )
            }
            PanelDivider()
            // Thumbnail Cache Management (FR-LIB-022)
            ActionRow(
                icon = Icons.Default.DeleteSweep,
                title = "Thumbnail cache",
                subtitle = "${MediaFormatters.formatFileSize(cacheSizeBytes)} of preview images",
                trailing = {
                    // Clearing a cache loses nothing (previews are rebuilt), so it is not painted as destructive.
                    PillButton(
                        text = "Clear",
                        onClick = onClearCacheClick
                    )
                }
            )
        }
    }
}

/** What Aptura keeps about what was watched, and a copy of it. */
@Composable
internal fun HistorySection(
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onDialog: (SettingsDialog) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("History & backup")
        SettingsPanel {
            // Watch History Management (audit DATA-09)
            ActionRow(
                icon = Icons.Default.History,
                title = "Watch history",
                subtitle = "Playback progress and Continue Watching",
                trailing = {
                    PillButton(
                        text = "Clear",
                        onClick = { onDialog(SettingsDialog.CLEAR_HISTORY) },
                        tint = ApturaColors.StatusError
                    )
                }
            )
            PanelDivider()
            // Local Backup & Restore (FEAT-05)
            ActionRow(
                icon = Icons.Default.Description,
                title = "Back up data",
                subtitle = "Save settings, progress, and bookmarks to a JSON file",
                trailing = {
                    PillButton(
                        text = "Export",
                        onClick = onExportBackup
                    )
                }
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Refresh,
                title = "Restore data",
                subtitle = "Restore saved settings, progress, and bookmarks from a file",
                trailing = {
                    PillButton(
                        text = "Restore",
                        onClick = onRestoreBackup
                    )
                }
            )
        }
    }
}

@Composable
private fun FolderChip(name: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ApturaColors.SurfaceRecessed)
            .border(1.dp, ApturaColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.FolderOpen,
            contentDescription = null,
            tint = ApturaColors.TextMediumEmphasis,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = name,
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextHighEmphasis,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Remove folder" }
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = null,
                tint = ApturaColors.StatusError,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
