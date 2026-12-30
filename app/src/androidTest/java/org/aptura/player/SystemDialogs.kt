package org.aptura.player

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import java.io.ByteArrayOutputStream

/**
 * Presses Wait on Android's "... isn't responding" dialog when another app caused it. On a busy CI emulator the home
 * screen does, and its dialog then covers whatever the test is looking for. The same dialog about Aptura is a real
 * failure, so that one is reported.
 */
internal fun UiDevice.dismissNotRespondingDialogOfOtherApps() {
    val wait = findObject(By.res("android", "aerr_wait")) ?: return
    val title = findObject(By.res("android", "alertTitle"))?.text.orEmpty()
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val aptura = context.applicationInfo.loadLabel(context.packageManager).toString()
    if (title.contains(aptura)) throw AssertionError(title)
    wait.click()
}

/** What is on the screen, for the message of a failed test: CI keeps no picture of it. */
internal fun UiDevice.whatIsOnScreen(): String {
    val xml = ByteArrayOutputStream().also { dumpWindowHierarchy(it) }.toString("UTF-8")
    val words = Regex("(?:text|content-desc)=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.distinct()
    return "On screen ($currentPackageName): " + words.joinToString(" | ").take(1_500)
}
