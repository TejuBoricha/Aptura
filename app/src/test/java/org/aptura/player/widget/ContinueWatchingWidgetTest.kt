package org.aptura.player.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aptura.player.ContinueWatchingStep
import org.aptura.player.MainActivity
import org.aptura.player.R
import org.aptura.player.continueWatchingStep
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.database.toDomainMediaItem
import org.aptura.player.data.repository.MediaRepositoryImpl
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ApturaPalette
import org.aptura.player.theme.ApturaPalettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/** Launch audit ADD-09: the launcher shortcut and the widget go on with the last video and give nothing private away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContinueWatchingWidgetTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: ApturaDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ApturaDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun video(n: Int, played: Long = n.toLong()) = MediaItemEntity(
        mediaStoreId = n.toLong(), uri = "content://media/$n", title = "Movie $n", displayName = "Movie $n.mkv",
        durationMs = 100_000L, sizeBytes = 1_000L + n, mimeType = "video/x-matroska", folderPath = "/storage/emulated/0/Movies",
        playbackPositionMs = 43_000L, lastPlayedTimestamp = played
    )

    private fun shown(state: ContinueWatchingState): View =
        ContinueWatchingWidgets.viewsFor(context, state).apply(context, FrameLayout(context))

    @Test
    fun theVideoToContinue_isTheLastOneStarted_leavingOutWhatTheLibraryLeavesOut() = runBlocking {
        val dao = db.mediaItemDao()
        dao.insertOrUpdateAll(
            listOf(
                video(1),
                video(2),
                video(3).copy(isHidden = true),
                video(4).copy(isMissing = true),
                video(5).copy(isCompleted = true),
                video(6).copy(folderPath = MediaRepositoryImpl.EXTERNAL_FOLDER_PATH),
                video(7).copy(playbackPositionMs = 0L),
                video(8).copy(playbackPositionMs = 99_000L)
            )
        )

        assertEquals("content://media/2", dao.observeVideoToContinue().first()?.uri)

        dao.insertOrUpdateAll(dao.getAllVideosRaw().map { it.copy(isHidden = true) })
        assertNull("a hidden video never reaches the home screen", dao.observeVideoToContinue().first())
    }

    @Test
    fun screenSecurity_keepsTheTitleOffTheHomeScreen() {
        val item = video(1).toDomainMediaItem()

        assertEquals(ContinueWatchingState("Movie 1", 40), ContinueWatchingState.of(item, screenSecurity = false))
        assertEquals(ContinueWatchingState.PRIVATE, ContinueWatchingState.of(item, screenSecurity = true))
        assertEquals(ContinueWatchingState.PRIVATE, ContinueWatchingState.of(null, screenSecurity = false))
    }

    @Test
    fun theWidget_showsTheTitleAndHowFar_orOnlyItsName() {
        val open = shown(ContinueWatchingState("Movie 1", 40))
        assertEquals("Movie 1", open.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals(40, open.findViewById<ProgressBar>(R.id.widget_progress).progress)

        val private = shown(ContinueWatchingState.PRIVATE)
        assertEquals(View.GONE, private.findViewById<View>(R.id.widget_title).visibility)
        assertEquals("", private.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals(View.GONE, private.findViewById<View>(R.id.widget_progress).visibility)
    }

    @Test
    fun aTapOnTheWidget_asksTheAppToContinue() {
        shown(ContinueWatchingState.PRIVATE).findViewById<View>(R.id.widget_root).performClick()

        val started = shadowOf(context as android.app.Application).nextStartedActivity
        assertTrue(MainActivity.isContinueWatchingRequest(started))
        assertEquals(ComponentName(context, MainActivity::class.java), started.component)
    }

    @Test
    fun onlyItsOwnAction_isARequestToContinue() {
        assertTrue(MainActivity.isContinueWatchingRequest(MainActivity.continueWatchingIntent(context)))
        assertFalse(MainActivity.isContinueWatchingRequest(MainActivity.showPlayerIntent(context)))
        assertFalse(MainActivity.isContinueWatchingRequest(Intent(Intent.ACTION_MAIN)))
        assertFalse(MainActivity.isContinueWatchingRequest(null))
    }

    /** The shortcut's file cannot refer to the Kotlin constants, so a rename would break it without a word. */
    @Test
    fun theShortcut_opensThisAppWithTheSameRequest() {
        val android = "http://schemas.android.com/apk/res/android"
        val xml = context.resources.getXml(R.xml.shortcuts)
        while (xml.name != "intent" && xml.eventType != XmlPullParser.END_DOCUMENT) xml.next()

        assertEquals(MainActivity.ACTION_CONTINUE_WATCHING, xml.getAttributeValue(android, "action"))
        assertEquals(MainActivity::class.java.name, xml.getAttributeValue(android, "targetClass"))
        assertEquals(context.packageName, xml.getAttributeValue(android, "targetPackage"))
    }

    @Test
    fun continuing_showsTheLoadedVideo_orResumesTheLastOne_orDoesNothing() {
        val library = listOf(video(1), video(2)).map { it.toDomainMediaItem() }

        assertEquals(ContinueWatchingStep.ShowLoaded("content://media/2"), continueWatchingStep(library, "content://media/2"))
        assertEquals(ContinueWatchingStep.Resume(library[1]), continueWatchingStep(library, "content://media/1"))
        assertEquals(ContinueWatchingStep.Resume(library[1]), continueWatchingStep(library, null))
        assertNull(continueWatchingStep(emptyList(), "content://media/2"))
    }

    @Test
    fun theColours_matchTheLightPalette() = assertColours(ApturaPalettes.light(AccentColor.CYAN))

    @Test
    @Config(qualifiers = "night")
    fun theColours_matchTheDarkPalette() = assertColours(ApturaPalettes.dark(AccentColor.CYAN))

    private fun assertColours(palette: ApturaPalette) {
        assertEquals(palette.surfaceElevated1.toArgb(), context.getColor(R.color.widget_background))
        assertEquals(palette.textHighEmphasis.toArgb(), context.getColor(R.color.widget_text))
        assertEquals(palette.textMediumEmphasis.toArgb(), context.getColor(R.color.widget_text_secondary))
        assertEquals(palette.controlTrack.toArgb(), context.getColor(R.color.widget_track))
        assertEquals(palette.accentPrimary.toArgb(), context.getColor(R.color.widget_accent))
        assertEquals(palette.textOnAccent.toArgb(), context.getColor(R.color.widget_on_accent))
    }
}
