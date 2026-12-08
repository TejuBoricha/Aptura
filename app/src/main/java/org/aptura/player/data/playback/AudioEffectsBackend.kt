@file:Suppress("DEPRECATION")

package org.aptura.player.data.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.min

/**
 * Dynamic range compression parameters for Night Mode / Dialogue Boost (FEAT-14).
 * Compresses loud transients above [compressorThresholdDb] by [compressorRatio] while applying
 * [makeupGainDb] to lift quiet dialogue and brickwall-limiting peaks at [limiterThresholdDb].
 */
data class DrcProfile(
    val percent: Int,
    val compressorThresholdDb: Float,
    val compressorRatio: Float,
    val kneeWidthDb: Float,
    val makeupGainDb: Float,
    val limiterThresholdDb: Float = -1.0f,
    val fallbackLinearGainMb: Int
) {
    /**
     * Estimates steady-state output level (dBFS) for a given [inputDb] (<= 0 dBFS),
     * modeling the compressor transfer curve, makeup gain, and output brickwall limiter.
     */
    fun estimateSteadyStateOutputDb(inputDb: Float): Float {
        if (percent <= 0) return inputDb
        val compressed = if (inputDb <= compressorThresholdDb) {
            inputDb
        } else {
            compressorThresholdDb + (inputDb - compressorThresholdDb) / compressorRatio
        }
        return min(limiterThresholdDb, compressed + makeupGainDb)
    }
}

/**
 * Pure calculator mapping user-facing Dialogue Boost percentage (0..100%) to a [DrcProfile].
 */
object DrcProfileCalculator {
    fun forPercent(rawPercent: Int): DrcProfile {
        val clamped = rawPercent.coerceIn(0, 100)
        if (clamped == 0) {
            return DrcProfile(
                percent = 0,
                compressorThresholdDb = 0f,
                compressorRatio = 1.0f,
                kneeWidthDb = 6.0f,
                makeupGainDb = 0f,
                limiterThresholdDb = -1.0f,
                fallbackLinearGainMb = 0
            )
        }
        val t = clamped / 100f
        return DrcProfile(
            percent = clamped,
            compressorThresholdDb = -12.0f - (10.0f * t), // -12 dBFS -> -22 dBFS
            compressorRatio = 1.4f + (2.6f * t),          // 1.4:1 -> 4.0:1
            kneeWidthDb = 6.0f + (4.0f * t),              // 6 dB -> 10 dB soft knee
            makeupGainDb = 7.5f * t,                      // 0 dB -> +7.5 dB dialogue lift
            limiterThresholdDb = -1.0f,
            fallbackLinearGainMb = clamped * AudioEnhancementController.LOUDNESS_MB_PER_PERCENT
        )
    }
}

/**
 * The thin edge between [AudioEnhancementController] and Android's AudioFX framework. The controller holds the logic
 * (what is on, at which level, what survives a new audio session); this layer only creates and drives the effects, so
 * that logic can be tested without an audio HAL. Every `create` returns null when the device cannot provide the effect.
 */
interface AudioEffectsBackend {
    fun equalizer(sessionId: Int): EqualizerEffect?
    fun bassBoost(sessionId: Int): StrengthEffect?
    fun virtualizer(sessionId: Int): StrengthEffect?
    fun loudness(sessionId: Int): LoudnessEffect?
}

interface EqualizerEffect {
    val bandCount: Int
    val minLevelMb: Int
    val maxLevelMb: Int
    fun centerFreqHz(band: Int): Int
    fun bandLevelMb(band: Int): Int
    fun setBandLevelMb(band: Int, levelMb: Int)
    fun setEnabled(enabled: Boolean)
    fun release()
}

interface StrengthEffect {
    val strengthSupported: Boolean

    /** 0..1000 */
    fun setStrength(permille: Int)
    fun setEnabled(enabled: Boolean)
    fun release()
}

interface LoudnessEffect {
    fun setTargetGainMb(milliBels: Int)

    /**
     * Applies dialogue boost / night-mode dynamic range compression (0..100%).
     * API 28+ [DynamicsProcessing] backends apply soft-knee compression + brickwall limiting;
     * legacy backends fall back to linear [setTargetGainMb].
     */
    fun setLoudnessPercent(percent: Int) {
        setTargetGainMb(DrcProfileCalculator.forPercent(percent).fallbackLinearGainMb)
    }

    fun setEnabled(enabled: Boolean)
    fun release()
}

/** The real thing. Constructors throw on devices/emulators without the effect; that becomes "not available". */
object AndroidAudioEffectsBackend : AudioEffectsBackend {

