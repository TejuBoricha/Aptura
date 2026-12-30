package org.aptura.player.core.settings

import kotlinx.coroutines.flow.Flow
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.repository.AudioEffectsStore

/**
 * The settings the player reads and changes while a video plays. The player depends on this and not on how settings
 * are stored, so its screen and view model never import `data/` (launch audit IMP-18).
 */
interface PlayerSettingsStore : AudioEffectsStore {
    val settingsFlow: Flow<ApturaSettings>

    suspend fun updateDefaultAudioDelayMs(delayMs: Long)
    suspend fun updatePlayMode(mode: PlayMode)
    suspend fun updateSkipSilenceEnabled(enabled: Boolean)

    /** The picture kept for one video, by its URI. */
    suspend fun pictureAdjustment(uri: String): PictureAdjustmentState
    suspend fun rememberPictureAdjustment(uri: String, picture: PictureAdjustmentState)

    suspend fun updateSubtitleFontSize(sizeSp: Int)
    suspend fun updateSubtitleTextColor(colorHex: String)
    suspend fun updateSubtitleBackground(enabled: Boolean)
    suspend fun updateSubtitleBackgroundOpacityPercent(percent: Int)
    suspend fun updateSubtitleBottomOffsetPercent(percent: Int)
    suspend fun updateSubtitleUseSystemStyle(enabled: Boolean)
    suspend fun updateSubtitleEncoding(encoding: String?)
}
