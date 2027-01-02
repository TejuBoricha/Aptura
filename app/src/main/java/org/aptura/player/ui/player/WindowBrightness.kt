package org.aptura.player.ui.player

import android.content.Context
import android.content.res.Resources
import android.media.AudioManager
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Per-window brightness override used by the swipe-to-adjust gesture and Picture tab slider.
 *
 *  - Operates in perceptual slider space (`0f..1f` -> `0%..100%`) and maps onto linear
 *    `WindowManager.LayoutParams.screenBrightness` (`MIN..1.0f`) via a quadratic perceptual curve
 *    ([fractionToScreenBrightness]), matching human luminance perception and VLC's brightness response
 *    so indoor levels (`10%..60%`) adjust smoothly instead of jumping immediately to half-peak nits.
 *  - When no override is active it seeds from the device's real brightness ([systemBrightnessFraction]),
 *    correctly normalizing high-range OEM `SCREEN_BRIGHTNESS` scales (`0..1023`, `0..2047`, `0..4095` on
 *    OxygenOS/ColorOS/MIUI) instead of clamping `raw / raw` to `100%`.
 *  - [restore] puts the window back exactly as it was found on exit (audit P1-05).
 */
class WindowBrightness(
    private val window: Window?,
    private val systemBrightness: () -> Float
) {
    private val original: Float =
        window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

    /** Current effective perceptual brightness fraction in `0f..1f`. */
    fun current(): Float {
        val override = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        return if (override < 0f) {
            systemBrightness().coerceIn(0f, 1f)
        } else {
            screenBrightnessToFraction(override)
        }
    }

    /** Applies [delta] in perceptual `0f..1f` slider space and returns the new fraction, or null without a window. */
    fun adjustBy(delta: Float): Float? = setTo(current() + delta)

    /**
     * Sets perceptual brightness to [fraction] (`0f..1f`), writing the corresponding hardware window brightness
     * in `[MIN]..1f` so the screen is never pitch-dark, and returns the clamped perceptual fraction, or null without a window.
     */
    fun setTo(fraction: Float): Float? {
        val target = window ?: return null
        val clampedFraction = fraction.coerceIn(0f, 1f)
        val params = target.attributes
        params.screenBrightness = fractionToScreenBrightness(clampedFraction)
        target.attributes = params
        return clampedFraction
    }

    fun restore() {
        val target = window ?: return
        val params = target.attributes
        params.screenBrightness = original
        target.attributes = params
    }

    companion object {
        const val MIN = 0.01f

        /** Fraction of the player gesture pane height required to sweep full `0%..100%` volume or brightness (VLC feel). */
        const val GESTURE_SWEEP_HEIGHT_FRACTION = 0.65f

        /** Converts a perceptual `0f..1f` UI slider fraction into linear `WindowManager.LayoutParams.screenBrightness` (`MIN..1f`). */
        fun fractionToScreenBrightness(fraction: Float): Float {
            val p = fraction.coerceIn(0f, 1f)
            return (MIN + (1f - MIN) * (p * p)).coerceIn(MIN, 1f)
        }

        /** Inverse of [fractionToScreenBrightness]: converts a window `screenBrightness` (`MIN..1f`) back into perceptual `0f..1f`. */
        fun screenBrightnessToFraction(screenBrightness: Float): Float {
            if (screenBrightness <= MIN) return 0f
            if (screenBrightness >= 1f) return 1f
            val normalized = ((screenBrightness - MIN) / (1f - MIN)).coerceIn(0f, 1f)
            return sqrt(normalized).coerceIn(0f, 1f)
        }

        /** Resolves the ceiling for integer `Settings.System.SCREEN_BRIGHTNESS` across standard (255) and OEM (1023/2047/4095) scales. */
        internal fun resolveBrightnessScaleMax(raw: Int, resourceMax: Int): Int = when {
            resourceMax > 255 && raw <= resourceMax -> resourceMax
            raw > 2047 -> 4095
            raw > 1023 -> 2047
            raw > 255 -> 1023
            else -> maxOf(255, resourceMax)
        }

        /** The user's system brightness setting as perceptual `0f..1f` (falls back to mid-range if unreadable). */
        fun systemBrightnessFraction(context: Context): Float {
            // Prefer Android's float setting (`0.0..1.0` linear) when present so OEM integer scale mismatches cannot distort it.
            try {
                val rawFloat = Settings.System.getFloat(context.contentResolver, "screen_brightness_float")
                if (!rawFloat.isNaN() && rawFloat in 0f..1f) {
                    return screenBrightnessToFraction(rawFloat)
                }
            } catch (_: Settings.SettingNotFoundException) {
                // Fall back to integer SCREEN_BRIGHTNESS below.
            } catch (_: SecurityException) {
                // The setting is not public, and a phone may refuse to let an app read it. Fall back the same way.
            }

            val raw = try {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            } catch (_: Settings.SettingNotFoundException) {
                128
            }
            val resMax = try {
                val id = context.resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
                if (id != 0) context.resources.getInteger(id) else 255
            } catch (_: Resources.NotFoundException) {
                255
            }
            val maxScale = resolveBrightnessScaleMax(raw, resMax).toFloat()
            return (raw.coerceAtLeast(0) / maxScale).coerceIn(0f, 1f)
        }
    }
}

/**
 * Computes hybrid hardware + player sub-step volume targets for a continuous `0f..1f` gesture volume fraction.
 *
 * Android's `STREAM_MUSIC` typically has only 15–25 integer steps (6–7% jumps), or 150 steps on fine-volume OEM ROMs.
 * Combining the ceiling integer stream step with a `0f..1f` player gain trim produces smooth, strictly monotonic
 * 1%-resolution loudness changes across the entire drag while avoiding redundant `AudioManager.setStreamVolume` IPC calls.
 */
internal data class HybridVolumeTarget(
    val streamVolume: Int,
    val playerVolume: Float,
    val displayPercent: Int
)

internal fun computeHybridVolumeTarget(fraction: Float, maxStreamVolume: Int): HybridVolumeTarget {
    val safeMax = maxStreamVolume.coerceAtLeast(1)
    val clamped = fraction.coerceIn(0f, 1f)
    val exactSteps = clamped * safeMax.toFloat()
    val targetStream = if (clamped <= 0f) {
        0
    } else {
        ceil(exactSteps - 1e-4f).toInt().coerceIn(1, safeMax)
    }
    val finePlayerGain = if (targetStream <= 0) {
        1f
    } else {
        (exactSteps / targetStream.toFloat()).coerceIn(0f, 1f)
    }
    val percent = Math.round(clamped * 100f).coerceIn(0, 100)
    return HybridVolumeTarget(
        streamVolume = targetStream,
        playerVolume = finePlayerGain,
        displayPercent = percent
    )
}

internal fun readEffectiveVolumeFraction(
    audioManager: AudioManager?,
    maxStreamVolume: Int,
    currentPlayerVolume: Float
): Float {
    if (audioManager == null || maxStreamVolume <= 0) return 0.5f
    val streamVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxStreamVolume)
    return ((streamVol.toFloat() / maxStreamVolume.toFloat()) * currentPlayerVolume.coerceIn(0f, 1f)).coerceIn(0f, 1f)
}
