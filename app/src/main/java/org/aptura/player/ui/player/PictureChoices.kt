package org.aptura.player.ui.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aptura.player.domain.model.PictureAdjustmentState

/** Contrast, color, rotation and mirror flip, kept for each video (launch audit ADD-05), and night mode, which is not. */
internal class PictureChoices(
    private val session: PlayerSession,
    private val loadPicture: (suspend (String) -> PictureAdjustmentState)?,
    private val savePicture: (suspend (String, PictureAdjustmentState) -> Unit)?
) {
    private val ui = session.ui
    private var pictureSaveJob: Job? = null
    private var pictureSaveUri: String? = null

    /** The picture kept for the video at [uri]. */
    suspend fun of(uri: String): PictureAdjustmentState = loadPicture?.invoke(uri) ?: PictureAdjustmentState()

    /** Keeps the picture for the video on screen. A drag changes it many times a second, so only where it rests is saved. */
    private fun rememberPicture() {
        val save = savePicture ?: return
        val uri = ui.value.videoUri
        if (uri.isBlank()) return
        val picture = ui.value.pictureAdjustment
        if (pictureSaveUri == uri) pictureSaveJob?.cancel() // a save for the video just left still goes through
        pictureSaveUri = uri
        pictureSaveJob = session.persistScope.launch {
            delay(PlayerViewModel.PICTURE_SAVE_DELAY_MS)
            save(uri, picture)
        }
    }

    fun setContrast(contrast: Float) {
        ui.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(contrast = contrast.coerceIn(0.5f, 1.5f)))
        }
        rememberPicture()
    }

    fun setSaturation(saturation: Float) {
        ui.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(saturation = saturation.coerceIn(0.0f, 2.0f)))
        }
        rememberPicture()
    }

    fun setNightMode(enabled: Boolean, warmth: Float = 0.4f) {
        ui.update {
            it.copy(
                pictureAdjustment = it.pictureAdjustment.copy(
                    isNightModeEnabled = enabled,
                    nightModeWarmth = warmth.coerceIn(0.1f, 0.8f)
                )
            )
        }
    }

    fun setRotationDegrees(degrees: Int) {
        ui.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(rotationDegrees = (degrees % 360 + 360) % 360))
        }
        rememberPicture()
    }

    fun rotateVideo() {
        ui.update {
            val next = (it.pictureAdjustment.rotationDegrees + 90) % 360
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(rotationDegrees = next))
        }
        rememberPicture()
    }

    fun setMirrorFlip(mirrored: Boolean) {
        ui.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(isMirrored = mirrored))
        }
        rememberPicture()
    }

    fun toggleMirrorFlip() {
        ui.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(isMirrored = !it.pictureAdjustment.isMirrored))
        }
        rememberPicture()
    }

    fun resetPictureAdjustments() {
        ui.update {
            it.copy(pictureAdjustment = PictureAdjustmentState())
        }
        rememberPicture()
    }
}
