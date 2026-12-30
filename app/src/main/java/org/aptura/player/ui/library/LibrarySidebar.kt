package org.aptura.player.ui.library

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aptura.player.domain.model.UNPLACED_FOLDER
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

private val ExpandedSidebarWidth = 248.dp
private val CompactSidebarWidth = 88.dp

/**
 * The wide-screen library navigation. It is deliberately more than a row of icons: it carries the collection's
 * runtime and footprint, the folder index, the two maintenance actions, and the privacy promise. It collapses to
 * [LibraryCompactRail] so a viewer can hand the width back to the grid, and remembers that choice for the session.
 */
@Composable
internal fun LibrarySidebar(
    state: MediaLibraryUiState.Success,
    topPadding: Dp,
    bottomPadding: Dp,
    onFolderSelected: (String?) -> Unit,
    onAddFolderClick: () -> Unit,
    onOpenFilePicker: () -> Unit,
    onRefresh: () -> Unit,
    onSettingsClick: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenPlaylists: (() -> Unit)? = null
) {
    val total = state.libraryVideoCount.takeIf { it > 0 } ?: state.folderCounts.values.sum().takeIf { it > 0 } ?: state.totalCount
    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(ExpandedSidebarWidth)
            .background(ApturaColors.SurfaceElevated1)
            .padding(top = topPadding, bottom = bottomPadding)
    ) {
        SidebarBrand(onCollapse = onCollapse)

        LibraryPulse(
            total = total,
            durationMs = state.libraryDurationMs,
            sizeBytes = state.librarySizeBytes
        )

        val listState = rememberLazyListState()
        val labels = remember(state.folders) { folderLabels(state.folders) }
        val showFavorites = state.favoriteCount > 0 || state.selectedFolder == FAVORITES_COLLECTION_KEY
        val folderRowOffset = 2 + (if (showFavorites) 1 else 0) + (if (onOpenPlaylists != null) 1 else 0)
        // Items: 0 is the "Collections" header, 1 is "All videos", then "Favorites" and "Playlists" where they are
        // shown; the folders follow.
        val selectedRow = when (state.selectedFolder) {
            null -> 1
            FAVORITES_COLLECTION_KEY -> if (showFavorites) 2 else null
            else -> state.folders.indexOf(state.selectedFolder).takeIf { it >= 0 }?.plus(folderRowOffset)
        }
        LaunchedEffect(selectedRow) {
            if (selectedRow != null) listState.scrollIntoView(selectedRow)
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 22.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item(key = "collections_label", contentType = "header") {
                    CollectionsHeader(onAddFolderClick = onAddFolderClick)
                }
                item(key = "all_videos", contentType = "collection") {
                    SidebarCollectionRow(
                        icon = Icons.Default.VideoLibrary,
                        label = stringResource(R.string.library_all_videos),
                        count = total,
                        selected = state.selectedFolder == null,
                        onClick = { onFolderSelected(null) }
                    )
                }
                if (showFavorites) {
                    item(key = "favorites", contentType = "collection") {
                        val favoritesSelected = state.selectedFolder == FAVORITES_COLLECTION_KEY
                        SidebarCollectionRow(
                            icon = if (favoritesSelected) Icons.Default.Star else Icons.Outlined.StarOutline,
                            label = stringResource(R.string.library_favorites),
                            count = state.favoriteCount,
                            selected = favoritesSelected,
                            onClick = { onFolderSelected(FAVORITES_COLLECTION_KEY) }
                        )
                    }
                }
                if (onOpenPlaylists != null) {
                    // It opens a page instead of filtering the grid, so it is a button and never the selected row.
                    item(key = "playlists", contentType = "action") {
                        SidebarActionRow(Icons.AutoMirrored.Filled.PlaylistPlay, stringResource(R.string.common_playlists), onOpenPlaylists)
                    }
                }
                items(
                    items = state.folders,
                    key = { "folder:$it" },
                    contentType = { "collection" }
                ) { folder ->
                    val selected = state.selectedFolder == folder
                    SidebarCollectionRow(
                        icon = if (selected) Icons.Default.FolderOpen else Icons.Default.Folder,
                        label = labels[folder] ?: friendlyFolderName(folder),
                        count = state.folderCounts[folder],
                        selected = selected,
                        onClick = { onFolderSelected(folder) }
                    )
                }
                if (state.folders.isEmpty()) {
                    item(key = "folders_hint", contentType = "hint") {
                        Text(
                            text = stringResource(R.string.library_folders_appear_here_after_a_scan),
                            style = ApturaTypography.bodySmall,
                            color = ApturaColors.TextLowEmphasis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }
            }
            // On an 800 dp-tall tablet the list genuinely scrolls. The edges say so without a scrollbar, and keep a row
            // that has slid under the panel above (or the tools below) from being sliced through its text.
            if (listState.canScrollBackward) {
                ListEdgeFade(top = true, modifier = Modifier.align(Alignment.TopCenter).testTag(SIDEBAR_TOP_EDGE_TAG))
            }
            if (listState.canScrollForward) {
                ListEdgeFade(top = false, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }

        SidebarTools(
            isRefreshing = state.isRefreshing,
            onOpenFilePicker = onOpenFilePicker,
            onRefresh = onRefresh,
            onSettingsClick = onSettingsClick
        )
    }
}

internal const val SIDEBAR_TOP_EDGE_TAG = "sidebar_top_edge"

/** How far a scrolling list's edge reaches into the list. */
private val ListEdgeFadeHeight = 40.dp

/**
 * The edge of a list that continues beyond the panel it sits against. The first stretch is the panel's own colour, so a
 * row that has scrolled under the edge is hidden rather than sliced through its text; the rest fades into the list so
 * the edge reads as "more this way", not as a wall.
 */
@Composable
private fun ListEdgeFade(top: Boolean, modifier: Modifier = Modifier) {
    val panel = ApturaColors.SurfaceElevated1
    val stops = if (top) {
        arrayOf(0f to panel, 0.3f to panel, 1f to Color.Transparent)
    } else {
        arrayOf(0f to Color.Transparent, 0.7f to panel, 1f to panel)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ListEdgeFadeHeight)
            .background(Brush.verticalGradient(colorStops = stops))
    )
}

/** Collapsed fallback: the same information architecture, compressed to an icon rail. */
@Composable
internal fun LibraryCompactRail(
    state: MediaLibraryUiState.Success,
    topPadding: Dp,
    bottomPadding: Dp,
    canExpand: Boolean,
    onExpand: () -> Unit,
    onOpenFilePicker: () -> Unit,
    onRefresh: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    shortWindow: Boolean = false,
    onFolderSelected: ((String?) -> Unit)? = null
) {
    val total = state.libraryVideoCount.takeIf { it > 0 } ?: state.totalCount
    // 88 dp cannot hold a wordmark or navigational labels at 200% type: "APTURA" wraps to two lines and
    // "Refresh" touches both edges. Below 150% the labels are the friendlier affordance; above it the rail
    // becomes icon-only and the icons' content descriptions carry the names for TalkBack. The same on a short
    // window (a phone held sideways), where four labelled items and the header are taller than the screen.
    val showLabels = LocalDensity.current.fontScale < 1.5f && !shortWindow
    NavigationRail(
        modifier = modifier.fillMaxHeight(),
        containerColor = ApturaColors.SurfaceElevated1,
        contentColor = ApturaColors.TextHighEmphasis,
        header = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(top = topPadding + if (canExpand) 0.dp else 14.dp, bottom = 10.dp)
                    .width(CompactSidebarWidth)
            ) {
                if (canExpand) {
                    CompactExpandButton(onClick = onExpand)
                    Spacer(Modifier.size(10.dp))
                } else if (!shortWindow) {
                    ApturaMark(size = 34.dp)
                }
                if (showLabels) {
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "APTURA",
                        style = ApturaTypography.labelSmall.copy(letterSpacing = 1.4.sp),
                        color = ApturaColors.TextHighEmphasis,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (!shortWindow) Spacer(Modifier.size(if (showLabels) 10.dp else 16.dp))
                Text(
                    text = total.toString(),
                    style = ApturaTypography.headlineSmall,
                    color = ApturaColors.TextHighEmphasis
                )
                Text(
                    text = pluralStringResource(R.plurals.library_videos_unit_caps, total),
                    style = ApturaTypography.labelSmall,
                    color = ApturaColors.TextLowEmphasis
                )
            }
        }
    ) {
        // A phone held sideways has no room for everything once the playing or copying bar is there as well. These scroll,
        // so that Settings, which has no other button in this layout, is always in view.
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            NavigationRailItem(
                selected = state.selectedFolder == null,
                onClick = { onFolderSelected?.invoke(null) },
                icon = { Icon(Icons.Default.VideoLibrary, contentDescription = stringResource(R.string.common_videos)) },
                label = if (showLabels) {
                    { Text(AppText.get(R.string.common_videos), style = ApturaTypography.labelSmall) }
                } else {
                    null
                },
                colors = railItemColors(selected = state.selectedFolder == null)
            )
            NavigationRailItem(
                selected = false,
                onClick = onOpenFilePicker,
                icon = { Icon(Icons.Filled.FolderOpen, contentDescription = stringResource(R.string.library_open_file)) },
                label = if (showLabels) {
                    { Text(AppText.get(R.string.library_open), style = ApturaTypography.labelSmall) }
                } else {
                    null
                },
                colors = railItemColors(selected = false)
            )
            NavigationRailItem(
                selected = false,
                enabled = !state.isRefreshing,
                onClick = onRefresh,
                icon = {
                    if (state.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(18.dp)
                                .semantics { contentDescription = AppText.get(R.string.library_rescanning_library) },
                            strokeWidth = 2.dp,
                            color = ApturaColors.AccentPrimary
                        )
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.common_rescan_library))
                    }
                },
                label = if (showLabels) {
                    { Text(AppText.get(R.string.library_rescan), style = ApturaTypography.labelSmall) }
                } else {
                    null
                },
                colors = railItemColors(selected = false)
            )
        }
        NavigationRailItem(
            selected = false,
            onClick = onSettingsClick,
            icon = { Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.common_settings)) },
            label = if (showLabels) {
                { Text(AppText.get(R.string.common_settings), style = ApturaTypography.labelSmall) }
            } else {
                null
            },
            colors = railItemColors(selected = false)
        )
        Spacer(Modifier.size(bottomPadding))
    }
}

