package org.aptura.player

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.aptura.player.data.playback.PlayerManager
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * Direct Robolectric tests for [MainActivity] intent handling and instance-state persistence (audit QA-1, APP-7, SEC-7).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityIntentStateTest {

    @Test
    fun onSaveInstanceState_marksLaunchNotConsumedWhileActionViewIsStillPending() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse("content://media/external/video/media/77")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        controller.create()

        val savedState = Bundle()
        controller.saveInstanceState(savedState)

        // Launch URI was not consumed by Compose navigation yet, so recreation must preserve it.
        assertFalse(savedState.getBoolean("aptura.launch_consumed", true))
        assertNull(ShadowToast.getTextOfLatestToast())
        controller.destroy()
    }

    @Test
    fun onCreate_withRefusedActionViewScheme_doesNotQueueLaunchAndShowsToast() {
        ShadowToast.reset()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse("https://example.com/movie.mp4")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        controller.create()

        val savedState = Bundle()
        controller.saveInstanceState(savedState)

        assertTrue(savedState.getBoolean("aptura.launch_consumed", false))
        assertEquals(MainActivity.REFUSED_VIEW_URI_MESSAGE, ShadowToast.getTextOfLatestToast())
        controller.destroy()
    }

    @Test
    fun onNewIntent_withPrivateStorageFileUri_doesNotQueueLaunchAndShowsToast() {
        ShadowToast.reset()
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val privateDb = File(controller.get().dataDir, "databases/aptura.db")
        val privateIntent = Intent(Intent.ACTION_VIEW).apply {
            data = Uri.fromFile(privateDb)
        }

        controller.newIntent(privateIntent)

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        assertTrue(savedState.getBoolean("aptura.launch_consumed", false))
        assertEquals(MainActivity.REFUSED_VIEW_URI_MESSAGE, ShadowToast.getTextOfLatestToast())
        controller.destroy()
    }

    @Test
    fun onCreate_withActionViewMissingData_doesNotShowRefusedToast() {
        ShadowToast.reset()
        val intent = Intent(Intent.ACTION_VIEW)
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).create()

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        assertTrue(savedState.getBoolean("aptura.launch_consumed", false))
        assertNull(ShadowToast.getTextOfLatestToast())
        controller.destroy()
    }

    @Test
    fun onSaveInstanceState_marksLaunchConsumedWhenStartedWithoutPendingIntent() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create()

        val savedState = Bundle()
        controller.saveInstanceState(savedState)

        assertTrue(savedState.getBoolean("aptura.launch_consumed", false))
        controller.destroy()
    }

    @Test
    fun onNewIntent_withShowPlayerAction_setsPendingShowPlayerUnconsumed() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create()

        val showIntent = MainActivity.showPlayerIntent(ApplicationProvider.getApplicationContext())
        controller.newIntent(showIntent)

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        assertFalse(savedState.getBoolean("aptura.launch_consumed", true))
        controller.destroy()
    }

    @Test
    fun acceptedViewUri_rejectsProcSysAndDevFilePaths() {
        val privateDirs = listOf(File("/data/user/0/org.aptura.player"))
        for (path in listOf("/proc/self/environ", "/sys/kernel/notes", "/dev/null")) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("file://$path")
            }
            assertNull("Expected $path to be rejected", MainActivity.acceptedViewUri(intent, privateDirs))
        }
    }

    @Test
    fun handleBackgroundAudioOnStop_pausesWhenBackgroundAudioDisabled_andSkipsRotationAndPip() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        val player = ExoPlayer.Builder(context).build()
        try {
            player.playWhenReady = true

            // Rotation or PiP never pauses or disables video
            assertFalse(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = false,
                    isChangingConfigurations = true,
                    isInPictureInPictureMode = false
                )
            )
            assertTrue(player.playWhenReady)

            assertFalse(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = false,
                    isChangingConfigurations = false,
                    isInPictureInPictureMode = true,
                    isScreenInteractive = true
                )
            )
            assertTrue(player.playWhenReady)

            // Locking the screen while in PiP must pause playback when background audio is OFF
            assertFalse(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = false,
                    isChangingConfigurations = false,
                    isInPictureInPictureMode = true,
                    isScreenInteractive = false
                )
            )
            assertFalse(player.playWhenReady)
            player.playWhenReady = true

            // Background audio ON while playing requests disabling video decoding in background
            assertTrue(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = true,
                    isChangingConfigurations = false,
                    isInPictureInPictureMode = false
                )
            )
            assertTrue(player.playWhenReady)

            // When video track is already disabled (Audio-only mode), do not toggle videoDisabledForBackground
            player.trackSelectionParameters = TrackSelectionParameters.Builder(context)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
            assertFalse(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = true,
                    isChangingConfigurations = false,
                    isInPictureInPictureMode = false
                )
            )

            // Explicit Audio-only mode keeps playing even when backgroundAudioEnabled is OFF and screen locks
            assertFalse(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = false,
                    isChangingConfigurations = false,
                    isInPictureInPictureMode = false,
                    isScreenInteractive = false
                )
            )
            assertTrue(player.playWhenReady)

            // Restore video track -> normal video mode pauses when backgroundAudioEnabled is OFF
            player.trackSelectionParameters = TrackSelectionParameters.Builder(context)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .build()
            assertFalse(
                activity.handleBackgroundAudioOnStop(
                    player = player,
                    backgroundAudioEnabled = false,
                    isChangingConfigurations = false,
                    isInPictureInPictureMode = false
                )
            )
            assertFalse(player.playWhenReady)
        } finally {
            player.release()
            controller.destroy()
        }
    }

    @Test
    fun actionScreenOffBroadcast_pausesActiveVideoPlaybackByDefault() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        PlayerManager.release()
        val playbackController = PlayerManager.getOrCreate(context)
        val player = playbackController.player as ExoPlayer
        player.playWhenReady = true

        val activityController = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        try {
            assertFalse("Default backgroundAudioEnabled must be false", activityController.get().backgroundAudioEnabled)
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertFalse("Screen lock broadcast must pause active video playback", player.playWhenReady)
        } finally {
            activityController.destroy()
            PlayerManager.release()
        }
    }

    @Test
    fun lifecycleStartStopPipAndPrivateMode_updateWindowFlagsAndBackgroundVideoState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settingsRepo = ApturaSettingsRepository(context)
        runBlocking { settingsRepo.updatePrivateMode(true) }

        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        try {
            PlayerManager.videoDisabledForBackground = true
            controller.start().resume()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertFalse(
                "onStart must clear videoDisabledForBackground and re-enable video",
                PlayerManager.videoDisabledForBackground
            )
            val secureFlags = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE
            assertEquals(WindowManager.LayoutParams.FLAG_SECURE, secureFlags)

            activity.onPictureInPictureModeChanged(true, Configuration(activity.resources.configuration))
            activity.onPictureInPictureModeChanged(false, Configuration(activity.resources.configuration))
            activity.enterPictureInPicture(showToastOnDisabled = false)

            runBlocking { settingsRepo.updatePrivateMode(false) }
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val clearedFlags = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE
            assertEquals(0, clearedFlags)

            controller.pause().stop()
        } finally {
            controller.destroy()
            PlayerManager.release()
        }
    }
}
