package org.aptura.player.data.scanner

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.aptura.player.data.database.MediaItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SafTreeScannerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun computeSyntheticId_returnsDeterministic63BitNegativeValues_withoutCollisions() {
        val scanner = SafTreeScanner(context)
        val uriA = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2Fep1.mkv"
        val uriB = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2Fep2.mkv"

        val idA1 = scanner.computeSyntheticId(uriA)
        val idA2 = scanner.computeSyntheticId(uriA)
        val idB = scanner.computeSyntheticId(uriB)

        assertEquals(idA1, idA2)
        assertNotEquals(idA1, idB)
        assertTrue("Synthetic SAF IDs must be strictly negative to avoid MediaStore ID collisions", idA1 < 0L)
        assertTrue("Synthetic SAF IDs must be strictly negative to avoid MediaStore ID collisions", idB < 0L)
        assertTrue("Synthetic SAF IDs should use the 63-bit range beyond 32-bit Int.MIN_VALUE", idA1 < Int.MIN_VALUE.toLong() || idB < Int.MIN_VALUE.toLong())
    }

    @Test
    fun deduplicateSafItems_dropsSameFolderAndVolumeDuplicate_butKeepsOtherFoldersVolumesAndProviders() {
        val mediaStoreItem = MediaItemEntity(
            mediaStoreId = 101L,
            uri = "content://media/external/video/media/101",
            title = "ep1",
            displayName = "ep1.mkv",
            durationMs = 120_000L,
            sizeBytes = 50_000_000L,
            mimeType = "video/x-matroska",
            folderPath = "/storage/emulated/0/Movies"
        )
        val seenUris = mutableSetOf(mediaStoreItem.uri)
        val seenLocations = mutableSetOf<MediaScanWorker.SafDedupeKey>()
        MediaScanWorker.safDedupeKeyFor(mediaStoreItem)?.let { seenLocations.add(it) }

        val sameFolderDuplicate = MediaItemEntity(
            mediaStoreId = -1L,
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2FEP1.MKV",
            title = "EP1",
            displayName = "EP1.MKV",
            durationMs = 120_000L,
            sizeBytes = 50_000_000L,
            mimeType = "video/x-matroska",
            folderPath = "Movies"
        )
        val differentFolderCopy = MediaItemEntity(
            mediaStoreId = -2L,
            uri = "content://com.android.externalstorage.documents/tree/primary%3ABackup/document/primary%3ABackup%2Fep1.mkv",
            title = "ep1",
            displayName = "ep1.mkv",
            durationMs = 120_000L,
            sizeBytes = 50_000_000L,
            mimeType = "video/x-matroska",
            folderPath = "Backup"
        )
        val sdCardCopy = MediaItemEntity(
            mediaStoreId = -3L,
            uri = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies/document/1A2B-3C4D%3AMovies%2Fep1.mkv",
            title = "ep1",
            displayName = "ep1.mkv",
            durationMs = 120_000L,
            sizeBytes = 50_000_000L,
            mimeType = "video/x-matroska",
            folderPath = "Movies"
        )
        val overlappingSdCardDuplicate = MediaItemEntity(
            mediaStoreId = -4L,
            uri = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3A/document/1A2B-3C4D%3AMovies%2Fep1.mkv",
            title = "ep1",
            displayName = "ep1.mkv",
            durationMs = 120_000L,
            sizeBytes = 50_000_000L,
            mimeType = "video/x-matroska",
            folderPath = "SD/Movies"
        )
        val thirdPartyProviderCopy = MediaItemEntity(
            mediaStoreId = -5L,
            uri = "content://com.example.usb.documents/tree/root/document/ep1.mkv",
            title = "ep1",
            displayName = "ep1.mkv",
            durationMs = 120_000L,
            sizeBytes = 50_000_000L,
            mimeType = "video/x-matroska",
            folderPath = "USB"
        )

        val kept = MediaScanWorker.deduplicateSafItems(
            safItems = listOf(
                sameFolderDuplicate,
                differentFolderCopy,
                sdCardCopy,
                overlappingSdCardDuplicate,
                thirdPartyProviderCopy
            ),
            seenUris = seenUris,
            seenLocationKeys = seenLocations
        )

        assertEquals(
            "Same folder duplicate and overlapping SD tree duplicate must be dropped; other folders, volumes, and providers must be kept",
            listOf(differentFolderCopy.uri, sdCardCopy.uri, thirdPartyProviderCopy.uri),
            kept.map { it.uri }
        )
    }
}
