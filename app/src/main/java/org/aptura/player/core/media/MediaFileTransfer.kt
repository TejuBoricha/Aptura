package org.aptura.player.core.media

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SyncFailedException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class MediaTransferResult(
    val copiedUris: List<String>,
    val failedUris: List<String>
) {
    val copied: Int get() = copiedUris.size
}

/** Live figures for the dock and the transfer dialog. [fraction] prefers bytes, then falls back to file count. */
data class MediaTransferProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val copiedBytes: Long,
    val totalBytes: Long,
    val currentName: String
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (copiedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            totalFiles > 0 -> (completedFiles.toFloat() / totalFiles).coerceIn(0f, 1f)
            else -> 0f
        }
}

/** What the destination says it can take. A null [availableBytes] means the provider did not report a quota. */
data class MediaTransferSpace(
    val requiredBytes: Long,
    val availableBytes: Long?
) {
    val hasEnoughSpace: Boolean get() = availableBytes == null || requiredBytes <= availableBytes
}

/**
 * A checkpointed partial destination document from an earlier preempted transfer run (audit DATA-03, DEC-016).
 * Resuming verifies that [destinationUri] still holds at least [verifiedBytes] on disk (truncating any un-checkpointed
 * tail bytes written before an abrupt kill) and that the source size matches [expectedSourceSize].
 */
data class PartialDestination(
    val sourceUri: String,
    val destinationUri: Uri,
    val verifiedBytes: Long,
    val expectedSourceSize: Long = 0L
)

/**
 * Copies media into a folder explicitly chosen through Android's Storage Access Framework.
 * The destination provider owns naming and storage permission decisions.
 *
 * The copy is cooperative: it reports byte progress and checks for cancellation between chunks. Direct callers remove
 * a partial destination on cancellation; journaled background transfers ([retainPartialOnCancel] = true) flush and
 * checkpoint verified byte offsets so multi-gigabyte copies across WorkManager's 10-minute execution slices resume
 * instead of restarting from zero (audit DATA-03, DEC-016). The source is never touched.
 */
object MediaFileTransfer {

    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val PROGRESS_INTERVAL_MS = 200L
    const val DEFAULT_CHECKPOINT_BYTES: Long = 4L * 1024L * 1024L

    suspend fun copyIntoTree(
        context: Context,
        sourceUris: List<String>,
        treeUri: Uri,
        skipCopied: Set<String> = emptySet(),
        resumePartial: PartialDestination? = null,
        retainPartialOnCancel: Boolean = false,
        checkpointIntervalBytes: Long = DEFAULT_CHECKPOINT_BYTES,
        onDocumentCreated: suspend (sourceUri: String, destinationUri: Uri) -> Unit = { _, _ -> },
        onPartialCheckpoint: suspend (
            sourceUri: String,
            destinationUri: Uri,
            verifiedBytes: Long,
            expectedSourceSize: Long
        ) -> Unit = { _, _, _, _ -> },
        onPartialDiscarded: suspend (sourceUri: String) -> Unit = {},
        onSourceCopied: suspend (sourceUri: String, destinationUri: Uri) -> Unit = { _, _ -> },
        onProgress: suspend (MediaTransferProgress) -> Unit = {}
    ): MediaTransferResult {
        val resolver = context.contentResolver
        val destinationId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: IllegalArgumentException) {
            return MediaTransferResult(copiedUris = emptyList(), failedUris = sourceUris)
        }
        val destination = DocumentsContract.buildDocumentUriUsingTree(treeUri, destinationId)
        val sources = sourceUris.distinct()
        val sizes = sources.associateWith { sourceSize(resolver, it.toUri()) }
        val totalBytes = sizes.values.sum()
        // A resumed job already has these at the destination. They count as copied so the caller can report and
        // (for a move) delete exactly the files that now exist, but they are never written a second time.
        val copied = sources.filter { it in skipCopied }.toMutableList()
        val failed = mutableListOf<String>()
        var copiedBytes = copied.sumOf { sizes[it] ?: 0L }
        var completed = copied.size
        var lastReportAt = 0L

