package org.aptura.player.ui.player

import android.graphics.Color
import androidx.core.graphics.toColorInt
import kotlinx.coroutines.flow.update
import org.aptura.player.core.settings.PlayerSettingsStore
import org.aptura.player.domain.model.DomainExternalSubtitle

/** Subtitle files added by hand, and how subtitles look. The look is one setting for every video. */
internal class SubtitleChoices(private val session: PlayerSession, private val settingsRepository: PlayerSettingsStore?) {

    private val ui = session.ui
    private val player = session.player

    fun addExternalSubtitles(subtitles: List<DomainExternalSubtitle>) {
        session.launch {
            player.addExternalSubtitles(subtitles)
        }
    }

    fun removeExternalSubtitles() {
        session.launch {
            player.removeExternalSubtitles()
        }
    }

    fun removeExternalSubtitle(trackLabel: String) {
        session.launch {
            player.removeExternalSubtitle(trackLabel)
        }
    }

    fun setSubtitleFontSize(sizeSp: Int) {
        ui.update { it.copy(subtitleFontSizeSp = sizeSp) }
        session.launch {
            settingsRepository?.updateSubtitleFontSize(sizeSp)
        }
    }

    fun setSubtitleTextColor(colorHex: String) {
        ui.update { it.copy(subtitleTextColorHex = colorHex) }
        session.launch {
            settingsRepository?.updateSubtitleTextColor(colorHex)
        }
    }

    fun setSubtitleBackgroundEnabled(enabled: Boolean) {
        ui.update { it.copy(subtitleBackgroundEnabled = enabled) }
        session.launch {
            settingsRepository?.updateSubtitleBackground(enabled)
        }
    }

    fun setSubtitleBackgroundOpacityPercent(percent: Int) {
        val clamped = percent.coerceIn(25, 100)
        ui.update { it.copy(subtitleBackgroundOpacityPercent = clamped) }
        session.launch {
            settingsRepository?.updateSubtitleBackgroundOpacityPercent(clamped)
        }
    }

    fun setSubtitleBottomOffsetPercent(percent: Int) {
        val clamped = percent.coerceIn(2, 25)
        ui.update { it.copy(subtitleBottomOffsetPercent = clamped) }
        session.launch {
            settingsRepository?.updateSubtitleBottomOffsetPercent(clamped)
        }
    }

    fun setSubtitleUseSystemStyle(enabled: Boolean) {
        ui.update { it.copy(subtitleUseSystemStyle = enabled) }
        session.launch {
            settingsRepository?.updateSubtitleUseSystemStyle(enabled)
        }
    }

    fun setSubtitleEncoding(encoding: String?) {
        ui.update { it.copy(subtitleEncoding = encoding) }
        session.launch {
            settingsRepository?.updateSubtitleEncoding(encoding)
        }
    }
}

/** The stored subtitle colour. A value that is no colour, from a hand-edited backup for example, shows as white. */
internal fun subtitleColorOrWhite(hex: String): Int = when {
    hex.isEmpty() -> Color.WHITE
    else -> try {
        hex.toColorInt()
    } catch (_: IllegalArgumentException) {
        Color.WHITE
    }
}
