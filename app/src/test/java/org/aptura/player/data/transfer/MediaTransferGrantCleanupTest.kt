package org.aptura.player.data.transfer

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression test for audit DAT-10: temporary SAF destination URI grants taken for one-off copy/move transfers
 * must be released after completion unless the URI is one of the user's persisted library folders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaTransferGrantCleanupTest {

    private class RecordingContentResolver(base: Context) : ContentResolver(base) {
        val released = mutableListOf<Pair<Uri, Int>>()

        override fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) {
            released += uri to modeFlags
        }
    }

    private fun contextWith(resolver: ContentResolver): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        return object : ContextWrapper(base) {
            override fun getContentResolver(): ContentResolver = resolver
        }
    }

    @Test
    fun temporarySafDestination_isReleasedWhenNotInPersistedLibraryFolders() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val resolver = RecordingContentResolver(base)
        val destination = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies"

        releaseTemporaryTransferGrant(
            context = contextWith(resolver),
            destinationUri = destination,
            persistedSafFolders = setOf("content://com.android.externalstorage.documents/tree/primary%3ADownloads")
        )

        assertEquals(1, resolver.released.size)
        assertEquals(destination.toUri(), resolver.released.single().first)
        assertEquals(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            resolver.released.single().second
        )
    }

    @Test
    fun persistedLibrarySafFolder_isNeverReleased() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val resolver = RecordingContentResolver(base)
        val destination = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies"

        releaseTemporaryTransferGrant(
            context = contextWith(resolver),
            destinationUri = destination,
            persistedSafFolders = setOf(destination)
        )

        assertTrue(resolver.released.isEmpty())
    }

    @Test
    fun nonContentDestinationPath_isIgnored() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val resolver = RecordingContentResolver(base)

        releaseTemporaryTransferGrant(
            context = contextWith(resolver),
            destinationUri = "/storage/emulated/0/Movies/Trips",
            persistedSafFolders = emptySet()
        )

        assertTrue(resolver.released.isEmpty())
    }
}
