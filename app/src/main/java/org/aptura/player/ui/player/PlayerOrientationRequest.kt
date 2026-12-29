package org.aptura.player.ui.player

import android.content.pm.ActivityInfo

/**
 * The orientation the player asks for. [mode] is the viewer's choice: 0 automatic, 1 locked to landscape, 2 locked to
 * portrait. Automatic follows the video's shape when [matchVideo] is on and its size is known, and the device otherwise.
 */
internal fun playerOrientationRequest(mode: Int, matchVideo: Boolean, videoWidth: Int, videoHeight: Int): Int = when {
    mode == 1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    mode == 2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    !matchVideo || videoWidth <= 0 || videoHeight <= 0 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    videoWidth >= videoHeight -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
}
