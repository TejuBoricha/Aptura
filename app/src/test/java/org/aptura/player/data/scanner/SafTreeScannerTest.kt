package org.aptura.player.data.scanner

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.aptura.player.data.database.MediaItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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

    data class FakeDocEntry(
        val docId: String,
        val displayName: String,
        val mimeType: String,
        val size: Long,
        val lastModifiedMs: Long
    )

    class FakeSafDocumentsProvider : ContentProvider() {
        val displayNames = mutableMapOf<String, String>()
        val childrenByParentId = mutableMapOf<String, List<FakeDocEntry>>()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            val segments = uri.pathSegments
            val childrenIdx = segments.indexOf("children")
            if (childrenIdx > 0) {
                val parentId = segments[childrenIdx - 1]
                val cursor = MatrixCursor(
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    )
                )
                childrenByParentId[parentId].orEmpty().forEach { entry ->
                    cursor.addRow(arrayOf<Any>(entry.docId, entry.displayName, entry.mimeType, entry.size, entry.lastModifiedMs))
                }
                return cursor
            }
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
            val name = displayNames[docId] ?: return null
            return MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)).apply {
                addRow(arrayOf(name))
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test
    fun scanTree_traversesSubfolders_respectsNoMedia_breaksCycles_filtersTinyAndNonVideo_andReusesUnchangedMetadata() =
        runTest {
            val authority = "org.aptura.test.saf.scanner"
            val provider = Robolectric.setupContentProvider(FakeSafDocumentsProvider::class.java, authority)
            val rootDocId = "primary:Movies"
            val treeUri = DocumentsContract.buildTreeDocumentUri(authority, rootDocId)
            val unchangedDocId = "primary:Movies/ep1.mkv"
            val unchangedUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, unchangedDocId).toString()

            provider.displayNames[rootDocId] = "Movies"
            provider.childrenByParentId[rootDocId] = listOf(
                FakeDocEntry(unchangedDocId, "ep1.mkv", "video/x-matroska", 50_000_000L, 1_700_000_000_000L),
                FakeDocEntry("primary:Movies/tiny.mp4", "tiny.mp4", "video/mp4", 512L, 1_700_000_000_000L),
                FakeDocEntry("primary:Movies/readme.txt", "readme.txt", "text/plain", 4_096L, 1_700_000_000_000L),
                FakeDocEntry("primary:Movies/Season1", "Season1", DocumentsContract.Document.MIME_TYPE_DIR, 0L, 0L),
                FakeDocEntry("primary:Movies/Hidden", "Hidden", DocumentsContract.Document.MIME_TYPE_DIR, 0L, 0L)
            )
            provider.childrenByParentId["primary:Movies/Season1"] = listOf(
                FakeDocEntry("primary:Movies/Season1/s01e01.mp4", "s01e01.mp4", "application/octet-stream", 25_000_000L, 1_700_000_100_000L),
                // Directory cycle back to root must not loop infinitely (audit DAT-20)
                FakeDocEntry(rootDocId, "CycleToRoot", DocumentsContract.Document.MIME_TYPE_DIR, 0L, 0L)
            )
            provider.childrenByParentId["primary:Movies/Hidden"] = listOf(
                FakeDocEntry("primary:Movies/Hidden/.nomedia", ".nomedia", "application/octet-stream", 0L, 0L),
                FakeDocEntry("primary:Movies/Hidden/secret.mp4", "secret.mp4", "video/mp4", 80_000_000L, 1_700_000_200_000L),
                FakeDocEntry("primary:Movies/Hidden/Nested", "Nested", DocumentsContract.Document.MIME_TYPE_DIR, 0L, 0L)
            )
            provider.childrenByParentId["primary:Movies/Hidden/Nested"] = listOf(
                FakeDocEntry("primary:Movies/Hidden/Nested/nested_secret.mp4", "nested_secret.mp4", "video/mp4", 90_000_000L, 1_700_000_300_000L)
            )

            val existingUnchanged = MediaItemEntity(
                mediaStoreId = -777L,
                uri = unchangedUri,
                title = "ep1",
                displayName = "ep1.mkv",
                durationMs = 2_400_000L,
                sizeBytes = 50_000_000L,
                mimeType = "video/x-matroska",
                width = 1920,
                height = 1080,
                dateAddedSec = 1_600_000_000L,
                dateModifiedSec = 1_700_000_000L,
                folderPath = "Movies"
            )

            val scanner = SafTreeScanner(context, ioDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
            val discovered = scanner.scanTree(treeUri, existingByUri = mapOf(unchangedUri to existingUnchanged))

            assertEquals("Only valid non-nomedia videos > 1KB must be indexed", 2, discovered.size)

            val ep1 = discovered.first { it.displayName == "ep1.mkv" }
            assertEquals(-777L, ep1.mediaStoreId)
            assertEquals(2_400_000L, ep1.durationMs)
            assertEquals(1920, ep1.width)
            assertEquals(1080, ep1.height)
            assertEquals("Movies", ep1.folderPath)

            val s01e01 = discovered.first { it.displayName == "s01e01.mp4" }
            assertEquals("Movies/Season1", s01e01.folderPath)
            assertTrue("New SAF item must receive negative synthetic ID", s01e01.mediaStoreId < 0L)
        }

    @Test
    fun scanTree_thirdPartyDocumentsProvider_indexesVideosEvenWhenMetadataDescriptorFails() = runTest {
        val authority = "com.example.cifs.documents"
        val provider = Robolectric.setupContentProvider(FakeSafDocumentsProvider::class.java, authority)
        val rootDocId = "share:NAS/Shows"
        val treeUri = DocumentsContract.buildTreeDocumentUri(authority, rootDocId)
        val docId = "share:NAS/Shows/pilot.mkv"

        provider.displayNames[rootDocId] = "Shows"
        provider.childrenByParentId[rootDocId] = listOf(
            FakeDocEntry(docId, "pilot.mkv", "video/x-matroska", 120_000_000L, 1_700_000_500_000L)
        )

        val scanner = SafTreeScanner(context, ioDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val discovered = scanner.scanTree(treeUri)

        assertEquals(1, discovered.size)
        val pilot = discovered.single()
        assertEquals(DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString(), pilot.uri)
        assertEquals("pilot", pilot.title)
        assertEquals("Shows", pilot.folderPath)
        assertEquals(120_000_000L, pilot.sizeBytes)
        assertEquals(0L, pilot.durationMs)
    }
}