@Composable
private fun SidebarBrand(onCollapse: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ApturaMark(size = 40.dp)
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "APTURA",
                    style = ApturaTypography.titleMedium.copy(letterSpacing = 2.4.sp),
                    color = ApturaColors.TextHighEmphasis,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.size(2.dp))
                Text(
                    text = stringResource(R.string.library_offline_cinema),
                    style = ApturaTypography.labelSmall.copy(letterSpacing = 1.2.sp),
                    color = ApturaColors.TextLowEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            SidebarControlButton(
                onClick = onCollapse,
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.library_collapse_sidebar)
            )
        }
        HorizontalDivider(color = ApturaColors.BorderSubtle)
    }
}

/**
 * One control instead of a floating chevron above a separate mark: the rail's brand and its expand action read as
 * a single object, so the top of the collapsed sidebar does not look like two unrelated leftovers.
 */
@Composable
private fun CompactExpandButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .width(68.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ApturaColors.SurfaceElevated2)
            .semantics { contentDescription = AppText.get(R.string.library_expand_sidebar) }
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ApturaMark(size = 26.dp)
            Spacer(Modifier.size(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = ApturaColors.AccentPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SidebarControlButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    iconSize: Dp = 24.dp,
    backgroundColor: Color = ApturaColors.SurfaceElevated2,
    iconTint: Color = ApturaColors.AccentPrimary,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(backgroundColor)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
internal fun ApturaMark(size: Dp) {
    // The Fold brand mark stays on its dark tile in both app themes.
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(Color(0xFF0D0E11)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .scale(1.28f)
        )
    }
}

@Composable
private fun LibraryPulse(total: Int, durationMs: Long, sizeBytes: Long) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(ApturaColors.SurfaceRecessed)
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = total.toString(),
                style = ApturaTypography.displayMedium,
                color = ApturaColors.TextHighEmphasis
            )
            Spacer(Modifier.size(7.dp))
            Text(
                text = pluralStringResource(R.plurals.common_videos_unit, total),
                style = ApturaTypography.bodyMedium,
                color = ApturaColors.TextMediumEmphasis,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = stringResource(R.string.library_runtime_total, MediaFormatters.formatRuntime(durationMs), MediaFormatters.formatFileSize(sizeBytes)),
            style = ApturaTypography.bodySmall,
            color = ApturaColors.TextMediumEmphasis
        )
    }
}

