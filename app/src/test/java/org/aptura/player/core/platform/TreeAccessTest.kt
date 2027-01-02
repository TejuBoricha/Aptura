package org.aptura.player.core.platform

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A folder can be given for reading only, and Android refuses a request for more than was given. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TreeAccessTest {

    private val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMovies")
    private val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private val readAndWrite = read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private val asked = mutableListOf<Int>()

    private fun phoneThatRefuses(vararg refused: Int): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val resolver = object : ContentResolver(app) {
            override fun takePersistableUriPermission(uri: Uri, modeFlags: Int) = answer(modeFlags)
            override fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) = answer(modeFlags)
            private fun answer(flags: Int) {
                asked += flags
                if (flags in refused) throw SecurityException("no such permission")
            }
        }
        return object : ContextWrapper(app) {
            override fun getContentResolver(): ContentResolver = resolver
        }
    }

    @Test
    fun aFolderForReadingAndWriting_isKeptWithBoth() {
        assertTrue(phoneThatRefuses().keepTreeAccess(tree))
        assertEquals(listOf(readAndWrite), asked)
    }

    @Test
    fun aFolderForReadingOnly_isKeptForReading() {
        assertTrue(phoneThatRefuses(readAndWrite).keepTreeAccess(tree))
        assertEquals(listOf(readAndWrite, read), asked)
    }

    @Test
    fun aFolderThatIsNoLongerOurs_isReported_andDoesNotCrash() {
        val phone = phoneThatRefuses(readAndWrite, read)

        assertFalse(phone.keepTreeAccess(tree))
        assertFalse(phone.releaseTreeAccess(tree))
    }
}