    override fun equalizer(sessionId: Int): EqualizerEffect? = try {
        val eq = Equalizer(0, sessionId)
        object : EqualizerEffect {
            override val bandCount = eq.numberOfBands.toInt()
            override val minLevelMb = eq.bandLevelRange[0].toInt()
            override val maxLevelMb = eq.bandLevelRange[1].toInt()
            override fun centerFreqHz(band: Int) = eq.getCenterFreq(band.toShort()) / 1000
            override fun bandLevelMb(band: Int) = eq.getBandLevel(band.toShort()).toInt()
            override fun setBandLevelMb(band: Int, levelMb: Int) = eq.setBandLevel(band.toShort(), levelMb.toShort())
            override fun setEnabled(enabled: Boolean) { eq.enabled = enabled }
            override fun release() = eq.release()
        }
    } catch (_: Throwable) {
        null
    }

    override fun bassBoost(sessionId: Int): StrengthEffect? = try {
        val effect = BassBoost(0, sessionId)
        object : StrengthEffect {
            override val strengthSupported = effect.strengthSupported
            override fun setStrength(permille: Int) = effect.setStrength(permille.toShort())
            override fun setEnabled(enabled: Boolean) { effect.enabled = enabled }
            override fun release() = effect.release()
        }
    } catch (_: Throwable) {
        null
    }

    override fun virtualizer(sessionId: Int): StrengthEffect? = try {
        val effect = Virtualizer(0, sessionId)
        object : StrengthEffect {
            override val strengthSupported = effect.strengthSupported
            override fun setStrength(permille: Int) = effect.setStrength(permille.toShort())
            override fun setEnabled(enabled: Boolean) { effect.enabled = enabled }
            override fun release() = effect.release()
        }
    } catch (_: Throwable) {
        null
    }

    override fun loudness(sessionId: Int): LoudnessEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            createDynamicsProcessingLoudness(sessionId)?.let { return it }
        }
        return createLinearLoudnessEnhancer(sessionId)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun createDynamicsProcessingLoudness(sessionId: Int): LoudnessEffect? = try {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            /* channelCount = */ 2,
            /* preEqInUse = */ false,
            /* preEqBandCount = */ 0,
            /* mbcInUse = */ true,
            /* mbcBandCount = */ 1,
            /* postEqInUse = */ false,
            /* postEqBandCount = */ 0,
            /* limiterInUse = */ true
        ).build()
        val dp = DynamicsProcessing(0, sessionId, config)
        object : LoudnessEffect {
            override fun setTargetGainMb(milliBels: Int) {
                val approxPercent = (milliBels / AudioEnhancementController.LOUDNESS_MB_PER_PERCENT).coerceIn(0, 100)
                applyProfile(DrcProfileCalculator.forPercent(approxPercent))
            }

            override fun setLoudnessPercent(percent: Int) {
                applyProfile(DrcProfileCalculator.forPercent(percent))
            }

            private fun applyProfile(profile: DrcProfile) {
                val band = DynamicsProcessing.MbcBand(
                    /* enabled = */ profile.percent > 0,
                    /* cutoffFrequency = */ 20_000f,
                    /* attackTime = */ 5f,
                    /* releaseTime = */ 80f,
                    /* ratio = */ profile.compressorRatio,
                    /* threshold = */ profile.compressorThresholdDb,
                    /* kneeWidth = */ profile.kneeWidthDb,
                    /* noiseGateThreshold = */ -75f,
                    /* expanderRatio = */ 1.0f,
                    /* preGain = */ 0f,
                    /* postGain = */ profile.makeupGainDb
                )
                val mbc = DynamicsProcessing.Mbc(true, profile.percent > 0, 1).apply {
                    setBand(0, band)
                }
                val limiter = DynamicsProcessing.Limiter(
                    /* inUse = */ true,
                    /* enabled = */ profile.percent > 0,
                    /* linkGroup = */ 0,
                    /* attackTime = */ 1f,
                    /* releaseTime = */ 60f,
                    /* ratio = */ 10f,
                    /* threshold = */ profile.limiterThresholdDb,
                    /* postGain = */ 0f
                )
                dp.setInputGainAllChannelsTo(0f)
                dp.setMbcAllChannelsTo(mbc)
                dp.setLimiterAllChannelsTo(limiter)
            }

            override fun setEnabled(enabled: Boolean) {
                dp.enabled = enabled
            }

            override fun release() = dp.release()
        }
    } catch (_: Throwable) {
        null
    }

    private fun createLinearLoudnessEnhancer(sessionId: Int): LoudnessEffect? = try {
        val effect = LoudnessEnhancer(sessionId)
        object : LoudnessEffect {
            override fun setTargetGainMb(milliBels: Int) = effect.setTargetGain(milliBels)
            override fun setEnabled(enabled: Boolean) { effect.enabled = enabled }
            override fun release() = effect.release()
        }
    } catch (_: Throwable) {
        null
    }
}