        suspend fun notify(block: suspend () -> Unit) {
            try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Persistence/progress reporting is best-effort; it must never turn a completed copy into a failure.
            }
        }

        suspend fun report(currentName: String, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastReportAt < PROGRESS_INTERVAL_MS) return
            lastReportAt = now
            notify {
                onProgress(
                    MediaTransferProgress(
                        completedFiles = completed,
                        totalFiles = sources.size,
                        copiedBytes = copiedBytes,
                        totalBytes = totalBytes,
                        currentName = currentName
                    )
                )
            }
        }

        report(currentName = "", force = true)
        for (sourceString in sources.filterNot { it in skipCopied }) {
            coroutineContext.ensureActive()
            val source = sourceString.toUri()
            val expectedSize = sizes[sourceString] ?: 0L
            var created: Uri? = null
            var fileBytes = 0L
            try {
                val sourceDocumentId = try {
                    DocumentsContract.getDocumentId(source)
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (sourceDocumentId != null) {
                    val immediateParent = parentDocumentIdOf(sourceDocumentId)
                    if (sourceDocumentId == destinationId ||
                        (immediateParent != null && (immediateParent == destinationId || immediateParent.trimEnd(':') == destinationId.trimEnd(':')))
                    ) {
                        throw IOException("Choose a different destination folder.")
                    }
                }
                val name = displayName(resolver, source)
                val resumeCandidate = resumePartial?.takeIf {
                    it.sourceUri == sourceString && it.verifiedBytes > 0L
                }
                val resumedOutput = if (resumeCandidate != null) {
                    openResumedDestination(resolver, resumeCandidate, expectedSize)
                } else {
                    null
                }
                if (resumeCandidate != null && resumedOutput == null) {
                    deleteQuietly(resolver, resumeCandidate.destinationUri)
                    notify { onPartialDiscarded(sourceString) }
                }

                val targetUri: Uri
                val resumeOffset: Long
                val targetOutput: OutputStream
                if (resumedOutput != null && resumeCandidate != null) {
                    targetUri = resumeCandidate.destinationUri
                    created = targetUri
                    resumeOffset = resumeCandidate.verifiedBytes
                    fileBytes = resumeOffset
                    copiedBytes += resumeOffset
                    targetOutput = resumedOutput
                    report(name, force = true)
                } else {
                    val mimeType = resolver.getType(source) ?: mimeTypeFromName(name)
                    val createdUri = DocumentsContract.createDocument(resolver, destination, mimeType, name)
                        ?: throw IOException("The selected folder refused to create a file.")
                    targetUri = createdUri
                    created = createdUri
                    resumeOffset = 0L
                    // Journal the destination before writing, so a process death can recover or remove it.
                    notify { onDocumentCreated(sourceString, createdUri) }
                    targetOutput = resolver.openOutputStream(createdUri, "w")
                        ?: throw IOException("The selected folder could not be written.")
                }

                targetOutput.use { targetStream ->
                    val input = resolver.openInputStream(source)
                        ?: throw IOException("The source video could not be opened.")
                    input.use { sourceStream ->
                        streamRemainingBytes(
                            sourceStream = sourceStream,
                            targetStream = targetStream,
                            resumeOffset = resumeOffset,
                            checkpointIntervalBytes = checkpointIntervalBytes,
                            retainPartialOnCancel = retainPartialOnCancel,
                            onBytesWritten = { read ->
                                copiedBytes += read
                                fileBytes += read
                                report(name)
                            },
                            onCheckpoint = { verified ->
                                notify {
                                    onPartialCheckpoint(sourceString, targetUri, verified, expectedSize)
                                }
                            }
                        )
                    }
                }
                // A move deletes the original once this returns, so it must be shown complete first (audit DATA-06).
                verifyCopy(resolver, targetUri, written = fileBytes, expected = expectedSize)
                created = null
                copied += sourceString
                completed++
                notify { onSourceCopied(sourceString, targetUri) }
                report(name, force = true)
            } catch (cancel: CancellationException) {
                val activeTarget = created
                if (retainPartialOnCancel && activeTarget != null && fileBytes > 0L) {
                    withContext(NonCancellable) {
                        runCatching {
                            onPartialCheckpoint(sourceString, activeTarget, fileBytes, expectedSize)
                        }
                    }
                } else {
                    activeTarget?.let { deleteQuietly(resolver, it) }
                }
                throw cancel
            } catch (_: Exception) {
                created?.let { deleteQuietly(resolver, it) }
                copiedBytes = (copiedBytes - fileBytes).coerceAtLeast(0L)
                notify { onPartialDiscarded(sourceString) }
                failed += sourceString
                completed++
                report(source.lastPathSegment.orEmpty(), force = true)
            }
        }
        return MediaTransferResult(copied, failed)
    }

    /**
     * Unified entry point: copies media into either a SAF tree or a MediaStore folder path.
     */
    suspend fun copy(
        context: Context,
        sourceUris: List<String>,
        destination: String,
        skipCopied: Set<String> = emptySet(),
        resumePartial: PartialDestination? = null,
        retainPartialOnCancel: Boolean = false,
        checkpointIntervalBytes: Long = DEFAULT_CHECKPOINT_BYTES,
        onDocumentCreated: suspend (sourceUri: String, destinationUri: Uri) -> Unit = { _, _ -> },
        onPartialCheckpoint: suspend (
            sourceUri: String,
            destinationUri: Uri,
            verifiedBytes: Long,
            expectedSourceSize: Long
        ) -> Unit = { _, _, _, _ -> },
        onPartialDiscarded: suspend (sourceUri: String) -> Unit = {},
        onSourceCopied: suspend (sourceUri: String, destinationUri: Uri) -> Unit = { _, _ -> },
        onProgress: suspend (MediaTransferProgress) -> Unit = {}
    ): MediaTransferResult {
        val destinationUri = destination.toUri()
        return if (destination.startsWith("content://") && DocumentsContract.isTreeUri(destinationUri)) {
            copyIntoTree(
                context = context,
                sourceUris = sourceUris,
                treeUri = destinationUri,
                skipCopied = skipCopied,
                resumePartial = resumePartial,
                retainPartialOnCancel = retainPartialOnCancel,
                checkpointIntervalBytes = checkpointIntervalBytes,
                onDocumentCreated = onDocumentCreated,
                onPartialCheckpoint = onPartialCheckpoint,
                onPartialDiscarded = onPartialDiscarded,
                onSourceCopied = onSourceCopied,
                onProgress = onProgress
            )
        } else {
            copyIntoMediaStore(
                context = context,
                sourceUris = sourceUris,
                folderPath = destination,
                skipCopied = skipCopied,
                resumePartial = resumePartial,
                retainPartialOnCancel = retainPartialOnCancel,
                checkpointIntervalBytes = checkpointIntervalBytes,
                onDocumentCreated = onDocumentCreated,
                onPartialCheckpoint = onPartialCheckpoint,
                onPartialDiscarded = onPartialDiscarded,
                onSourceCopied = onSourceCopied,
                onProgress = onProgress
            )
        }
    }

    /**
     * Copies media into a MediaStore destination folder path using Scoped Storage ContentResolver insertion.
     */
    suspend fun copyIntoMediaStore(
        context: Context,
        sourceUris: List<String>,
        folderPath: String,
        skipCopied: Set<String> = emptySet(),
        resumePartial: PartialDestination? = null,
        retainPartialOnCancel: Boolean = false,
        checkpointIntervalBytes: Long = DEFAULT_CHECKPOINT_BYTES,
        onDocumentCreated: suspend (sourceUri: String, destinationUri: Uri) -> Unit = { _, _ -> },
        onPartialCheckpoint: suspend (
            sourceUri: String,
            destinationUri: Uri,
            verifiedBytes: Long,
            expectedSourceSize: Long
        ) -> Unit = { _, _, _, _ -> },
        onPartialDiscarded: suspend (sourceUri: String) -> Unit = {},
        onSourceCopied: suspend (sourceUri: String, destinationUri: Uri) -> Unit = { _, _ -> },
        onProgress: suspend (MediaTransferProgress) -> Unit = {}
    ): MediaTransferResult {
        val resolver = context.contentResolver
        val sources = sourceUris.distinct()
        val sizes = sources.associateWith { sourceSize(resolver, it.toUri()) }
        val totalBytes = sizes.values.sum()

        val copied = sources.filter { it in skipCopied }.toMutableList()
        val failed = mutableListOf<String>()
        var copiedBytes = copied.sumOf { sizes[it] ?: 0L }
        var completed = copied.size
        var lastReportAt = 0L

        suspend fun notify(block: suspend () -> Unit) {
            try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
        }

        suspend fun report(currentName: String, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastReportAt < PROGRESS_INTERVAL_MS) return
            lastReportAt = now
            notify {
                onProgress(
                    MediaTransferProgress(
                        completedFiles = completed,
                        totalFiles = sources.size,
                        copiedBytes = copiedBytes,
                        totalBytes = totalBytes,
                        currentName = currentName
                    )
                )
            }
        }

        val relativePath = relativePathFor(folderPath)
        val targetCollectionUri = collectionUriFor(folderPath)

        report(currentName = "", force = true)
        for (sourceString in sources.filterNot { it in skipCopied }) {
            coroutineContext.ensureActive()
            val source = sourceString.toUri()
            val expectedSize = sizes[sourceString] ?: 0L
            var created: Uri? = null
            var fileBytes = 0L
            try {
                val name = displayName(resolver, source)
                val resumeCandidate = resumePartial?.takeIf {
                    it.sourceUri == sourceString && it.verifiedBytes > 0L
                }
                val resumedOutput = if (resumeCandidate != null) {
                    openResumedDestination(resolver, resumeCandidate, expectedSize)
                } else {
                    null
                }
                if (resumeCandidate != null && resumedOutput == null) {
                    deleteQuietly(resolver, resumeCandidate.destinationUri)
                    notify { onPartialDiscarded(sourceString) }
                }

                val targetUri: Uri
                val resumeOffset: Long
                val targetOutput: OutputStream
                if (resumedOutput != null && resumeCandidate != null) {
                    targetUri = resumeCandidate.destinationUri
                    created = targetUri
                    resumeOffset = resumeCandidate.verifiedBytes
                    fileBytes = resumeOffset
                    copiedBytes += resumeOffset
                    targetOutput = resumedOutput
                    report(name, force = true)
                } else {
                    val mimeType = resolver.getType(source) ?: mimeTypeFromName(name)
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, name)
                        put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            if (relativePath.isNotBlank()) {
                                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                            }
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    val createdUri = resolver.insert(targetCollectionUri, values)
                        ?: throw IOException("The selected folder refused to create a file.")
                    targetUri = createdUri
                    created = createdUri
                    resumeOffset = 0L
                    notify { onDocumentCreated(sourceString, createdUri) }
                    targetOutput = resolver.openOutputStream(createdUri, "w")
                        ?: throw IOException("The selected folder could not be written.")
                }

                targetOutput.use { targetStream ->
                    val input = resolver.openInputStream(source)
                        ?: throw IOException("The source video could not be opened.")
                    input.use { sourceStream ->
                        streamRemainingBytes(
                            sourceStream = sourceStream,
                            targetStream = targetStream,
                            resumeOffset = resumeOffset,
                            checkpointIntervalBytes = checkpointIntervalBytes,
                            retainPartialOnCancel = retainPartialOnCancel,
                            onBytesWritten = { read ->
                                copiedBytes += read
                                fileBytes += read
                                report(name)
                            },
                            onCheckpoint = { verified ->
                                notify {
                                    onPartialCheckpoint(sourceString, targetUri, verified, expectedSize)
                                }
                            }
                        )
                    }
                }
                // Checked before the video is published, so an incomplete one never becomes visible to other apps.
                verifyCopy(resolver, targetUri, written = fileBytes, expected = expectedSize)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val publishValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(targetUri, publishValues, null, null)
                }

                created = null
                copied += sourceString
                completed++
                notify { onSourceCopied(sourceString, targetUri) }
                report(name, force = true)
            } catch (cancel: CancellationException) {
                val activeTarget = created
                if (retainPartialOnCancel && activeTarget != null && fileBytes > 0L) {
                    withContext(NonCancellable) {
                        runCatching {
                            onPartialCheckpoint(sourceString, activeTarget, fileBytes, expectedSize)
                        }
                    }
                } else {
                    activeTarget?.let { deleteQuietly(resolver, it) }
                }
                throw cancel
            } catch (_: Exception) {
                created?.let { deleteQuietly(resolver, it) }
                copiedBytes = (copiedBytes - fileBytes).coerceAtLeast(0L)
                notify { onPartialDiscarded(sourceString) }
                failed += sourceString
                completed++
                report(source.lastPathSegment.orEmpty(), force = true)
            }
        }
        return MediaTransferResult(copied, failed)
    }

    internal fun parentDocumentIdOf(documentId: String): String? {
        return if ('/' in documentId) {
            documentId.substringBeforeLast('/')
        } else if (':' in documentId) {
            documentId.substringBefore(':') + ":"
        } else {
            null
        }
    }

    internal fun relativePathFor(folderPath: String): String {
        val clean = folderPath.trim()
        val relative = when {
            clean.startsWith("/storage/") -> {
                val segments = clean.split('/').filter { it.isNotBlank() }
                if (segments.size >= 3 && segments[1] == "emulated" && segments[2].all { it.isDigit() }) {
                    segments.drop(3).joinToString("/")
                } else if (segments.size >= 3) {
                    segments.drop(2).joinToString("/")
                } else {
                    ""
                }
            }
            clean.startsWith("/") -> clean.trimStart('/')
            else -> clean
        }.trim('/')
        return if (relative.isEmpty()) "" else "$relative/"
    }

    internal fun collectionUriFor(folderPath: String): Uri {
        val clean = folderPath.trim()
        if (clean.startsWith("/storage/") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val segments = clean.split('/').filter { it.isNotBlank() }
            if (segments.size >= 2 && segments[1] != "emulated") {
                val volume = segments[1].lowercase()
                try {
                    return MediaStore.Video.Media.getContentUri(volume)
                } catch (_: Exception) {
                }
            }
        }
        return MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    /** Removes a document that a previous process created but did not finish writing. */
    fun deletePartial(context: Context, uri: Uri) {
        deleteQuietly(context.contentResolver, uri)
    }

    /**
     * Returns [PartialDestination.verifiedBytes] when [partial] still exists on disk with at least those bytes and the
     * source size has not changed; returns 0 when the partial document was lost, truncated, or invalidated.
     */
    fun verifiedPartialBytesOnDisk(context: Context, partial: PartialDestination): Long {
        if (partial.verifiedBytes <= 0L) return 0L
        val resolver = context.contentResolver
        val currentSourceBytes = sourceSize(resolver, partial.sourceUri.toUri())
        if (partial.expectedSourceSize > 0L && currentSourceBytes != partial.expectedSourceSize) {
            return 0L
        }
        if (currentSourceBytes > 0L && partial.verifiedBytes > currentSourceBytes) {
            return 0L
        }
        val destBytes = probeDestinationBytes(resolver, partial.destinationUri) ?: return 0L
        return if (destBytes >= partial.verifiedBytes) partial.verifiedBytes else 0L
    }

    /** Sum of the readable source sizes and the destination's advertised free space, if it reports one. */
    fun measureSpace(
        context: Context,
        sourceUris: List<String>,
        treeUri: Uri,
        alreadyAllocatedBytes: Long = 0L
    ): MediaTransferSpace =
        measureSpace(context, sourceUris, treeUri.toString(), alreadyAllocatedBytes)

    /**
     * Sum of the readable source sizes (minus [alreadyAllocatedBytes] already held by a verified resumable partial
     * document at the destination) and the destination's advertised free space, if it reports one.
     */
    fun measureSpace(
        context: Context,
        sourceUris: List<String>,
        destination: String,
        alreadyAllocatedBytes: Long = 0L
    ): MediaTransferSpace {
        val resolver = context.contentResolver
        val totalSourceBytes = sourceUris.distinct().sumOf { sourceSize(resolver, it.toUri()) }
        val required = (totalSourceBytes - alreadyAllocatedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
        val destinationUri = destination.toUri()
        if (destination.startsWith("content://") && DocumentsContract.isTreeUri(destinationUri)) {
            return MediaTransferSpace(required, availableBytes(resolver, destinationUri))
        }
        val path = destination.removePrefix("file://")
        val available = try {
            var candidate: File? = File(path)
            while (candidate != null && !candidate.exists()) {
                candidate = candidate.parentFile
            }
            candidate?.usableSpace
        } catch (_: Exception) {
            null
        }
        return MediaTransferSpace(required, available)
    }

    private suspend fun streamRemainingBytes(
        sourceStream: InputStream,
        targetStream: OutputStream,
        resumeOffset: Long,
        checkpointIntervalBytes: Long,
        retainPartialOnCancel: Boolean,
        onBytesWritten: suspend (Int) -> Unit,
        onCheckpoint: suspend (Long) -> Unit
    ) {
        var totalWritten = resumeOffset
        var lastCheckpointed = resumeOffset
        try {
            if (resumeOffset > 0L) {
                skipSourceBytes(sourceStream, resumeOffset)
            }
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                coroutineContext.ensureActive()
                val read = sourceStream.read(buffer)
                if (read < 0) break
                targetStream.write(buffer, 0, read)
                totalWritten += read
                onBytesWritten(read)
                if (checkpointIntervalBytes > 0L && totalWritten - lastCheckpointed >= checkpointIntervalBytes) {
                    flushToStorage(targetStream)
                    lastCheckpointed = totalWritten
                    onCheckpoint(totalWritten)
                }
                // Keeps cancellation responsive even when the whole copy runs on one dispatcher.
                yield()
            }
            flushToStorage(targetStream)
        } catch (cancel: CancellationException) {
            if (retainPartialOnCancel && totalWritten > 0L) {
                runCatching { flushToStorage(targetStream) }
            }
            throw cancel
        }
    }

    private suspend fun skipSourceBytes(sourceStream: InputStream, offset: Long) {
        if (offset <= 0L) return
        if (sourceStream is FileInputStream) {
            val seeked = try {
                val channel = sourceStream.channel
                if (channel.size() < offset) {
                    throw IOException("Source video shrank below the resumed offset.")
                }
                channel.position(offset)
                channel.position() == offset
            } catch (io: IOException) {
                if (io.message?.contains("shrank") == true) throw io
                false
            }
            if (seeked) return
        }
        var remaining = offset
        val scratch = ByteArray(COPY_BUFFER_BYTES)
        while (remaining > 0L) {
            coroutineContext.ensureActive()
            val skipped = sourceStream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val toRead = minOf(remaining, scratch.size.toLong()).toInt()
                val read = sourceStream.read(scratch, 0, toRead)
                if (read < 0) {
                    throw IOException("Source ended before reaching the resumed offset.")
                }
                remaining -= read
            }
            yield()
        }
    }

    private fun openResumedDestination(
        resolver: ContentResolver,
        partial: PartialDestination,
        currentSourceSize: Long
    ): OutputStream? {
        val targetOffset = partial.verifiedBytes
        if (targetOffset <= 0L) return null
        if (partial.expectedSourceSize > 0L && currentSourceSize != partial.expectedSourceSize) {
            return null
        }
        if (currentSourceSize > 0L && targetOffset > currentSourceSize) {
            return null
        }
        val rwDescriptor = try {
            resolver.openFileDescriptor(partial.destinationUri, "rw")
        } catch (_: Exception) {
            null
        }
        if (rwDescriptor != null) {
            val stream = ParcelFileDescriptor.AutoCloseOutputStream(rwDescriptor)
            return try {
                val channel = stream.channel
                val actualBytes = channel.size()
                if (actualBytes < targetOffset) {
                    stream.close()
                    null
                } else {
                    if (actualBytes > targetOffset) {
                        channel.truncate(targetOffset)
                    }
                    channel.position(targetOffset)
                    stream
                }
            } catch (_: Exception) {
                runCatching { stream.close() }
                null
            }
        }
        val reported = storedSize(resolver, partial.destinationUri)
        if (reported == targetOffset) {
            return try {
                resolver.openOutputStream(partial.destinationUri, "wa")
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun probeDestinationBytes(resolver: ContentResolver, uri: Uri): Long? {
        storedSize(resolver, uri)?.let { return it }
        return try {
            resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.statSize.takeIf { it >= 0L }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Free space is a property of the provider's root, not of the selected document. Roots are matched to the
     * tree by document-id prefix ("primary:Movies" belongs to root "primary"). Providers that do not expose a
     * quota, or whose root cannot be matched, return null: the copy is attempted and a write failure is reported
     * honestly, rather than blocking a transfer on a guess.
     */
    private fun availableBytes(resolver: ContentResolver, treeUri: Uri): Long? {
        val authority = treeUri.authority ?: return null
        val treeDocumentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val roots: List<Pair<String, Long>> = try {
            resolver.query(
                DocumentsContract.buildRootsUri(authority),
                arrayOf(
                    DocumentsContract.Root.COLUMN_ROOT_ID,
                    DocumentsContract.Root.COLUMN_AVAILABLE_BYTES
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Root.COLUMN_ROOT_ID)
                val availableIndex =
                    cursor.getColumnIndex(DocumentsContract.Root.COLUMN_AVAILABLE_BYTES)
                val result = mutableListOf<Pair<String, Long>>()
                if (idIndex >= 0 && availableIndex >= 0) {
                    while (cursor.moveToNext()) {
                        val rootId = cursor.getString(idIndex)
                        if (rootId != null && !cursor.isNull(availableIndex)) {
                            result += rootId to cursor.getLong(availableIndex)
                        }
                    }
                }
                result
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (roots.isEmpty()) return null

        val match = roots.firstOrNull { (rootId, _) -> treeDocumentId == rootId }
            ?: roots.firstOrNull { (rootId, _) ->
                treeDocumentId.startsWith("$rootId:") || treeDocumentId.startsWith("$rootId/")
            }
        return match?.second?.coerceAtLeast(0L)
    }

    private fun deleteQuietly(resolver: ContentResolver, uri: Uri) {
        try {
            val deleted = try {
                DocumentsContract.deleteDocument(resolver, uri)
            } catch (_: Exception) {
                false
            }
            if (!deleted) {
                resolver.delete(uri, null, null)
            }
        } catch (_: Exception) {
            // The copy failed; the provider owns any partial document it refuses to remove.
        }
    }

    private fun sourceSize(resolver: ContentResolver, uri: Uri): Long {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).length() }?.coerceAtLeast(0L) ?: 0L
        }
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    cursor.getLong(index).coerceAtLeast(0L)
                } else {
                    0L
                }
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Pushes what was written out to the destination's storage before its stream is closed. This is best effort: a
     * provider may hand out a pipe or a socket, which cannot be synced, and the size check in [verifyCopy] still runs.
     */
    private fun flushToStorage(stream: OutputStream) {
        stream.flush()
        val descriptor = (stream as? FileOutputStream)?.fd ?: return
        try {
            descriptor.sync()
        } catch (_: SyncFailedException) {
            // See above: not every destination can be synced.
        }
    }

    /**
     * Throws unless the copy at [destination] is shown to be complete, so the caller keeps the original (audit DATA-06).
     *
     * The end of the source stream does not prove the whole video was read, and a closed destination stream does not
     * prove the provider kept what it was given: a flaky USB or SD-card provider can do either without an error, and a
     * move deletes the original as soon as the copy is reported done.
     *
     * - [written] must equal [expected], the size the source reported before the copy, when it reported one.
     * - [written] must equal the size the destination reports now, when it reports one. A provider that leaves the
     *   size out is not failed for that; one that reports a different size is, even if the difference is a stale value,
     *   because keeping the original is the safe side.
     */
    private fun verifyCopy(resolver: ContentResolver, destination: Uri, written: Long, expected: Long) {
        if (written <= 0L || (expected > 0L && written != expected)) {
            throw IOException("Only part of the video could be read, so the original was kept.")
        }
        val stored = storedSize(resolver, destination)
        if (stored != null && stored != written) {
            throw IOException("The copy is incomplete, so the original was kept.")
        }
    }

    /** The size the provider says the document at [uri] has, or null when it does not say. */
    private fun storedSize(resolver: ContentResolver, uri: Uri): Long? = try {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index).takeIf { it >= 0L } else null
        }
    } catch (_: Exception) {
        null
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String {
        val cursor = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        } catch (_: Exception) {
            null
        }
        cursor?.use {
            val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && it.moveToFirst()) {
                it.getString(column)?.takeIf(String::isNotBlank)?.let { name -> return name }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank)
            ?: throw IOException("The source video has no usable file name.")
    }

    private fun mimeTypeFromName(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "3gp" -> "video/3gpp"
            else -> "video/*"
        }
    }
}