@Composable
private fun CollectionsHeader(onAddFolderClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 2.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.library_collections),
            style = ApturaTypography.labelSmall.copy(letterSpacing = 1.4.sp),
            color = ApturaColors.TextLowEmphasis
        )
        Spacer(modifier = Modifier.weight(1f))
        // Pinned to the section heading: on a short landscape window the list scrolls, so a trailing
        // "Add a folder" row would be the first thing to disappear.
        SidebarControlButton(
            onClick = onAddFolderClick,
            icon = Icons.Default.Add,
            contentDescription = stringResource(R.string.library_add_a_folder),
            iconSize = 18.dp,
            backgroundColor = ApturaColors.SurfaceElevated2,
            iconTint = ApturaColors.TextMediumEmphasis
        )
    }
}

@Composable
private fun SidebarSectionLabel(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 6.dp)
    ) {
        Text(
            text = text,
            style = ApturaTypography.labelSmall.copy(letterSpacing = 1.4.sp),
            color = ApturaColors.TextLowEmphasis
        )
    }
}

@Composable
private fun SidebarCollectionRow(
    icon: ImageVector,
    label: String,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val contentColor = if (selected) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) ApturaColors.AccentSubtle else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.size(10.dp))
        Text(
            text = label,
            style = ApturaTypography.bodyMedium,
            color = if (selected) ApturaColors.AccentPrimary else ApturaColors.TextHighEmphasis,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = ApturaTypography.labelSmall,
                color = if (selected) ApturaColors.AccentPrimary else ApturaColors.TextLowEmphasis
            )
        }
    }
}

