package org.aptura.player.macrobenchmark

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

internal const val APP = "org.aptura.player"
internal const val ITERATIONS = 10
private const val VIDEOS = 120
private const val FOLDER = "Speed"
private const val TIMEOUT_MS = 20_000L
private const val SCAN_TIMEOUT_MS = 60_000L

/** Fills the phone with a library worth scrolling, once: the clips stay for the next run. */
internal fun seedLibrary() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.context
    val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val present = context.contentResolver.query(
        videos, arrayOf(MediaStore.Video.Media._ID), "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("%/$FOLDER/"), null
    )?.use { it.count } ?: 0
    val clip = context.assets.open("smoke_clip.mp4").use { it.readBytes() }
    for (n in present until VIDEOS) {
        val row = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Speed clip ${n + 1}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
        }
        val uri = checkNotNull(context.contentResolver.insert(videos, row)) { "MediaStore refused a clip" }
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(clip) }
    }
}

/** Gives the app video access and goes through the welcome guide when it is on screen, so that the library is what opens. */
internal fun MacrobenchmarkScope.openLibraryOnce() {
    device.executeShellCommand("pm grant $APP android.permission.READ_MEDIA_VIDEO")
    pressHome()
    startActivityAndWait()
    val first = device.wait(Until.findObject(By.text("Skip")), GUIDE_TIMEOUT_MS)
    if (first != null) {
        first.click()
        find(By.text("Start watching")).click()
    }
    // The first scan can take a while on an emulator.
    find(By.textStartsWith("Speed clip"), SCAN_TIMEOUT_MS)
}

private const val GUIDE_TIMEOUT_MS = 5_000L

internal fun MacrobenchmarkScope.waitForLibrary() {
    find(By.textStartsWith("Speed clip"))
}

internal fun MacrobenchmarkScope.scrollLibrary() {
    val list = find(By.scrollable(true).hasDescendant(By.textStartsWith("Speed clip")))
    // Away from the edges, where a swipe would be the system's Back or Home.
    list.setGestureMargin(device.displayWidth / 5)
    repeat(3) {
        list.fling(Direction.DOWN)
        device.waitForIdle()
    }
    list.fling(Direction.UP)
    device.waitForIdle()
}

/** Opens a video from the library and waits until the player's window is up. */
internal fun MacrobenchmarkScope.openPlayer() {
    find(By.textStartsWith("Speed clip")).click()
    check(device.wait(Until.gone(By.textStartsWith("All videos")), TIMEOUT_MS)) { "The library did not give way to the player" }
}

private fun MacrobenchmarkScope.find(selector: BySelector, timeoutMs: Long = TIMEOUT_MS): UiObject2 =
    checkNotNull(device.wait(Until.findObject(selector), timeoutMs)) { "Not on screen: $selector" }
