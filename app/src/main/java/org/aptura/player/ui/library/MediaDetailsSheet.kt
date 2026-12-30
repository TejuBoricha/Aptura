package org.aptura.player.ui.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import java.util.Locale
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.ui.components.StableNavigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import org.aptura.player.core.media.CodecSupportReport
import org.aptura.player.core.media.DeviceCodecSupport
import org.aptura.player.core.media.MediaExtendedMetadata
import org.aptura.player.core.media.MediaLanguageLabels
import org.aptura.player.core.media.MediaMetadataInspector
import org.aptura.player.core.media.MediaPathResolver
import org.aptura.player.core.media.MediaPlayability
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import org.aptura.player.ui.components.ApturaButton
import org.aptura.player.ui.components.ApturaOutlinedButton
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.bottomSheetScrollInterceptor
import org.aptura.player.domain.usecase.ResumeRules
import androidx.compose.ui.platform.LocalDensity

/**
 * Where the details sheet reads the file system and MediaStore. Production uses the IO pool. A test replaces it with a
 * context that stays on the calling thread: in a Compose test the code after a hop to another thread resumes on that
 * thread, and the test harness then applies a frame there, which fails with "Only the original thread that created a
 * view hierarchy can touch its views".
 */
internal val LocalDetailsLookupContext = staticCompositionLocalOf<CoroutineContext> { Dispatchers.IO }
internal val LocalDetailsCodecReport = staticCompositionLocalOf<CodecSupportReport?> { null }
internal val LocalDetailsMetadataOverride = staticCompositionLocalOf<MediaExtendedMetadata?> { null }

private data class DetailsInspection(
    val metadata: MediaExtendedMetadata,
    val codecReport: CodecSupportReport
)

/**
 * Media Details Content (FR-LIB-013, R-A02, R-A09).
 * The video first (its frame, title and the facts people scan for), then what you can do with it, then the full
 * specification. Play used to sit under twenty rows of codec data; now it is the first thing under the title.
 */