@Composable
private fun SidebarTools(
    isRefreshing: Boolean,
    onOpenFilePicker: () -> Unit,
    onRefresh: () -> Unit,
    onSettingsClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        HorizontalDivider(color = ApturaColors.BorderSubtle)
        Spacer(Modifier.size(8.dp))
        SidebarSectionLabel(stringResource(R.string.library_tools))
        SidebarActionRow(
            icon = Icons.Filled.FolderOpen,
            label = stringResource(R.string.library_open_a_file),
            onClick = onOpenFilePicker
        )
        SidebarActionRow(
            icon = Icons.Default.Refresh,
            label = if (isRefreshing) stringResource(R.string.library_rescanning) else stringResource(R.string.common_rescan_library),
            onClick = onRefresh,
            showProgress = isRefreshing
        )
        SidebarActionRow(
            icon = Icons.Default.Settings,
            label = stringResource(R.string.common_settings),
            onClick = onSettingsClick
        )
        Spacer(Modifier.size(10.dp))
        PrivacyLockup()
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun SidebarActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    showProgress: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showProgress) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = ApturaColors.AccentPrimary
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ApturaColors.TextMediumEmphasis,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.size(10.dp))
        Text(
            text = label,
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextMediumEmphasis,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PrivacyLockup() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ApturaColors.AccentPrimary.copy(alpha = 0.07f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = null,
            tint = ApturaColors.AccentPrimary,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.size(8.dp))
        Column {
            Text(
                text = stringResource(R.string.library_100_offline),
                style = ApturaTypography.labelSmall,
                color = ApturaColors.TextMediumEmphasis
            )
            Text(
                text = stringResource(R.string.library_no_account_no_telemetry),
                style = ApturaTypography.bodySmall,
                color = ApturaColors.TextLowEmphasis
            )
        }
    }
}

@Composable
private fun railItemColors(selected: Boolean) = NavigationRailItemDefaults.colors(
    selectedIconColor = ApturaColors.AccentPrimary,
    selectedTextColor = ApturaColors.AccentPrimary,
    indicatorColor = ApturaColors.AccentSubtle,
    unselectedIconColor = ApturaColors.TextMediumEmphasis,
    unselectedTextColor = ApturaColors.TextMediumEmphasis
)

/** A folder's own name: the last segment of its key, or the storage's name for a storage's top level. */
internal fun friendlyFolderName(folder: String): String {
    if (folder == FAVORITES_COLLECTION_KEY) return AppText.get(R.string.library_favorites)
    if (folder == UNPLACED_FOLDER) return AppText.get(R.string.common_internal_storage)
    val place = folderPlace(folder)
    return place.segments.lastOrNull() ?: place.storage ?: AppText.get(R.string.common_internal_storage)
}

/**
 * Scrolls just far enough to show the item at [index], with some context around it, and not at all when it is already
 * fully visible (so tapping a visible row does not make the list jump).
 */
internal suspend fun androidx.compose.foundation.lazy.LazyListState.scrollIntoView(index: Int) {
    val visible = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val viewportStart = layoutInfo.viewportStartOffset
    val viewportEnd = layoutInfo.viewportEndOffset
    if (visible != null && visible.offset >= viewportStart && visible.offset + visible.size <= viewportEnd) return
    // Leave the previous row visible above the target, so the list reads as continuing.
    animateScrollToItem((index - 1).coerceAtLeast(0))
}
