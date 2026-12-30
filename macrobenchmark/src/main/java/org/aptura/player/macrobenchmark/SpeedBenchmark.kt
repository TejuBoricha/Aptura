package org.aptura.player.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The names of these tests are the keys in `tools/performance/budgets.json`. */
@RunWith(AndroidJUnit4::class)
class SpeedBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Before
    fun setUp() = seedLibrary()

    @Test
    fun coldStart() {
        var ready = false
        rule.measureRepeated(
            packageName = APP,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.COLD,
            iterations = ITERATIONS,
            setupBlock = {
                if (!ready) {
                    openLibraryOnce()
                    ready = true
                }
                pressHome()
            }
        ) {
            startActivityAndWait()
        }
    }

    @Test
    fun scrollLibrary() = frames { scrollLibrary() }

    @Test
    fun openPlayer() = frames { openPlayer() }

    private fun frames(measured: androidx.benchmark.macro.MacrobenchmarkScope.() -> Unit) {
        var ready = false
        rule.measureRepeated(
            packageName = APP,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = null,
            iterations = ITERATIONS,
            setupBlock = {
                if (!ready) {
                    openLibraryOnce()
                    ready = true
                }
                killProcess()
                pressHome()
                startActivityAndWait()
                waitForLibrary()
            },
            measureBlock = measured
        )
    }
}