@Composable
fun MediaDetailsContent(
    item: DomainMediaItem,
    onClose: () -> Unit,
    onPlayClick: () -> Unit,
    onPlayAudioOnlyClick: () -> Unit = {},
    onOpenWithClick: () -> Unit = {},
    onShareClick: () -> Unit = {},
    onResetProgressClick: () -> Unit = {},
    onUndoResetProgressClick: (Long, Boolean) -> Unit = { _, _ -> },
    onRenameClick: () -> Unit = {},
    onHideClick: () -> Unit = {},
    onDeleteClick: () -> Unit = {},
    onRemoveMissingClick: () -> Unit = {},
    onPlayNextClick: () -> Unit = {},
    onAddToQueueClick: () -> Unit = {},
    onToggleFavoriteClick: (() -> Unit)? = null,
    showCloseButton: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Both lookups touch the file system / MediaStore, so they run off the main thread. `null` = still loading.
    val lookupContext = LocalDetailsLookupContext.current
    val metadataOverride = LocalDetailsMetadataOverride.current
    val codecReportOverride = LocalDetailsCodecReport.current
    val resolvedPath by produceState<DetailLookup<String>?>(null, item.uri) {
        value = DetailLookup(withContext(lookupContext) { MediaPathResolver.resolve(context, item.uri) })
    }
    val inspection by produceState<DetailsInspection?>(
        null,
        item.uri,
        item.isMissing,
        metadataOverride,
        codecReportOverride
    ) {
        value = if (item.isMissing) {
            DetailsInspection(
                metadata = MediaExtendedMetadata(inspected = false),
                codecReport = codecReportOverride ?: CodecSupportReport("", emptyList(), emptyList())
            )
        } else {
            withContext(lookupContext) {
                val meta = metadataOverride ?: try {
                    MediaMetadataInspector.inspect(context, item.uri.toUri())
                } catch (_: Exception) {
                    MediaExtendedMetadata(inspected = false)
                }
                val codecs = codecReportOverride ?: DeviceCodecSupport.cachedReport()
                DetailsInspection(metadata = meta, codecReport = codecs)
            }
        }
    }
    val extended: MediaExtendedMetadata? = inspection?.metadata
    val codecReport: CodecSupportReport? = inspection?.codecReport
    val playability: MediaPlayability = remember(item.isMissing, extended, codecReport) {
        if (item.isMissing || extended == null || codecReport == null) {
            MediaPlayability.Unknown
        } else {
            DeviceCodecSupport.assessPlayability(extended, codecReport)
        }
    }
    val storagePath: String? = resolvedPath?.value
    val storagePathLabel = when {
        resolvedPath == null -> stringResource(R.string.library_locating_file)
        storagePath == null -> stringResource(R.string.common_unknown)
        else -> storagePath
    }
    val title = MediaFormatters.cleanTitle(item.title)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .bottomSheetScrollInterceptor()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(StableNavigationBars)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = 20.dp)
    ) {
        if (showCloseButton || onToggleFavoriteClick != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showCloseButton) {
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp).offset(x = (-12).dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.library_close_details),
                            tint = ApturaColors.TextMediumEmphasis
                        )
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                if (onToggleFavoriteClick != null) {
                    IconButton(onClick = onToggleFavoriteClick, modifier = Modifier.size(48.dp).offset(x = 12.dp)) {
                        Icon(
                            imageVector = if (item.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription = if (item.isFavorite) stringResource(R.string.library_remove_from_favorites) else stringResource(R.string.library_add_to_favorites),
                            tint = if (item.isFavorite) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis
                        )
                    }
                }
            }
        }

        // ---- Identity -------------------------------------------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            val thumbShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .width(128.dp)
                    .aspectRatio(16f / 9f)
                    .clip(thumbShape)
                    .background(ApturaColors.SurfaceElevated2)
                    .border(1.dp, ApturaColors.BorderSubtle, thumbShape)
            ) {
                VideoThumbnail(
                    uri = item.uri,
                    dateModifiedSec = item.dateModifiedSec,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
                if (item.durationMs > 0L) {
                    ThumbnailPill(
                        text = MediaFormatters.formatDuration(item.durationMs),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(5.dp)
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = ApturaTypography.titleLarge,
                    color = ApturaColors.TextHighEmphasis,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SpecChip(MediaFormatters.formatContainer(item.mimeType, item.title).substringBefore(' '))
                    MediaFormatters.qualityLabel(item.width, item.height)?.let { SpecChip(it) }
                    SpecChip(MediaFormatters.formatFileSize(item.sizeBytes))
                    when (playability) {
                        is MediaPlayability.VideoUnsupported -> WarningSpecChip(stringResource(R.string.library_may_not_play_here))
                        is MediaPlayability.AudioUnsupported -> WarningSpecChip(stringResource(R.string.library_audio_may_not_play_here))
                        MediaPlayability.Unknown, MediaPlayability.Playable -> Unit
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- Actions --------------------------------------------------------------------------------------------
        if (item.isMissing) {
            MissingVideoNotice(onRemoveMissingClick = onRemoveMissingClick)
        } else {
            PlayabilityNotice(
                playability = playability,
                canOpenInExternalApp = !item.uri.startsWith("file:", ignoreCase = true),
                onOpenWithClick = onOpenWithClick
            )
            // Side by side, a word such as "Fortsetzen" breaks in two at large text sizes, so there the buttons stack.
            val stacked = LocalDensity.current.fontScale > 1.3f
            val playButtons: @Composable (Modifier) -> Unit = { button ->
                ApturaButton(
                    // "Resume" only when the player will: the same rule it uses, so the button never promises a resume that then
                    // starts from the beginning (audit FUNC-08).
                    text = if (ResumeRules.resumeStartMs(item.playbackPositionMs, item.durationMs, item.isCompleted) != null) {
                        stringResource(R.string.library_resume_2)
                    } else {
                        stringResource(R.string.common_play)
                    },
                    icon = Icons.Default.PlayArrow,
                    onClick = onPlayClick,
                    modifier = button
                )
                ApturaOutlinedButton(
                    text = stringResource(R.string.common_audio_only),
                    icon = Icons.Default.Headphones,
                    onClick = onPlayAudioOnlyClick,
                    modifier = button
                )
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { playButtons(Modifier.fillMaxWidth()) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { playButtons(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(16.dp))
            val quickActions = listOf(
                Triple(Icons.AutoMirrored.Filled.PlaylistPlay, stringResource(R.string.library_quick_play_next), onPlayNextClick),
                Triple(Icons.AutoMirrored.Filled.PlaylistAdd, stringResource(R.string.library_quick_queue), onAddToQueueClick),
                Triple(Icons.Default.Edit, stringResource(R.string.library_quick_rename), onRenameClick),
                Triple(Icons.Default.Share, stringResource(R.string.common_share), onShareClick),
                Triple(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.library_open_with), onOpenWithClick)
            )
            // Five labels side by side break in the middle of a word at large text sizes, so there they take two rows.
            val perRow = if (LocalDensity.current.fontScale > 1.3f) 3 else quickActions.size
            quickActions.chunked(perRow).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    row.forEach { (icon, label, onClick) -> QuickAction(icon, label, onClick, Modifier.weight(1f)) }
                    // A shorter last row keeps the columns of the row above.
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        // ---- Progress -------------------------------------------------------------------------------------------
        val hasProgress = item.playbackPositionMs >= 1000L || item.isCompleted
        var previousProgress by remember(item.uri) { mutableStateOf<Pair<Long, Boolean>?>(null) }
        DetailsSection(stringResource(R.string.library_progress)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        item.isCompleted -> stringResource(R.string.library_watched)
                        item.playbackPositionMs >= 1000L && item.durationMs > 0L ->
                            stringResource(R.string.library_stopped_at_of, MediaFormatters.formatDuration(item.playbackPositionMs), MediaFormatters.formatDuration(item.durationMs))
                        item.playbackPositionMs >= 1000L ->
                            stringResource(R.string.library_stopped_at, MediaFormatters.formatDuration(item.playbackPositionMs))
                        previousProgress != null -> stringResource(R.string.library_progress_reset)
                        else -> stringResource(R.string.library_not_started)
                    },
                    style = ApturaTypography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (item.isCompleted) ApturaColors.StatusSuccess else ApturaColors.TextHighEmphasis,
                    modifier = Modifier.weight(1f)
                )
                if (hasProgress) {
                    ApturaTextButton(
                        text = stringResource(R.string.common_reset),
                        onClick = {
                            previousProgress = item.playbackPositionMs to item.isCompleted
                            onResetProgressClick()
                        },
                        tone = ApturaTone.Accent
                    )
                } else if (previousProgress != null) {
                    ApturaTextButton(
                        text = stringResource(R.string.common_undo),
                        onClick = {
                            val saved = previousProgress ?: return@ApturaTextButton
                            previousProgress = null
                            onUndoResetProgressClick(saved.first, saved.second)
                        },
                        tone = ApturaTone.Accent
                    )
                }
            }
        }

        // ---- Location -------------------------------------------------------------------------------------------
        DetailsSection(stringResource(R.string.library_location)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = storagePathLabel,
                    style = ApturaTypography.bodyMedium,
                    color = ApturaColors.TextHighEmphasis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    enabled = storagePath != null,
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText(AppText.get(R.string.library_video_path), storagePath.orEmpty())
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(context, AppText.get(R.string.library_storage_path_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.library_copy_path),
                        tint = ApturaColors.TextMediumEmphasis,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // ---- Video ----------------------------------------------------------------------------------------------
        DetailsSection(stringResource(R.string.common_video)) {
            MetadataRow(stringResource(R.string.library_codec), extended?.videoCodec ?: unknownOrLoading(extended))
            if (item.width > 0 && item.height > 0) {
                MetadataRow(stringResource(R.string.library_resolution), MediaFormatters.formatResolution(item.width, item.height))
            }
            if (item.frameRate > 0f) {
                MetadataRow(stringResource(R.string.library_frame_rate), AppText.leftToRight("%.2f fps".format(Locale.US, item.frameRate)))
            }
            // Label what the number really is: the container's overall bitrate is not the video stream's bitrate.
            val streamBitrate = extended?.videoBitrate?.takeIf { it > 0L }
            val overallBitrate = extended?.bitRateTotal?.takeIf { it > 0L }
            when {
                streamBitrate != null -> MetadataRow(stringResource(R.string.library_video_bitrate), MediaMetadataInspector.formatBitrate(streamBitrate))
                overallBitrate != null -> MetadataRow(stringResource(R.string.library_overall_bitrate), MediaMetadataInspector.formatBitrate(overallBitrate))
            }
            if (extended != null && extended.colorTransfer != null) {
                MetadataRow(stringResource(R.string.library_dynamic_range), extended.colorTransfer)
            } else if (extended?.isHdr == true) {
                MetadataRow(stringResource(R.string.library_dynamic_range), "HDR10 (10-bit)")
            }
            if (extended?.colorStandard != null) {
                MetadataRow(stringResource(R.string.library_color_space), extended.colorStandard)
            }
        }

        // ---- Audio ----------------------------------------------------------------------------------------------
        DetailsSection(stringResource(R.string.common_audio)) {
            if (extended != null && extended.audioTracks.isNotEmpty()) {
                extended.audioTracks.forEachIndexed { idx, track ->
                    val channelStr = MediaMetadataInspector.formatChannels(track.channelCount)
                    val sampleRateStr = MediaMetadataInspector.formatSampleRate(track.sampleRate)
                    val brStr = if (track.bitrate != null && track.bitrate > 0L) " · ${MediaMetadataInspector.formatBitrate(track.bitrate)}" else ""
                    val langStr = MediaLanguageLabels.displayName(track.language)?.let { " ($it)" } ?: ""
                    val supportSuffix = if (
                        codecReport != null &&
                        !DeviceCodecSupport.isAudioMimeSupported(track.mime, codecReport)
                    ) {
                        stringResource(R.string.library_not_supported_on_this_device)
                    } else {
                        ""
                    }
                    MetadataRow(
                        label = if (extended.audioTracks.size > 1) stringResource(R.string.player_track, idx + 1) + langStr else stringResource(R.string.library_stream) + langStr,
                        value = "${track.codec} · $channelStr · $sampleRateStr$brStr$supportSuffix"
                    )
                }
            } else {
                MetadataRow(stringResource(R.string.library_stream), if (extended?.inspected == true) stringResource(R.string.library_none_found) else unknownOrLoading(extended))
            }
        }

        // ---- Subtitles ------------------------------------------------------------------------------------------
        DetailsSection(stringResource(R.string.common_subtitles)) {
            if (extended != null && extended.subtitleTracks.isNotEmpty()) {
                extended.subtitleTracks.forEachIndexed { idx, sub ->
                    val langStr = MediaLanguageLabels.displayName(sub.language)?.let { " ($it)" } ?: ""
                    MetadataRow(stringResource(R.string.player_track, idx + 1) + langStr, sub.format)
                }
            } else {
                MetadataRow(stringResource(R.string.common_embedded), if (extended?.inspected == true) stringResource(R.string.library_none) else unknownOrLoading(extended))
            }
        }

        // ---- File -----------------------------------------------------------------------------------------------
        DetailsSection(stringResource(R.string.library_file)) {
            MetadataRow(stringResource(R.string.common_size), "${MediaFormatters.formatFileSize(item.sizeBytes)} (${MediaFormatters.formatExactBytes(item.sizeBytes)})")
            MetadataRow(stringResource(R.string.library_duration), MediaFormatters.formatDuration(item.durationMs))
            if (!item.mimeType.isNullOrBlank()) {
                MetadataRow(stringResource(R.string.library_format), "${MediaFormatters.formatContainer(item.mimeType, item.title)} · ${item.mimeType}")
            }
            if (item.dateAddedSec > 0L) {
                MetadataRow(stringResource(R.string.library_added), MediaFormatters.formatTimestamp(item.dateAddedSec))
            }
            if (item.dateModifiedSec > 0L) {
                MetadataRow(stringResource(R.string.library_modified), MediaFormatters.formatTimestamp(item.dateModifiedSec))
            }
        }

        // ---- Remove (kept apart from everything above, P2-03) ----------------------------------------------------
        if (!item.isMissing) {
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ApturaOutlinedButton(
                    text = stringResource(R.string.library_hide),
                    icon = Icons.Default.VisibilityOff,
                    onClick = onHideClick,
                    modifier = Modifier.weight(1f)
                )
                ApturaOutlinedButton(
                    text = stringResource(R.string.common_delete),
                    icon = Icons.Default.DeleteOutline,
                    tone = ApturaTone.Destructive,
                    onClick = onDeleteClick,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * Media Details Bottom Sheet (SCR-009, FR-LIB-013).
 * Truthful, granular metadata inspection with full path copy, video/audio codec specs,
 * HDR/channel detection, subtitle tracks, playback progress reset, and real Android storage contracts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaDetailsSheet(
    item: DomainMediaItem,
    onDismiss: () -> Unit,
    onPlayClick: () -> Unit,
    onPlayAudioOnlyClick: () -> Unit = {},
    onOpenWithClick: () -> Unit = {},
    onShareClick: () -> Unit,
    onResetProgressClick: () -> Unit = {},
    onUndoResetProgressClick: (Long, Boolean) -> Unit = { _, _ -> },
    onRenameClick: () -> Unit = {},
    onHideClick: () -> Unit = {},
    onDeleteClick: () -> Unit = {},
    onRemoveMissingClick: () -> Unit = {},
    onPlayNextClick: () -> Unit = {},
    onAddToQueueClick: () -> Unit = {},
    onToggleFavoriteClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ApturaColors.SurfaceElevated1,
        modifier = modifier
    ) {
        MediaDetailsContent(
            item = item,
            onClose = onDismiss,
            onPlayClick = {
                onDismiss()
                onPlayClick()
            },
            onPlayAudioOnlyClick = {
                onDismiss()
                onPlayAudioOnlyClick()
            },
            onOpenWithClick = {
                onDismiss()
                onOpenWithClick()
            },
            onShareClick = onShareClick,
            onResetProgressClick = onResetProgressClick,
            onUndoResetProgressClick = onUndoResetProgressClick,
            onRenameClick = {
                onDismiss()
                onRenameClick()
            },
            onHideClick = {
                onDismiss()
                onHideClick()
            },
            onDeleteClick = {
                onDismiss()
                onDeleteClick()
            },
            onRemoveMissingClick = {
                onDismiss()
                onRemoveMissingClick()
            },
            onPlayNextClick = {
                onDismiss()
                onPlayNextClick()
            },
            onAddToQueueClick = {
                onDismiss()
                onAddToQueueClick()
            },
            onToggleFavoriteClick = onToggleFavoriteClick,
            showCloseButton = false,
            modifier = Modifier.padding(bottom = 24.dp)
        )
    }
}

/** Result of a lookup that may legitimately find nothing; the holder lets "not finished yet" be told apart from "none". */
private data class DetailLookup<T>(val value: T?)

/** What to show for a value we could not read: "Reading…" while inspection runs, "Unknown" once it has failed. */
private fun unknownOrLoading(inspection: MediaExtendedMetadata?): String =
    if (inspection == null) AppText.get(R.string.common_reading) else AppText.get(R.string.common_unknown)
