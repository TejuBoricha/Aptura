package org.aptura.player.data.playback

import org.aptura.player.core.playback.DrcProfileCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrcProfileCalculatorTest {

    @Test
    fun zeroPercent_isIdentityTransfer_andZeroFallbackGain() {
        val profile = DrcProfileCalculator.forPercent(0)
        assertEquals(0, profile.percent)
        assertEquals(1.0f, profile.compressorRatio, 0.001f)
        assertEquals(0f, profile.makeupGainDb, 0.001f)
        assertEquals(0, profile.fallbackLinearGainMb)
        assertEquals(-28f, profile.estimateSteadyStateOutputDb(-28f), 0.001f)
        assertEquals(-3f, profile.estimateSteadyStateOutputDb(-3f), 0.001f)
    }

    @Test
    fun hundredPercent_liftsQuietDialogue_andAttenuatesLoudPeaks_shrinkingDynamicRange() {
        val profile = DrcProfileCalculator.forPercent(100)

        val whisperIn = -30f
        val normalSpeechIn = -22f
        val explosionIn = -2f

        val whisperOut = profile.estimateSteadyStateOutputDb(whisperIn)
        val speechOut = profile.estimateSteadyStateOutputDb(normalSpeechIn)
        val explosionOut = profile.estimateSteadyStateOutputDb(explosionIn)

        assertTrue("Quiet voices must be boosted ($whisperIn -> $whisperOut)", whisperOut > whisperIn + 5f)
        assertTrue("Normal dialogue must be boosted ($normalSpeechIn -> $speechOut)", speechOut > normalSpeechIn + 5f)
        assertTrue("Loud explosions must be attenuated ($explosionIn -> $explosionOut)", explosionOut < explosionIn - 4f)

        val inputDynamicRange = explosionIn - whisperIn // 28 dB
        val outputDynamicRange = explosionOut - whisperOut
        assertTrue(
            "Dynamic range must compress substantially (was $inputDynamicRange dB, got $outputDynamicRange dB)",
            outputDynamicRange < inputDynamicRange * 0.6f
        )
    }

    @Test
    fun transferCurve_isMonotonic_andNeverExceedsBrickwallLimiterCeiling() {
        for (percent in listOf(15, 50, 85, 100)) {
            val profile = DrcProfileCalculator.forPercent(percent)
            var previousOut = -100f
            for (step in -60..6) {
                val inputDb = step.toFloat()
                val outDb = profile.estimateSteadyStateOutputDb(inputDb)
                assertTrue("Transfer curve must be monotonic at $percent% ($inputDb dB)", outDb >= previousOut - 1e-4f)
                assertTrue("Brickwall limiter must cap peaks at -1.0 dBFS (got $outDb)", outDb <= -1.0f + 1e-4f)
                previousOut = outDb
            }
        }
    }

    @Test
    fun outOfRangePercentages_clampSafelyWithoutInvalidRatios() {
        val negative = DrcProfileCalculator.forPercent(-45)
        val excessive = DrcProfileCalculator.forPercent(350)

        assertEquals(DrcProfileCalculator.forPercent(0), negative)
        assertEquals(DrcProfileCalculator.forPercent(100), excessive)
        assertEquals(600, excessive.fallbackLinearGainMb)
    }
}
