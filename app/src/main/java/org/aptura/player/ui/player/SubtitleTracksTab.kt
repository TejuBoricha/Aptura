@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.ui.player

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SubtitlesOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aptura.player.R
import org.aptura.player.core.media.MediaLanguageLabels
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import org.aptura.player.domain.model.DetectedSidecarSubtitle

/**
 * Tab 1: Subtitle Tracks & Import
 */
@Composable
internal fun SubtitleTracksTab(
    uiState: PlayerUiState,
    onSubtitleTrackSelected: (Int?) -> Unit,
    onImportSubtitleClick: () -> Unit,
    onRemoveExternalSubtitle: (String) -> Unit,
    onSearchWebClick: () -> Unit,
    onAttachRecentSubtitle: (DetectedSidecarSubtitle) -> Unit,
    onDismissRecentSubtitle: () -> Unit
) {
    val haptic = LocalHapticFeedback.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Affordance 0: Found in Downloads (Auto-detected recent download)
        if (uiState.recentDownloadedSubtitle != null) {
            val recent = uiState.recentDownloadedSubtitle
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ApturaColors.StatusSuccess.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, ApturaColors.StatusSuccess.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ApturaColors.StatusSuccess.copy(alpha = 0.2f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = ApturaColors.StatusSuccess,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.player_found_in_downloads),
                                style = ApturaTypography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = ApturaColors.StatusSuccess
                            )
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = ApturaColors.StatusSuccess.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = stringResource(R.string.player_recent),
                                    style = ApturaTypography.labelSmall.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = ApturaColors.StatusSuccess,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            text = "${recent.displayName} • ${recent.languageLabel}",
                            style = ApturaTypography.labelSmall,
                            color = ApturaColors.TextHighEmphasis,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onAttachRecentSubtitle(recent)
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ApturaColors.StatusSuccess,
                                contentColor = Color(0xFF003915)
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.player_attach),
                                style = ApturaTypography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF003915)
                                )
                            )
                        }

                        IconButton(
                            onClick = onDismissRecentSubtitle,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.player_dismiss_recent_subtitle),
                                tint = ApturaColors.TextLowEmphasis,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Caption track list: one card per option keeps long sidecar names readable.
        Text(
            text = stringResource(R.string.player_track_3),
            style = ApturaTypography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            color = ApturaColors.TextMediumEmphasis
        )

        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val isOffSelected = uiState.selectedSubtitleTrackIndex == null
            TrackOptionCard(
                selected = isOffSelected,
                icon = Icons.Default.SubtitlesOff,
                title = stringResource(R.string.common_off),
                subtitle = stringResource(R.string.player_hide_all_on_screen_captions),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSubtitleTrackSelected(null)
                }
            )

            uiState.subtitleTracks.forEach { track ->
                val language = MediaLanguageLabels.displayName(track.language)
                // Sidecar labels are built as "English · SDH (file.en.srt)": keep the language/role as the
                // title and let the file name take the metadata line instead of truncating both.
                val splitAt = if (track.isExternal) track.label.indexOf(" (") else -1
                val hasFileHint = splitAt > 0 && track.label.endsWith(")")
                val title = if (hasFileHint) track.label.substring(0, splitAt) else track.label
                val fileHint = if (hasFileHint) track.label.substring(splitAt + 2, track.label.length - 1) else null
                val isSupported = track.isSupported
                val imageFormat = track.imageSubtitleFormatLabel
                val baseSubtitle = when {
                    !isSupported -> stringResource(R.string.player_not_supported_on_this_device)
                    fileHint != null -> fileHint
                    track.isExternal -> stringResource(R.string.player_imported_file)
                    language != null -> stringResource(R.string.player_embedded, language)
                    else -> stringResource(R.string.common_embedded)
                }
                val subtitle = if (isSupported && imageFormat != null) {
                    stringResource(R.string.player_image_2, baseSubtitle, imageFormat)
                } else {
                    baseSubtitle
                }
                val badge = when {
                    !isSupported -> stringResource(R.string.player_unsupported)
                    track.isExternal -> stringResource(R.string.player_external)
                    imageFormat != null -> stringResource(R.string.player_image)
                    else -> null
                }
                TrackOptionCard(
                    selected = uiState.selectedSubtitleTrackIndex == track.index,
                    icon = Icons.Default.Subtitles,
                    title = title,
                    subtitle = subtitle,
                    badge = badge,
                    enabled = isSupported,
                    onClick = {
                        if (isSupported) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSubtitleTrackSelected(track.index)
                        }
                    },
                    onRemove = if (track.isExternal) {
                        { onRemoveExternalSubtitle(track.label) }
                    } else {
                        null
                    }
                )
            }
        }

        // Import External Subtitle Affordance Card
        Surface(
            onClick = onImportSubtitleClick,
            shape = RoundedCornerShape(14.dp),
            color = ApturaColors.SurfaceElevated1,
            border = BorderStroke(1.dp, ApturaColors.AccentPrimary.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ApturaColors.AccentSubtle,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = ApturaColors.AccentPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.player_import_subtitle_file),
                        style = ApturaTypography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = ApturaColors.TextHighEmphasis
                    )
                    Text(
                        text = stringResource(R.string.player_supports_srt_vtt_ass_ssa_ttml),
                        style = ApturaTypography.labelSmall,
                        color = ApturaColors.TextMediumEmphasis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = ApturaColors.AccentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Search Subtitles on Web Card
        Surface(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onSearchWebClick()
            },
            shape = RoundedCornerShape(14.dp),
            color = ApturaColors.SurfaceElevated1,
            border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ApturaColors.AccentSubtle,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = ApturaColors.AccentPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.player_search_subtitles_on_web),
                            style = ApturaTypography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = ApturaColors.TextHighEmphasis
                        )
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = ApturaColors.AccentSubtle
                        ) {
                            Text(
                                text = stringResource(R.string.player_online),
                                style = ApturaTypography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = ApturaColors.AccentPrimary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    val querySnippet = uiState.cleanSearchQuery.ifBlank { uiState.videoTitle }
                    Text(
                        text = stringResource(R.string.player_subdl_opensubtitles_for, querySnippet),
                        style = ApturaTypography.labelSmall,
                        color = ApturaColors.TextMediumEmphasis,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = ApturaColors.AccentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * One selectable caption track. Long sidecar file names stay on a single ellipsized line, while the
 * metadata line (source + language) gets its own row so badges never get squeezed into a vertical strip.
 */
@Composable
private fun TrackOptionCard(
    selected: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    badge: String? = null,
    onRemove: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) ApturaColors.AccentPrimary.copy(alpha = 0.10f) else ApturaColors.SurfaceElevated1,
        border = BorderStroke(
            1.dp,
            if (selected) ApturaColors.AccentPrimary.copy(alpha = 0.55f) else ApturaColors.BorderSubtle
        ),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected,
                    role = Role.RadioButton,
                    enabled = enabled,
                    onClick = onClick
                )
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (selected) ApturaColors.AccentSubtle else ApturaColors.SurfaceElevated2,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = ApturaTypography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (selected) ApturaColors.AccentPrimary else ApturaColors.TextHighEmphasis,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = subtitle,
                        style = ApturaTypography.labelSmall,
                        color = ApturaColors.TextMediumEmphasis,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (badge != null) {
                        MetaBadge(text = badge)
                    }
                }
            }

            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.player_remove_external_subtitle),
                        tint = ApturaColors.StatusError.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.common_selected),
                    tint = ApturaColors.AccentPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun MetaBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = ApturaColors.AccentSubtle,
        border = BorderStroke(0.5.dp, ApturaColors.AccentPrimary.copy(alpha = 0.35f))
    ) {
        Text(
            text = text.uppercase(),
            style = ApturaTypography.labelSmall.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            ),
            color = ApturaColors.AccentPrimary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
