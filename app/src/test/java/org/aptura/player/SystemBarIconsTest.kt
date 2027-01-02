package org.aptura.player

import android.content.res.Configuration
import androidx.core.view.WindowCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The clock and battery icons must stay readable when the phone is turned. The app handles a turn itself, and the
 * library behind `enableEdgeToEdge` sets the icons again on every such change: from the phone's own light or dark mode,
 * unless told otherwise. With Aptura dark on a light phone the icons turned dark on a dark screen, and stayed so.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemBarIconsTest {

    /** Sets the icons like ApturaWindowChrome does for the screen on top, turns the phone, and looks at them again. */
    private fun assertIconsSurviveATurn(darkIcons: Boolean) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = darkIcons
        bars.isAppearanceLightNavigationBars = darkIcons

        val sideways = Configuration(activity.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        activity.window.decorView.dispatchConfigurationChanged(sideways)

        assertEquals("status bar", darkIcons, bars.isAppearanceLightStatusBars)
        assertEquals("navigation bar", darkIcons, bars.isAppearanceLightNavigationBars)
        controller.destroy()
    }

    @Test
    @Config(qualifiers = "notnight")
    fun darkScreen_onALightPhone_keepsLightIcons() = assertIconsSurviveATurn(darkIcons = false)

    @Test
    @Config(qualifiers = "night")
    fun lightScreen_onADarkPhone_keepsDarkIcons() = assertIconsSurviveATurn(darkIcons = true)

    @Test
    @Config(qualifiers = "notnight")
    fun lightScreen_onALightPhone_keepsDarkIcons() = assertIconsSurviveATurn(darkIcons = true)

    @Test
    @Config(qualifiers = "night")
    fun darkScreen_onADarkPhone_keepsLightIcons() = assertIconsSurviveATurn(darkIcons = false)
}
