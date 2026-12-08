package org.aptura.player.ui.library

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.aptura.player.core.media.MediaTransferProgress
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaButton
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.ApturaOutlinedButton
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.SHORT_WINDOW_HEIGHT
import org.aptura.player.ui.components.SkeletonBlock

/**
 * A transfer is a job, not a spinner: it names the file being written, shows real byte progress and can be
 * stopped without deleting the originals. The dialog cannot be dismissed by tapping outside; Cancel is the
 * deliberate way out.
 */
@Composable
internal fun TransferProgressDialog(
    progress: MediaTransferProgress,
    isMove: Boolean,
    isCancelling: Boolean,
    onCancel: () -> Unit
) {
    val verb = if (isMove) "Moving" else "Copying"
    val noun = if (progress.totalFiles == 1) "video" else "videos"
    val percent = (progress.fraction * 100f).roundToInt()
    ApturaDialog(
        onDismissRequest = { if (!isCancelling) onCancel() },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = "$verb ${progress.totalFiles} $noun",
        confirmLabel = null,
        onConfirm = {},
        dismissLabel = if (isCancelling) "Cancelling…" else "Cancel",
        onDismiss = { if (!isCancelling) onCancel() }
    ) {
        Text(
            text = progress.currentName.ifBlank { "Preparing…" },
            style = ApturaTypography.bodyLarge,
            color = ApturaColors.TextHighEmphasis,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(14.dp))
        LinearProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = ApturaColors.AccentPrimary,
            trackColor = ApturaColors.ControlTrack,
            gapSize = 0.dp,
            drawStopIndicator = {}
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = buildString {
                    append("${progress.completedFiles} of ${progress.totalFiles} files")
                    if (progress.totalBytes > 0L) {
                        append("  ·  ${MediaFormatters.formatFileSize(progress.copiedBytes)} of ")
                        append(MediaFormatters.formatFileSize(progress.totalBytes))
                    }
                },
                style = ApturaTypography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = ApturaColors.TextMediumEmphasis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "$percent%",
                style = ApturaTypography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = ApturaColors.TextHighEmphasis
            )
        }
    }
}

