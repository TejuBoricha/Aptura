package org.aptura.player

import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.navigation3.runtime.NavKey
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.aptura.player.data.playback.Media3PlaybackController
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.ui.player.PlayerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every way into the player and out of it. What matters most is where leaving goes: back to the app that opened the
 * video, or to Aptura's own screen below the player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerNavigatorTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // Runs only when a test says so: where a tap leads is decided before anything is loaded.
    private val dispatcher = StandardTestDispatcher()
    private val backStack = mutableListOf<NavKey>(MediaLibrary)
    private val externalLaunch = mutableStateOf(false)
    private var isPlayRequested = false
    private lateinit var viewModel: PlayerViewModel
    private lateinit var navigator: PlayerNavigator

    private val first = video("content://media/1")
    private val second = video("content://media/2")

    @Before
    fun setUp() {
        val controller = Media3PlaybackController(
            player = playerWithoutPlayback(),
            scope = TestScope(dispatcher),
            mainDispatcher = dispatcher,
            enablePositionTicker = false,
            ioDispatcher = dispatcher
        )
        viewModel = PlayerViewModel(controller, emptyLibrary(), dispatcher = dispatcher)
        navigator = PlayerNavigator(backStack, viewModel, externalLaunch, composeRule.activity)
    }

    @Test
    fun aVideoFromTheLibrary_opensThePlayer_andLeavingItStaysInAptura() {
        navigator.play(second, listOf(first, second))

        assertEquals(listOf(MediaLibrary, PlayerKey(second.uri)), backStack)
        assertEquals(second.uri, viewModel.uiState.value.videoUri)

        navigator.onLeft()

        assertFalse("Aptura must stay open", composeRule.activity.isFinishing)
    }

    @Test
    fun leavingThePlayer_pausesTheVideo() {
        navigator.play(first, listOf(first))
        dispatcher.scheduler.runCurrent()
        assertTrue("the video must have been started", isPlayRequested)

        navigator.onLeft()
        dispatcher.scheduler.runCurrent()

        assertFalse("the video must not go on under the library", isPlayRequested)
    }

    @Test
    fun aVideoFromAnotherApp_goesBackToThatAppWhenThePlayerIsLeft() {
        composeRule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        navigator.playForOtherApp("content://files/clip")
        assertEquals(listOf(MediaLibrary, PlayerKey("content://files/clip")), backStack)
        assertTrue(externalLaunch.value)

        navigator.onLeft()

        assertTrue("the other app must come back", composeRule.activity.isFinishing)
        assertFalse(externalLaunch.value)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, composeRule.activity.requestedOrientation)
    }

    @Test
    fun aVideoFromAnotherApp_replacesThePlayerThatIsOpen() {
        navigator.play(first, listOf(first))
        navigator.playForOtherApp("content://files/clip")

        assertEquals(listOf(MediaLibrary, PlayerKey("content://files/clip")), backStack)
    }

    @Test
    fun whateverIsOpenedInsideAptura_isNoLongerForTheOtherApp() {
        val waysIn = mapOf<String, () -> Unit>(
            "play" to { navigator.play(first, listOf(first)) },
            "resume" to { navigator.resume(first, listOf(first)) },
            "playlist" to { navigator.playQueue(listOf(first, second), 1) },
            "file picker" to { navigator.playFile("content://files/picked") },
            "notification" to { navigator.showLoaded(first.uri) }
        )
        waysIn.forEach { (name, open) ->
            externalLaunch.value = true
            open()
            assertFalse(name, externalLaunch.value)
        }
    }

    @Test
    fun theLoadedVideo_isShownOnce_andNothingIsShownWithoutOne() {
        navigator.showLoaded(null)
        assertEquals(listOf<NavKey>(MediaLibrary), backStack)

        navigator.showLoaded(first.uri)
        navigator.showLoaded(second.uri)
        assertEquals("a player on screen is left alone", listOf(MediaLibrary, PlayerKey(first.uri)), backStack)
    }

    // --- What the system asks for from outside ---

    @Test
    fun openWith_opensTheVideoForTheOtherApp() {
        val handled = launch(uri = "content://files/clip")

        assertEquals(listOf("uri"), handled)
        assertEquals(listOf(MediaLibrary, PlayerKey("content://files/clip")), backStack)
        assertTrue(externalLaunch.value)
    }

    @Test
    fun theNotification_opensTheVideoThatIsLoaded() {
        val handled = launch(notification = true, loaded = first.uri)

        assertEquals(listOf("notification"), handled)
        assertEquals(listOf(MediaLibrary, PlayerKey(first.uri)), backStack)
    }

    @Test
    fun theWidget_resumesTheStartedVideo_inPlaceOfThePlayerThatIsOpen() {
        backStack += PlayerKey(second.uri)
        val started = first.copy(playbackPositionMs = 60_000L, lastPlayedTimestamp = 1L)

        val handled = launch(widget = true, loaded = second.uri, library = listOf(started, second))

        assertEquals(listOf("widget"), handled)
        assertEquals(listOf(MediaLibrary, PlayerKey(first.uri)), backStack)
        assertEquals(first.uri, viewModel.uiState.value.videoUri)
    }

    @Test
    fun theWidget_letsTheLoadedVideoGoOn() {
        val started = first.copy(playbackPositionMs = 60_000L, lastPlayedTimestamp = 1L)

        val handled = launch(widget = true, loaded = first.uri, library = listOf(started))

        assertEquals(listOf("go on", "widget"), handled)
        assertEquals(listOf(MediaLibrary, PlayerKey(first.uri)), backStack)
    }

    @Test
    fun theWidget_withNothingStarted_onlyOpensTheApp() {
        val handled = launch(widget = true, library = listOf(first, second))

        assertEquals(listOf("widget"), handled)
        assertEquals(listOf<NavKey>(MediaLibrary), backStack)
    }

    /** Starts the app with these requests. @return what was reported as done, in order */
    private fun launch(
        uri: String? = null,
        notification: Boolean = false,
        widget: Boolean = false,
        loaded: String? = null,
        library: List<DomainMediaItem> = emptyList()
    ): List<String> {
        val handled = mutableListOf<String>()
        composeRule.setContent {
            LaunchRequests(
                initialLaunchUri = uri,
                onLaunchUriConsumed = { handled += "uri" },
                showPlayerRequested = notification,
                onShowPlayerHandled = { handled += "notification" },
                continueWatchingRequested = widget,
                onContinueWatchingHandled = { handled += "widget" },
                player = navigator,
                loadedVideoUri = { loaded },
                library = { library },
                onPlayLoaded = { handled += "go on" }
            )
        }
        composeRule.waitForIdle()
        return handled
    }

    private fun video(uri: String) = DomainMediaItem(
        uri = uri,
        title = uri.substringAfterLast('/'),
        durationMs = 600_000L,
        sizeBytes = 1L,
        mimeType = "video/mp4"
    )

    /**
     * Only remembers whether it was asked to play. A real ExoPlayer would open the video on threads of its own and stop
     * them halfway, which can leave Robolectric's native code half loaded for every test that follows in the same process.
     */
    private fun playerWithoutPlayback(): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java)
    ) { _, method, args ->
        when (method.name) {
            "play" -> { isPlayRequested = true; null }
            "pause" -> { isPlayRequested = false; null }
            "setPlayWhenReady" -> { isPlayRequested = args[0] as Boolean; null }
            "getPlayWhenReady" -> isPlayRequested
            "getPlaybackState" -> Player.STATE_IDLE
            "getPlaybackParameters" -> PlaybackParameters.DEFAULT
            "getTrackSelectionParameters" -> TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
            "getCurrentTracks" -> Tracks.EMPTY
            else -> when (method.returnType) {
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Boolean::class.javaPrimitiveType -> false
                Float::class.javaPrimitiveType -> 0f
                else -> null
            }
        }
    } as Player

    private fun emptyLibrary(): MediaRepository = Proxy.newProxyInstance(
        MediaRepository::class.java.classLoader,
        arrayOf(MediaRepository::class.java)
    ) { _, method, _ ->
        when {
            method.returnType == Flow::class.java -> emptyFlow<Any>()
            method.name == "getChapters" -> emptyList<Any>()
            else -> null
        }
    } as MediaRepository
}
