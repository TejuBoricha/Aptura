package org.aptura.player.core.media

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaFileTransferTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var destinationFile: File
    private lateinit var provider: DestinationProvider

    class DestinationProvider : ContentProvider() {
        lateinit var outputFile: File
        lateinit var createdUri: Uri
        var availableBytes: Long? = null
        var createCount = 0
        val deletedUris = mutableListOf<Uri>()

        /** The size this provider says the written document has. Null leaves the column out, as many providers do. */
        var reportedSize: Long? = null

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            if (uri == DocumentsContract.buildRootsUri("org.aptura.test.documents")) {
                return MatrixCursor(
                    arrayOf(
                        DocumentsContract.Root.COLUMN_ROOT_ID,
                        DocumentsContract.Root.COLUMN_AVAILABLE_BYTES
                    )
                ).apply {
                    addRow(arrayOf<Any?>("root", availableBytes))
                }
            }
            val size = reportedSize
            if (size != null) {
                return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any?>(uri.lastPathSegment.orEmpty(), size))
                }
            }
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
                addRow(arrayOf(uri.lastPathSegment.orEmpty()))
            }
        }

        override fun getType(uri: Uri) = "video/mp4"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (!outputFile.exists() && (mode == "r" || mode == "rw")) {
                throw java.io.FileNotFoundException("Missing document: $uri")
            }
            return ParcelFileDescriptor.open(outputFile, ParcelFileDescriptor.parseMode(mode))
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            return when (method) {
                "android:createDocument" -> {
                    createCount++
                    Bundle().apply {
                        putParcelable("uri", createdUri)
                    }
                }

                "android:deleteDocument" -> {
                    val uri = extras?.getParcelable("uri", Uri::class.java)
                    if (uri != null) deletedUris += uri
                    outputFile.delete()
                    Bundle.EMPTY
                }

                else -> super.call(method, arg, extras)
            }
        }
    }

    /** A source that says it holds [reportedSize] bytes but whose stream ends after [file]'s bytes: a flaky USB reader. */
    class SourceProvider : ContentProvider() {
        lateinit var file: File
        var reportedSize: Long = 0L

        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("clip.mp4", reportedSize))
            }

        override fun getType(uri: Uri) = "video/mp4"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** A MediaStore that accepts an insert, writes to a file and says the stored video has [reportedSize] bytes. */
    class MediaStoreDestinationProvider : ContentProvider() {
        lateinit var outputFile: File
        var reportedSize: Long? = null
        var insertCount = 0
        val published = mutableListOf<Uri>()
        val deleted = mutableListOf<Uri>()

        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("clip.mp4", reportedSize))
            }

        override fun getType(uri: Uri) = "video/mp4"
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            insertCount++
            return Uri.parse("content://media/external/video/media/55")
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            // IS_PENDING = 0 is what makes the video visible to every app.
            if (values?.getAsInteger("is_pending") == 0) published += uri
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleted += uri
            outputFile.delete()
            return 1
        }

        /**
         * MediaStore does not support the document calls, and says so by throwing. `DocumentsContract.deleteDocument`
         * reports success whenever the call does not throw, so a provider that answers quietly would hide that the
         * copy's cleanup has to fall back to a plain `delete`.
         */
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
            throw UnsupportedOperationException("Unsupported call: $method")

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (!outputFile.exists() && (mode == "r" || mode == "rw")) {
                throw java.io.FileNotFoundException("Missing pending row: $uri")
            }
            return ParcelFileDescriptor.open(outputFile, ParcelFileDescriptor.parseMode(mode))
        }
    }

    @Before
    fun registerDestinationProvider() {
        destinationFile = temporaryFolder.newFile("copied.mp4")
        destinationFile.writeBytes(byteArrayOf())
        provider = Robolectric.setupContentProvider(
            DestinationProvider::class.java,
            "org.aptura.test.documents"
        )
        provider.outputFile = destinationFile
        provider.createdUri = Uri.parse("content://org.aptura.test.documents/document/copied.mp4")
    }

    @Test
    fun copyIntoChosenSafFolder_copiesBytesAndKeepsSource() = runBlocking {
        val source = temporaryFolder.newFile("source.mp4")
        val bytes = byteArrayOf(0, 1, 2, 3, 4, 5)
        source.writeBytes(bytes)
        val destinationTree = Uri.parse("content://org.aptura.test.documents/tree/root")

        val result = MediaFileTransfer.copyIntoTree(
            context,
            listOf(Uri.fromFile(source).toString()),
            destinationTree
        )

        assertEquals(1, result.copied)
        assertTrue(result.failedUris.isEmpty())
        assertArrayEquals(bytes, destinationFile.readBytes())
        assertTrue("copying must not remove the source; cut deletes only after a successful copy", source.exists())
    }

    @Test
    fun copyReportsByteProgressAndFinishesAtOneHundredPercent() = runBlocking {
        val source = temporaryFolder.newFile("progress.mp4")
        source.writeBytes(ByteArray(300_000) { (it % 251).toByte() })
        val destinationTree = Uri.parse("content://org.aptura.test.documents/tree/root")
        val updates = mutableListOf<MediaTransferProgress>()

        val result = MediaFileTransfer.copyIntoTree(
            context,
            listOf(Uri.fromFile(source).toString()),
            destinationTree
        ) { updates += it }

        assertEquals(1, result.copied)
        assertTrue("the dialog needs at least a start and a finish update", updates.size >= 2)
        assertEquals(0L, updates.first().copiedBytes)
        val last = updates.last()
        assertEquals(1, last.completedFiles)
        assertEquals(1, last.totalFiles)
        assertEquals(source.length(), last.copiedBytes)
        assertEquals(source.length(), last.totalBytes)
        assertEquals(1f, last.fraction)
    }

    @Test
    fun resumedCopy_skipsCompletedSourceWithoutCreatingAnotherDestination() = runBlocking {
        val first = temporaryFolder.newFile("first.mp4").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        val second = temporaryFolder.newFile("second.mp4").also { it.writeBytes(byteArrayOf(4, 5, 6)) }
        val firstUri = Uri.fromFile(first).toString()
        val secondUri = Uri.fromFile(second).toString()
        val createdSources = mutableListOf<String>()

        val result = MediaFileTransfer.copyIntoTree(
            context,
            listOf(firstUri, secondUri),
            Uri.parse("content://org.aptura.test.documents/tree/root"),
            skipCopied = setOf(firstUri),
            onDocumentCreated = { source, _ -> createdSources += source }
        )

        assertEquals(listOf(firstUri, secondUri), result.copiedUris)
        assertEquals(listOf(secondUri), createdSources)
        assertArrayEquals(second.readBytes(), destinationFile.readBytes())
    }

    @Test
    fun measureSpace_reportsShortfallBeforeAnyBytesAreCopied() {
        val source = temporaryFolder.newFile("space.mp4")
        source.writeBytes(ByteArray(6))
        provider.availableBytes = 3L
        val destinationTree = Uri.parse("content://org.aptura.test.documents/tree/root")

        val space = MediaFileTransfer.measureSpace(
            context,
            listOf(Uri.fromFile(source).toString()),
            destinationTree
        )

        assertFalse(space.hasEnoughSpace)
        assertEquals(6L, space.requiredBytes)
        assertEquals(3L, space.availableBytes)
    }

    @Test
    fun measureSpace_allowsTheCopyWhenTheProviderReportsNoQuota() {
        val source = temporaryFolder.newFile("no-quota.mp4")
        source.writeBytes(ByteArray(4))
        provider.availableBytes = null
        val destinationTree = Uri.parse("content://org.aptura.test.documents/tree/root")

        val space = MediaFileTransfer.measureSpace(
            context,
            listOf(Uri.fromFile(source).toString()),
            destinationTree
        )

        assertTrue(space.hasEnoughSpace)
        assertEquals(4L, space.requiredBytes)
        assertEquals(null, space.availableBytes)
    }

    @Test
    fun cancellingMidCopyDeletesThePartialDestinationAndKeepsTheSource() = runTest {
        val source = temporaryFolder.newFile("cancel.mp4")
        val bytes = ByteArray(256 * 1024) { (it % 251).toByte() }
        source.writeBytes(bytes)
        val destinationTree = Uri.parse("content://org.aptura.test.documents/tree/root")

        val copyJob = launch {
            // The chunk loop yields, so the canceller below runs after the first chunk is written.
            MediaFileTransfer.copyIntoTree(
                context,
                listOf(Uri.fromFile(source).toString()),
                destinationTree
            )
        }
        launch {
            yield()
            copyJob.cancel()
        }
        copyJob.join()

        assertTrue("the partial destination document must be deleted", provider.deletedUris.isNotEmpty())
        assertFalse("the truncated copy must not stay on disk", destinationFile.exists())
        assertTrue("cancelling must keep the original", source.exists())
        assertArrayEquals(bytes, source.readBytes())
    }

    // --- DATA-06: a move deletes the original only once the copy is shown to be complete ---

    private val treeDestination = Uri.parse("content://org.aptura.test.documents/tree/root")

    @Test
    fun aProviderThatKeptFewerBytesThanWereWritten_failsTheCopyAndKeepsTheSource() = runBlocking {
        val source = temporaryFolder.newFile("source.mp4")
        source.writeBytes(ByteArray(6) { it.toByte() })
        provider.reportedSize = 5L // six bytes were written; the provider says it holds five

        val result = MediaFileTransfer.copyIntoTree(context, listOf(Uri.fromFile(source).toString()), treeDestination)

        assertEquals("a copy the provider cannot account for is not a copy", 0, result.copied)
        assertEquals(listOf(Uri.fromFile(source).toString()), result.failedUris)
        assertTrue("the incomplete destination must be removed", provider.deletedUris.isNotEmpty())
        assertTrue("the original is the only good copy and must stay", source.exists())
    }

    @Test
    fun aProviderThatReportsTheFullSize_stillCopies() = runBlocking {
        val source = temporaryFolder.newFile("source.mp4")
        source.writeBytes(ByteArray(6) { it.toByte() })
        provider.reportedSize = 6L

        val result = MediaFileTransfer.copyIntoTree(context, listOf(Uri.fromFile(source).toString()), treeDestination)

        assertEquals(1, result.copied)
        assertTrue(result.failedUris.isEmpty())
        assertTrue(provider.deletedUris.isEmpty())
    }

    @Test
    fun aSourceThatEndsEarly_failsTheCopyAndKeepsTheSource() = runBlocking {
        val sourceFile = temporaryFolder.newFile("short.mp4")
        sourceFile.writeBytes(ByteArray(3) { it.toByte() })
        val sourceProvider = Robolectric.setupContentProvider(SourceProvider::class.java, "org.aptura.test.source")
        sourceProvider.file = sourceFile
        sourceProvider.reportedSize = 6L // the reader says six bytes and hands over three, then reports the end
        val source = "content://org.aptura.test.source/video/clip.mp4"

        val result = MediaFileTransfer.copyIntoTree(context, listOf(source), treeDestination)

        assertEquals("a video read only in part must not count as copied", 0, result.copied)
        assertEquals(listOf(source), result.failedUris)
        assertTrue("the partial destination must be removed", provider.deletedUris.isNotEmpty())
    }

    @Test
    fun intoMediaStore_aVideoTheProviderCannotAccountFor_isNeverPublishedAndTheSourceStays() = runBlocking {
        val source = temporaryFolder.newFile("source.mp4")
        source.writeBytes(ByteArray(6) { it.toByte() })
        val mediaStore = Robolectric.setupContentProvider(MediaStoreDestinationProvider::class.java, "media")
        mediaStore.outputFile = temporaryFolder.newFile("stored.mp4")
        mediaStore.reportedSize = 5L

        val result = MediaFileTransfer.copyIntoMediaStore(
            context,
            listOf(Uri.fromFile(source).toString()),
            "/storage/emulated/0/Movies"
        )

        assertEquals(0, result.copied)
        assertEquals(1, result.failedUris.size)
        assertTrue("an incomplete video must not become visible to other apps", mediaStore.published.isEmpty())
        assertTrue("the incomplete video must be removed", mediaStore.deleted.isNotEmpty())
        assertTrue(source.exists())
    }

    @Test
    fun relativePathFor_formatsFolderKeysIntoRelativePaths() {
        assertEquals("Movies/", MediaFileTransfer.relativePathFor("/storage/emulated/0/Movies"))
        assertEquals("DCIM/Camera/", MediaFileTransfer.relativePathFor("/storage/emulated/0/DCIM/Camera"))
        assertEquals("Download/", MediaFileTransfer.relativePathFor("/storage/emulated/0/Download"))
        assertEquals("Movies/", MediaFileTransfer.relativePathFor("/storage/1234-5678/Movies"))
        assertEquals("Movies/", MediaFileTransfer.relativePathFor("Movies"))
        assertEquals("Movies/Action/", MediaFileTransfer.relativePathFor("Movies/Action"))
        assertEquals("", MediaFileTransfer.relativePathFor("/storage/emulated/0"))
        assertEquals("Movies/Clips/", MediaFileTransfer.relativePathFor("/storage/emulated/10/Movies/Clips"))
        assertEquals("", MediaFileTransfer.relativePathFor("/storage/emulated/10"))
    }

    @Test
    fun collectionUriFor_returnsExternalOrVolumeUri() {
        assertEquals(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaFileTransfer.collectionUriFor("/storage/emulated/0/Movies")
        )
        assertEquals(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaFileTransfer.collectionUriFor("Movies")
        )
    }

    @Test
    fun copy_withSafTreeUri_delegatesToTreeCopy() = runBlocking {
        val source = temporaryFolder.newFile("unified_tree_source.mp4")
        val bytes = byteArrayOf(10, 20, 30)
        source.writeBytes(bytes)
        val destinationTree = "content://org.aptura.test.documents/tree/root"

        val result = MediaFileTransfer.copy(
            context,
            listOf(Uri.fromFile(source).toString()),
            destinationTree
        )

        assertEquals(1, result.copied)
        assertTrue(result.failedUris.isEmpty())
        assertArrayEquals(bytes, destinationFile.readBytes())
    }

    @Test
    fun parentDocumentIdOf_identifiesParentInSubfolderAndRoot() {
        assertEquals("primary:Movies", MediaFileTransfer.parentDocumentIdOf("primary:Movies/clip.mp4"))
        assertEquals("primary:Movies/sub", MediaFileTransfer.parentDocumentIdOf("primary:Movies/sub/clip.mp4"))
        assertEquals("primary:", MediaFileTransfer.parentDocumentIdOf("primary:clip.mp4"))
    }

    @Test
    fun cancellingAfterSourceCopiedDoesNotDeleteVerifiedDestination() = runTest {
        val source = temporaryFolder.newFile("complete.mp4")
        val bytes = byteArrayOf(1, 2, 3)
        source.writeBytes(bytes)
        val destinationTree = Uri.parse("content://org.aptura.test.documents/tree/root")

        var cancelled = false
        val copyJob = launch {
            try {
                MediaFileTransfer.copyIntoTree(
                    context,
                    listOf(Uri.fromFile(source).toString()),
                    destinationTree,
                    onSourceCopied = { _, _ ->
                        throw kotlinx.coroutines.CancellationException("Job cancelled during journal step")
                    }
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                cancelled = true
            }
        }
        copyJob.join()

        assertTrue(cancelled)
        assertTrue("verified destination must stay on disk", destinationFile.exists())
        assertArrayEquals(bytes, destinationFile.readBytes())
    }

    // --- DATA-03 / DEC-016: long-transfer partial checkpointing and byte-offset resume ---

    @Test
    fun preemptedCopy_withRetainPartialOnCancel_flushesCheckpoint_truncatesTail_andResumesByteForByte() = runBlocking {
        val source = temporaryFolder.newFile("large_resume.mkv")
        val sourceBytes = ByteArray(320_000) { ((it * 31 + 7) % 251).toByte() }
        source.writeBytes(sourceBytes)
        val sourceUri = Uri.fromFile(source).toString()

        var checkpointedUri: Uri? = null
        var checkpointedBytes = 0L
        var checkpointedSourceSize = 0L

        val firstRun = launch {
            MediaFileTransfer.copyIntoTree(
                context = context,
                sourceUris = listOf(sourceUri),
                treeUri = treeDestination,
                retainPartialOnCancel = true,
                checkpointIntervalBytes = 64 * 1024L,
                onPartialCheckpoint = { _, destUri, verified, expectedSize ->
                    checkpointedUri = destUri
                    checkpointedBytes = verified
                    checkpointedSourceSize = expectedSize
                }
            )
        }
        while (checkpointedBytes < 128 * 1024L && firstRun.isActive) {
            yield()
        }
        firstRun.cancel()
        firstRun.join()

        assertTrue("preempted run must flush and retain partial file", destinationFile.exists())
        assertTrue("partial destination must not be deleted on preemption", provider.deletedUris.isEmpty())
        assertTrue(
            "checkpoint ($checkpointedBytes) must record partial progress before EOF",
            checkpointedBytes in (128 * 1024L) until sourceBytes.size.toLong()
        )
        assertEquals(1, provider.createCount)

        // Simulate un-checkpointed tail bytes written right before an abrupt OS kill.
        destinationFile.appendBytes(byteArrayOf(0x7F, 0x6E, 0x5D, 0x4C))
        assertEquals(checkpointedBytes + 4L, destinationFile.length())

        val resumeResult = MediaFileTransfer.copyIntoTree(
            context = context,
            sourceUris = listOf(sourceUri),
            treeUri = treeDestination,
            resumePartial = PartialDestination(
                sourceUri = sourceUri,
                destinationUri = checkNotNull(checkpointedUri),
                verifiedBytes = checkpointedBytes,
                expectedSourceSize = checkpointedSourceSize
            ),
            retainPartialOnCancel = true,
            checkpointIntervalBytes = 64 * 1024L
        )

        assertEquals("resumed run must finish the existing document without creating a duplicate", 1, provider.createCount)
        assertEquals(1, resumeResult.copied)
        assertTrue(resumeResult.failedUris.isEmpty())
        assertArrayEquals("resumed file must match original byte for byte", sourceBytes, destinationFile.readBytes())
    }

    @Test
    fun resumedCopy_whenPartialFileLostOrTruncated_deletesStalePartialAndCopiesFreshFromZero() = runBlocking {
        val source = temporaryFolder.newFile("fallback_source.mp4")
        val sourceBytes = ByteArray(150_000) { ((it * 17 + 3) % 253).toByte() }
        source.writeBytes(sourceBytes)
        val sourceUri = Uri.fromFile(source).toString()

        // Partial file on disk holds fewer bytes (10 KB) than the recorded checkpoint (64 KB).
        destinationFile.writeBytes(ByteArray(10_000))
        val discardedSources = mutableListOf<String>()

        val result = MediaFileTransfer.copyIntoTree(
            context = context,
            sourceUris = listOf(sourceUri),
            treeUri = treeDestination,
            resumePartial = PartialDestination(
                sourceUri = sourceUri,
                destinationUri = provider.createdUri,
                verifiedBytes = 64 * 1024L,
                expectedSourceSize = sourceBytes.size.toLong()
            ),
            onPartialDiscarded = { discardedSources += it }
        )

        assertEquals("corrupted/truncated partial must be deleted before fresh copy", listOf(provider.createdUri), provider.deletedUris)
        assertEquals(listOf(sourceUri), discardedSources)
        assertEquals(1, provider.createCount)
        assertEquals(1, result.copied)
        assertArrayEquals(sourceBytes, destinationFile.readBytes())
    }

    @Test
    fun intoMediaStore_preemptedPendingCopy_resumesExistingPendingRowAndPublishesOnce() = runBlocking {
        val source = temporaryFolder.newFile("mediastore_resume.mp4")
        val sourceBytes = ByteArray(260_000) { ((it * 13 + 11) % 241).toByte() }
        source.writeBytes(sourceBytes)
        val sourceUri = Uri.fromFile(source).toString()
        val mediaStore = Robolectric.setupContentProvider(MediaStoreDestinationProvider::class.java, "media")
        val storedFile = temporaryFolder.newFile("pending_stored.mp4")
        mediaStore.outputFile = storedFile

        var checkpointedUri: Uri? = null
        var checkpointedBytes = 0L

        val firstRun = launch {
            MediaFileTransfer.copyIntoMediaStore(
                context = context,
                sourceUris = listOf(sourceUri),
                folderPath = "/storage/emulated/0/Movies",
                retainPartialOnCancel = true,
                checkpointIntervalBytes = 64 * 1024L,
                onPartialCheckpoint = { _, destUri, verified, _ ->
                    checkpointedUri = destUri
                    checkpointedBytes = verified
                }
            )
        }
        while (checkpointedBytes < 64 * 1024L && firstRun.isActive) {
            yield()
        }
        firstRun.cancel()
        firstRun.join()

        assertTrue("incomplete pending video must not be published on preemption", mediaStore.published.isEmpty())
        assertTrue(mediaStore.deleted.isEmpty())
        assertEquals(1, mediaStore.insertCount)

        val result = MediaFileTransfer.copyIntoMediaStore(
            context = context,
            sourceUris = listOf(sourceUri),
            folderPath = "/storage/emulated/0/Movies",
            resumePartial = PartialDestination(
                sourceUri = sourceUri,
                destinationUri = checkNotNull(checkpointedUri),
                verifiedBytes = checkpointedBytes,
                expectedSourceSize = sourceBytes.size.toLong()
            ),
            retainPartialOnCancel = true,
            checkpointIntervalBytes = 64 * 1024L
        )

        assertEquals("must resume the existing IS_PENDING row without a second insert", 1, mediaStore.insertCount)
        assertEquals(1, result.copied)
        assertEquals(1, mediaStore.published.size)
        assertArrayEquals(sourceBytes, storedFile.readBytes())
    }
}