@Composable
internal fun MenuDivider() {
    HorizontalDivider(color = ApturaColors.BorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
}

/**
 * Floating snackbar pill for reversible library actions (hide from library, reset progress — audit UX-03).
 */
@Composable
internal fun LibraryUndoSnackbar(
    prompt: LibraryUndoPrompt?,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (prompt == null) return
    val haptic = LocalHapticFeedback.current
    Surface(
        color = ApturaColors.SurfaceElevated2,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
        shadowElevation = 6.dp,
        modifier = modifier
            .widthIn(max = 460.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Row(
            modifier = Modifier
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = prompt.message,
                style = ApturaTypography.bodyMedium,
                color = ApturaColors.TextHighEmphasis,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            TextButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onUndo()
                }
            ) {
                Text(
                    text = "Undo",
                    style = ApturaTypography.labelLarge,
                    color = ApturaColors.AccentPrimary
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss undo notice",
                    tint = ApturaColors.TextLowEmphasis,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private val ThumbnailPillShape = RoundedCornerShape(6.dp)

/** A small dark pill over a thumbnail (duration, "Watched"). Fixed light text: it always sits on a scrim. */
@Composable
internal fun ThumbnailPill(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(
        modifier = modifier
            .background(ApturaColors.SurfaceScrim, ThumbnailPillShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ApturaColors.TextOnScrim, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text(text = text, style = ApturaTypography.labelSmall, color = ApturaColors.TextOnScrim)
    }
}

/** The flush watch-progress line used on every thumbnail, so the library and Continue watching read the same. */
@Composable
internal fun WatchProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(ApturaColors.TextOnScrim.copy(alpha = 0.28f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(ApturaColors.AccentPrimary)
        )
    }
}

/** The library's bar when there is no grid yet (loading or empty): the mark, the name, and a way to Settings. */
@Composable
internal fun LibraryAppBar(onSettingsClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ApturaMark(size = 32.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = "Aptura",
            style = ApturaTypography.titleLarge,
            color = ApturaColors.TextHighEmphasis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onSettingsClick, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = "Settings",
                tint = ApturaColors.TextMediumEmphasis
            )
        }
    }
}

@Composable
internal fun MediaLibraryEmptyView(
    isFiltered: Boolean,
    query: String,
    isPermissionDenied: Boolean = false,
    isPartialMediaAccess: Boolean = false,
    onClearSearch: () -> Unit,
    onShowAllVideos: () -> Unit = onClearSearch,
    onRefresh: () -> Unit,
    onOpenFilePicker: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onAddFolderClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Measured outside the scrolling box, which is given unlimited height and would never read as short.
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // A phone held sideways has about 360 dp of height: the same spacing would push the main button to the edge of
        // the screen, so everything is tighter there and the button is in view without scrolling.
        val short = maxHeight < SHORT_WINDOW_HEIGHT
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .padding(horizontal = 32.dp, vertical = if (short) 12.dp else 48.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (short) 56.dp else 88.dp)
                        .background(ApturaColors.AccentSubtle, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when {
                            isPermissionDenied || isPartialMediaAccess -> Icons.Outlined.Lock
                            isFiltered -> Icons.Outlined.SearchOff
                            else -> Icons.Outlined.VideoLibrary
                        },
                        contentDescription = null,
                        modifier = Modifier.size(if (short) 28.dp else 40.dp),
                        tint = ApturaColors.AccentPrimary
                    )
                }

                Spacer(modifier = Modifier.height(if (short) 10.dp else 24.dp))

                Text(
                    text = when {
                        isPermissionDenied -> "Allow access to your videos"
                        isPartialMediaAccess -> "No videos selected"
                        isFiltered && query.isNotBlank() -> "No results for “$query”"
                        isFiltered -> "No videos in this folder"
                        else -> "No videos yet"
                    },
                    style = ApturaTypography.headlineMedium,
                    color = ApturaColors.TextHighEmphasis,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(if (short) 4.dp else 8.dp))

                Text(
                    text = when {
                        isPermissionDenied -> "Aptura needs permission to list the videos on this device. You can also add only the folders you choose."
                        isPartialMediaAccess -> "Aptura can only see the videos you select. Pick videos to show, or allow all videos in settings."
                        isFiltered && query.isNotBlank() -> "Check the spelling, or try a shorter part of the title."
                        isFiltered -> "Videos in this folder will appear here once added or moved."
                        else -> "Aptura lists the videos on this device and its SD card. Scan again after adding files, or add a folder it can't see yet."
                    },
                    style = ApturaTypography.bodyLarge,
                    color = ApturaColors.TextMediumEmphasis,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(if (short) 12.dp else 28.dp))

                when {
                    isPermissionDenied -> {
                        ApturaButton(
                            text = "Allow access",
                            onClick = onRequestPermission,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        ApturaOutlinedButton(
                            text = "Add a folder",
                            icon = Icons.Outlined.CreateNewFolder,
                            onClick = onAddFolderClick,
                            modifier = Modifier.fillMaxWidth()
                        )
                        ApturaTextButton(text = "Open a single file", onClick = onOpenFilePicker)
                    }

                    isPartialMediaAccess -> {
                        ApturaButton(
                            text = "Select more videos",
                            onClick = onRequestPermission,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        ApturaOutlinedButton(
                            text = "Allow all in settings",
                            onClick = onOpenAppSettings,
                            modifier = Modifier.fillMaxWidth()
                        )
                        ApturaTextButton(text = "Add a folder", onClick = onAddFolderClick)
                    }

                    isFiltered -> {
                        if (query.isNotBlank()) {
                            ApturaButton(text = "Clear search", onClick = onClearSearch)
                        } else {
                            ApturaButton(text = "Show all videos", onClick = onShowAllVideos)
                        }
                    }

                    else -> {
                        ApturaButton(
                            text = "Rescan library",
                            icon = Icons.Default.Refresh,
                            onClick = onRefresh,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        ApturaOutlinedButton(
                            text = "Add a folder",
                            icon = Icons.Outlined.CreateNewFolder,
                            onClick = onAddFolderClick,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

/** How long loading has to last before the skeleton is worth showing. */
internal const val SKELETON_DELAY_MS = 300L

/**
 * Shows [content] only if it is still wanted after [delayMs], fading in. Anything that loads faster never flashes a
 * placeholder for a few milliseconds, which reads as a flicker rather than as progress.
 */
@Composable
internal fun AfterDelay(delayMs: Long = SKELETON_DELAY_MS, content: @Composable () -> Unit) {
    var due by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(delayMs)
        due = true
    }
    AnimatedVisibility(visible = due, enter = fadeIn(tween(220)), exit = ExitTransition.None) { content() }
}

/**
 * The first scan: the shape of the library, breathing, instead of a lone spinner. It tells the viewer what is about
 * to appear and where, so the grid does not "pop" into an empty screen.
 */
@Composable
internal fun MediaLibraryLoadingView(modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 600.dp) 3 else 2
        val pagePadding = if (maxWidth >= 600.dp) 24.dp else 16.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = pagePadding)
                .semantics(mergeDescendants = true) { contentDescription = "Looking for videos. The first scan can take a little while." }
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp)
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Looking for videos…",
                style = ApturaTypography.bodyMedium,
                color = ApturaColors.TextMediumEmphasis
            )
            Text(
                text = "The first scan can take a little while.",
                style = ApturaTypography.bodySmall,
                color = ApturaColors.TextLowEmphasis
            )
            Spacer(Modifier.height(14.dp))
            repeat(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(columns) {
                        Column(modifier = Modifier.weight(1f)) {
                            SkeletonBlock(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            Spacer(Modifier.height(10.dp))
                            SkeletonBlock(modifier = Modifier.fillMaxWidth(0.8f).height(14.dp))
                            Spacer(Modifier.height(6.dp))
                            SkeletonBlock(modifier = Modifier.fillMaxWidth(0.5f).height(12.dp))
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}

/**
 * Releases a temporary persistable SAF READ|WRITE grant acquired for a one-off copy/move destination once the
 * transfer finishes, unless that tree URI is one of the user's persisted library folders (audit DAT-10).
 */
internal fun releaseTemporaryTransferGrant(
    context: Context,
    destinationUri: String,
    persistedSafFolders: Set<String>
) {
    if (!destinationUri.startsWith("content://")) return
    if (destinationUri in persistedSafFolders) return
    try {
        context.contentResolver.releasePersistableUriPermission(
            destinationUri.toUri(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    } catch (_: SecurityException) {
    } catch (_: IllegalArgumentException) {
    }
}
