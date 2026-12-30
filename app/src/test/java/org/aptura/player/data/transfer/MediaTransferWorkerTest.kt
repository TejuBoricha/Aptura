package org.aptura.player.data.transfer

import org.aptura.player.core.media.MediaTransferFailure
import org.aptura.player.core.media.MediaTransferJob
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
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.aptura.player.core.media.MediaTransferProgress
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Drives [MediaTransferWorker] directly, the way WorkManager does after restoring a request. The journal is the
 * only state carried into the new process, so these tests assert what a resumed run is allowed to touch: remove the
 * recorded partial document, skip every completed source, and never delete an original.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaTransferWorkerTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var destinationFile: File
    private lateinit var provider: WorkerDestinationProvider

    class WorkerDestinationProvider : ContentProvider() {
        lateinit var outputFile: File
        lateinit var createdUri: Uri
        var availableBytes: Long? = null
        var createCount = 0
        val deletedUris = mutableListOf<Uri>()

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            if (uri == DocumentsContract.buildRootsUri(AUTHORITY)) {
                return MatrixCursor(
                    arrayOf(
                        DocumentsContract.Root.COLUMN_ROOT_ID,
                        DocumentsContract.Root.COLUMN_AVAILABLE_BYTES
                    )
                ).apply {
                    addRow(arrayOf<Any?>("root", availableBytes))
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

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "android:createDocument" -> {
                createCount++
                Bundle().apply { putParcelable("uri", createdUri) }
            }

            "android:deleteDocument" -> {
                extras?.getParcelable("uri", Uri::class.java)?.let { deletedUris += it }
                outputFile.delete()
                Bundle.EMPTY
            }

            else -> super.call(method, arg, extras)
        }

        companion object {
            const val AUTHORITY = "org.aptura.test.transfer"
        }
    }

    /** Source provider representing an external video document whose size is advertised via [OpenableColumns.SIZE]. */
    class ThrottledSourceProvider : ContentProvider() {
        lateinit var file: File

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf<Any?>("epic_4k_capture.mkv", file.length()))
        }

        override fun getType(uri: Uri) = "video/x-matroska"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

        companion object {
            const val AUTHORITY = "org.aptura.test.throttledsource"
        }
    }

    @Before
    fun setUp() {
        destinationFile = temporaryFolder.newFile("destination.mp4").also { it.writeBytes(byteArrayOf()) }
        provider = Robolectric.setupContentProvider(
            WorkerDestinationProvider::class.java,
            WorkerDestinationProvider.AUTHORITY
        )
        provider.outputFile = destinationFile
        provider.createdUri = Uri.parse("content://${WorkerDestinationProvider.AUTHORITY}/document/destination.mp4")
        MediaTransferJournal.clear(context)
    }

    @After
    fun tearDown() {
        MediaTransferJournal.clear(context)
    }

    private fun job(
        sources: List<String>,
        copied: List<String> = emptyList(),
        partial: String? = null,
        cancelled: Boolean = false,
        copyFinished: Boolean = false
    ) = MediaTransferJob(
        id = "job-1",
        sources = sources,
        destination = "content://${WorkerDestinationProvider.AUTHORITY}/tree/root",
        isMove = true,
        fromClipboard = false,
        copiedUris = copied,
        inProgressSource = sources.firstOrNull(),
        inProgressDestination = partial,
        copyFinished = copyFinished,
        cancelled = cancelled
    )

    private suspend fun run(job: MediaTransferJob): ListenableWorker.Result {
        MediaTransferJournal.write(context, job)
        return TestListenableWorkerBuilder<MediaTransferWorker>(context)
            .setInputData(workDataOf(MediaTransferWorker.KEY_JOB_ID to job.id))
            .build()
            .doWork()
    }

    @Test
    fun resume_removesThePartialDocument_andCopiesOnlyRemainingSources() = runBlocking {
        val first = temporaryFolder.newFile("first.mp4").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        val second = temporaryFolder.newFile("second.mp4").also { it.writeBytes(byteArrayOf(4, 5, 6, 7)) }
        val firstUri = Uri.fromFile(first).toString()
        val secondUri = Uri.fromFile(second).toString()
        val partial = "content://${WorkerDestinationProvider.AUTHORITY}/document/partial.mp4"
        val original = job(sources = listOf(firstUri, secondUri), copied = listOf(firstUri), partial = partial)

        val result = run(original)

        assertTrue("a completed transfer must report success", result is ListenableWorker.Result.Success)
        assertEquals("the half-written document from the previous process must be removed", listOf(Uri.parse(partial)), provider.deletedUris)
        assertArrayEquals("only the remaining source may be written", second.readBytes(), destinationFile.readBytes())
        assertEquals("the completed source must not be created a second time", 1, provider.createCount)
        assertTrue("the original is never touched by a move", first.exists() && second.exists())

        val journal = MediaTransferJournal.read(context)!!
        assertEquals(listOf(firstUri, secondUri), journal.copiedUris)
        assertTrue(journal.failedUris.isEmpty())
        assertTrue(journal.copyFinished)
        assertNull(journal.inProgressSource)
        assertNull(journal.inProgressDestination)
    }

    @Test
    fun resume_afterTheCopyPhase_doesNotWriteAgain() = runBlocking {
        val first = temporaryFolder.newFile("done.mp4").also { it.writeBytes(byteArrayOf(9, 9)) }
        val original = job(sources = listOf(Uri.fromFile(first).toString()), copyFinished = true)

        val result = run(original)

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(0, provider.createCount)
        assertTrue(provider.deletedUris.isEmpty())
        assertTrue(MediaTransferJournal.read(context)!!.copyFinished)
    }

    @Test
    fun noSpaceAtTheDestination_failsBeforeCreatingADocumentOrDeletingAnything() = runBlocking {
        val source = temporaryFolder.newFile("too-big.mp4").also { it.writeBytes(ByteArray(10)) }
        provider.availableBytes = 3L
        val original = job(sources = listOf(Uri.fromFile(source).toString()))

        val result = run(original)

        assertTrue(result is ListenableWorker.Result.Failure)
        assertEquals(0, provider.createCount)
        assertTrue(provider.deletedUris.isEmpty())
        assertTrue("the source must be intact", source.readBytes().size == 10)

        val journal = MediaTransferJournal.read(context)!!
        assertEquals(MediaTransferFailure.NOT_ENOUGH_SPACE, journal.failure)
        assertTrue(journal.copyFinished)
        assertEquals(10L, journal.requiredBytes)
        assertEquals(3L, journal.availableBytes)
    }

    @Test
    fun cancelledJournal_stopsWithoutTouchingTheDestinationOrASource() = runBlocking {
        val source = temporaryFolder.newFile("cancelled.mp4").also { it.writeBytes(byteArrayOf(1)) }
        val original = job(sources = listOf(Uri.fromFile(source).toString()), cancelled = true)

        val result = run(original)

        assertTrue(result is ListenableWorker.Result.Failure)
        assertEquals(0, provider.createCount)
        assertTrue(provider.deletedUris.isEmpty())
        assertTrue(MediaTransferJournal.read(context)!!.cancelled)
    }

    @Test
    fun progress_survivesTheWorkDataRoundTrip() {
        val progress = MediaTransferProgress(
            completedFiles = 2,
            totalFiles = 5,
            copiedBytes = 1_024L,
            totalBytes = 4_096L,
            currentName = "clip.mp4"
        )

        assertEquals(progress, MediaTransferWorker.progressFrom(progress.toWorkData()))
        assertNull(MediaTransferWorker.progressFrom(workDataOf()))
    }

    @Test
    fun throttledTransfer_preemptedMidFile_retainsPartialCheckpoint_andNextWorkerRunResumesToCompletion() = runBlocking {
        val sourceFile = temporaryFolder.newFile("epic_4k_capture.mkv")
        val sourceBytes = ByteArray(384 * 1024) { ((it * 29 + 5) % 251).toByte() }
        sourceFile.writeBytes(sourceBytes)

        val throttled = Robolectric.setupContentProvider(
            ThrottledSourceProvider::class.java,
            ThrottledSourceProvider.AUTHORITY
        )
        throttled.file = sourceFile

        val sourceUri = "content://${ThrottledSourceProvider.AUTHORITY}/video/epic_4k_capture.mkv"
        val initialJob = MediaTransferJob(
            id = "job-long-1",
            sources = listOf(sourceUri),
            destination = "content://${WorkerDestinationProvider.AUTHORITY}/tree/root",
            isMove = false,
            fromClipboard = false
        )
        MediaTransferJournal.write(context, initialJob)

        val firstWorker = TestListenableWorkerBuilder<MediaTransferWorker>(context)
            .setInputData(
                workDataOf(
                    MediaTransferWorker.KEY_JOB_ID to initialJob.id,
                    MediaTransferWorker.KEY_CHECKPOINT_BYTES to (64L * 1024L)
                )
            )
            .build()
        val reachedMidFile = CompletableDeferred<Long>()
        val holdUntilPreempted = CompletableDeferred<Unit>()
        firstWorker.onCheckpointForTesting = { verifiedBytes ->
            if (verifiedBytes >= 128L * 1024L && reachedMidFile.complete(verifiedBytes)) {
                holdUntilPreempted.await()
            }
        }

        val firstAttempt = launch {
            runCatching { firstWorker.doWork() }
        }
        reachedMidFile.await()
        firstAttempt.cancel()
        firstAttempt.join()

        val midJournal = checkNotNull(MediaTransferJournal.read(context))
        assertTrue(
            "journal must record mid-file checkpoint (${midJournal.inProgressBytes} bytes)",
            midJournal.inProgressBytes in (128L * 1024L) until sourceBytes.size.toLong()
        )
        assertEquals(sourceUri, midJournal.inProgressSource)
        assertEquals(provider.createdUri.toString(), midJournal.inProgressDestination)
        assertTrue("partial destination must be kept across WorkManager preemption", provider.deletedUris.isEmpty())
        assertEquals(1, provider.createCount)

        // Simulate tight SD-card quota: free space now holds only the remaining uncopied bytes (+ 4 KB headroom),
        // which is smaller than the full 384 KB video and would fail if measureSpace did not credit the partial file.
        provider.availableBytes = sourceBytes.size.toLong() - midJournal.inProgressBytes + 4_096L

        val secondResult = TestListenableWorkerBuilder<MediaTransferWorker>(context)
            .setInputData(
                workDataOf(
                    MediaTransferWorker.KEY_JOB_ID to initialJob.id,
                    MediaTransferWorker.KEY_CHECKPOINT_BYTES to (64L * 1024L)
                )
            )
            .build()
            .doWork()

        assertTrue("resumed worker run must succeed", secondResult is ListenableWorker.Result.Success)
        assertEquals("resumed worker must reuse the partial document, not create a second file", 1, provider.createCount)
        assertTrue(provider.deletedUris.isEmpty())
        assertArrayEquals("completed copy must match source byte for byte", sourceBytes, destinationFile.readBytes())

        val finishedJournal = checkNotNull(MediaTransferJournal.read(context))
        assertTrue(finishedJournal.copyFinished)
        assertEquals(listOf(sourceUri), finishedJournal.copiedUris)
        assertNull(finishedJournal.inProgressSource)
        assertNull(finishedJournal.inProgressDestination)
        assertEquals(0L, finishedJournal.inProgressBytes)
    }

    @Test
    fun cancelledJournal_withCheckpointedPartialDocument_deletesPartialFileAndClearsCheckpoint() = runBlocking {
        val source = temporaryFolder.newFile("cancelled_partial.mp4").also { it.writeBytes(ByteArray(128 * 1024)) }
        destinationFile.writeBytes(ByteArray(64 * 1024))
        val cancelledWithPartial = MediaTransferJob(
            id = "job-cancel-partial",
            sources = listOf(Uri.fromFile(source).toString()),
            destination = "content://${WorkerDestinationProvider.AUTHORITY}/tree/root",
            isMove = false,
            fromClipboard = false,
            inProgressSource = Uri.fromFile(source).toString(),
            inProgressDestination = provider.createdUri.toString(),
            inProgressBytes = 64L * 1024L,
            inProgressSourceSize = 128L * 1024L,
            cancelled = true
        )

        val result = run(cancelledWithPartial)

        assertTrue(result is ListenableWorker.Result.Failure)
        assertEquals(listOf(provider.createdUri), provider.deletedUris)
        val cleaned = checkNotNull(MediaTransferJournal.read(context))
        assertTrue(cleaned.cancelled)
        assertNull(cleaned.inProgressDestination)
        assertEquals(0L, cleaned.inProgressBytes)
    }
}
