package org.aptura.player.macrobenchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Records what the app runs from its start to a playing video; `:app:generateBaselineProfile` puts the result in the app. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Before
    fun setUp() = seedLibrary()

    /** The start alone: these classes go first in the app's code, which only helps while there are few of them. */
    @Test
    fun start() = rule.collect(packageName = APP, includeInStartupProfile = true) {
        openLibraryOnce()
        killProcess()
        pressHome()
        startActivityAndWait()
        waitForLibrary()
    }

    @Test
    fun startScrollAndPlay() = rule.collect(packageName = APP, includeInStartupProfile = false) {
        openLibraryOnce()
        killProcess()
        pressHome()
        startActivityAndWait()
        waitForLibrary()
        scrollLibrary()
        openPlayer()
    }
}
