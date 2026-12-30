package org.aptura.player.theme

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

/**
 * How Aptura chooses between its light and dark palettes.
 *
 * [SYSTEM] is the Android default and the recommended setting: the app follows the device's dark theme. [DARK] is
 * Aptura's cinematic baseline. The player itself is always dark, whatever this is set to: video is the hero, and a
 * bright control surface around it would fight the picture.
 */
enum class ThemeMode(@param:StringRes private val labelRes: Int) {
    SYSTEM(R.string.settings_system),
    LIGHT(R.string.settings_light),
    DARK(R.string.settings_dark);

    val label: String get() = AppText.get(labelRes)
}

/**
 * A curated set of accents. Each one has a dark-palette and a light-palette variant, because a cyan that glows on
 * near-black is unreadable on white. Both variants are checked for contrast in `ApturaPalettesTest`.
 */
enum class AccentColor(
    @param:StringRes private val labelRes: Int,
    internal val darkPrimary: Color,
    internal val darkSecondary: Color,
    internal val lightPrimary: Color,
    internal val lightSecondary: Color
) {
    CYAN(R.string.settings_cyan, Color(0xFF00E5FF), Color(0xFF00B4D8), Color(0xFF00707F), Color(0xFF005E6B)),
    BLUE(R.string.settings_blue, Color(0xFF6EA8FF), Color(0xFF3D6FD8), Color(0xFF1D4ED8), Color(0xFF173F9E)),
    VIOLET(R.string.settings_violet, Color(0xFFB388FF), Color(0xFF8C5CE0), Color(0xFF6D28D9), Color(0xFF4C1D95)),
    AMBER(R.string.settings_amber, Color(0xFFFFA000), Color(0xFFE67E00), Color(0xFF995200), Color(0xFF7A3300)),
    ROSE(R.string.settings_rose, Color(0xFFFF6E9C), Color(0xFFD94F7C), Color(0xFFB3124B), Color(0xFF8A0F38)),
    GOLD(R.string.settings_gold, Color(0xFFF5D77F), Color(0xFFD4AF37), Color(0xFF745700), Color(0xFF543E00));

    val label: String get() = AppText.get(labelRes)

    /** The colour a swatch should show in the palette that is currently on screen. */
    internal fun previewPrimary(dark: Boolean): Color = if (dark) darkPrimary else lightPrimary
}
