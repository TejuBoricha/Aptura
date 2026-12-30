package org.aptura.player.ui.player

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import java.nio.charset.Charset
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.media.FrameCaptureCoordinator
import org.aptura.player.core.media.LocalSubtitleImportCoordinator
import org.aptura.player.core.media.ScrubPreviewCoordinator
import org.aptura.player.core.platform.AppText

/** Opens the phone's file picker for a subtitle file, and reports the one that was checked and copied. */
@Composable
internal fun rememberSubtitlePicker(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit): () -> Unit {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val coordinator = LocalSubtitleImportCoordinator.current
    val contract = remember { ActivityResultContracts.OpenDocument() }
    val launcher = rememberLauncherForActivityResult(contract = contract) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val overrideCharset = try {
                    uiState.subtitleEncoding?.let { Charset.forName(it) }
                } catch (_: IllegalArgumentException) {
                    null // this phone does not know the encoding: let the file decide
                }
                coordinator.importSubtitle(
                    context = context,
                    uri = uri,
                    overrideCharset = overrideCharset,
                    preferredVideoTitle = uiState.videoTitle.takeIf { it.isNotBlank() },
                    onExternalSubtitleSelected = { file, mimeType, label ->
                        onEvent(PlayerEvent.AddSubtitleFile(file.toString(), mimeType, label))
                    },
                    showToast = { msg, duration -> Toast.makeText(context, msg, duration).show() },
                    performHaptic = { type -> haptic.performHapticFeedback(type) }
                )
            }
        }
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/** Saves the frame on screen as a picture, with the turn and mirroring the viewer sees. */
@Composable
internal fun rememberFrameCapture(uiState: PlayerUiState, positionProvider: () -> PlayerPositionState): () -> Unit {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    return {
        if (uiState.videoUri.isNotBlank()) {
            coroutineScope.launch {
                val pos = positionProvider().currentPositionMs
                val uri = FrameCaptureCoordinator.captureAndSaveFrame(
                    context = context,
                    videoUri = Uri.parse(uiState.videoUri),
                    positionMs = pos,
                    videoTitle = uiState.videoTitle,
                    rotationDegrees = uiState.pictureAdjustment.rotationDegrees,
                    isMirrored = uiState.pictureAdjustment.isMirrored
                )
                if (uri != null) {
                    Toast.makeText(context, AppText.get(R.string.player_frame_saved_to_pictures_aptura), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, AppText.get(R.string.player_could_not_capture_frame), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

/** The small picture above the seek bar while a finger is on it. */
@Composable
internal fun rememberScrubPreview(uiState: PlayerUiState): ImageBitmap? {
    val context = LocalContext.current
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uiState.isScrubbing, uiState.scrubPositionMs / 2000L, uiState.videoUri) {
        if (uiState.isScrubbing && uiState.videoUri.isNotBlank()) {
            val bitmap = ScrubPreviewCoordinator.loadPreviewFrame(
                context = context,
                videoUri = Uri.parse(uiState.videoUri),
                positionMs = uiState.scrubPositionMs
            )
            preview = bitmap?.asImageBitmap()
        } else if (!uiState.isScrubbing) {
            preview = null
        }
    }
    return preview
}
