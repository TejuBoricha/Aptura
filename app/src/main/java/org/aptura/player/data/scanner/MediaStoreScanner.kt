package org.aptura.player.data.scanner

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.aptura.player.data.database.MediaItemEntity

/**
 * High-performance MediaStore video scanner.
 * Queries Android's MediaStore.Video.Media content provider with minimal column projection
 * to achieve sub-second cold scans across thousands of items (NFR-PERF-005).
 */
class MediaStoreScanner(
    private val contentResolver: ContentResolver,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    companion object {
        /**
         * The columns read. The folder is identified by where it is (see [MediaFolderKey]): `RELATIVE_PATH` and
         * `VOLUME_NAME` from Android 10, the file path before it. The bucket name stays as the last resort.
         */
        fun projection(sdk: Int = Build.VERSION.SDK_INT): Array<String> = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.DISPLAY_NAME)
            add(MediaStore.Video.Media.TITLE)
            add(MediaStore.Video.Media.DURATION)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.MIME_TYPE)
            add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT)
            add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DATE_MODIFIED)
            add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            if (sdk >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
                add(MediaStore.MediaColumns.VOLUME_NAME)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Video.Media.DATA)
            }
        }.toTypedArray()
    }

    /**
     * Scans all video files available in MediaStore and maps them to MediaItemEntity.
     * Filters out files smaller than 1KB to prevent phantom/corrupt fragments.
     * Rows MediaStore has not yet probed (duration NULL/0) are INCLUDED with durationMs = 0 so
     * freshly recorded/downloaded videos appear immediately; MediaScanWorker probes their real
     * durations via MediaMetadataRetriever. Excluding them would hide videos until another app
     * happens to probe MediaStore (FR-LIB-004, P1-14 remainder).
     */
    suspend fun scanAllVideos(): List<MediaItemEntity> = withContext(ioDispatcher) {
        val items = mutableListOf<MediaItemEntity>()

        val uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"
        val pendingFilter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            " AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        } else ""
        val trashedFilter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            " AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
        } else ""
        val selection = "${MediaStore.Video.Media.SIZE} > 1024 " +
            "AND (${MediaStore.Video.Media.MIME_TYPE} IS NULL " +
            "OR ${MediaStore.Video.Media.MIME_TYPE} LIKE 'video/%' " +
            "OR ${MediaStore.Video.Media.MIME_TYPE} IN ('application/x-matroska', 'application/ogg', 'application/mp4', 'application/vnd.rn-realmedia'))" +
            pendingFilter + trashedFilter

        // A null cursor means MediaStore did not answer (the provider is not ready or died), which is not the same as
        // "there are no videos". Treating it as an empty library made the scan look like every file had vanished
        // (audit DATA-04), so it is a failed scan instead.
        val cursor: Cursor = contentResolver.query(
            uri,
            projection(),
            selection,
            null,
            sortOrder
        ) ?: throw MediaStoreUnavailableException()

        cursor.use { c ->
            val idCol = c.getColumnIndex(MediaStore.Video.Media._ID)
            val nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            val titleCol = c.getColumnIndex(MediaStore.Video.Media.TITLE)
            val durCol = c.getColumnIndex(MediaStore.Video.Media.DURATION)
            val sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE)
            val mimeCol = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
            val widthCol = c.getColumnIndex(MediaStore.Video.Media.WIDTH)
            val heightCol = c.getColumnIndex(MediaStore.Video.Media.HEIGHT)
            val dateAddCol = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
            val dateModCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
            val bucketCol = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val relativePathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val volumeCol = c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
            @Suppress("DEPRECATION")
            val dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA)

            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                val mediaStoreId = if (idCol >= 0) c.getLong(idCol) else 0L
                val displayName = if (nameCol >= 0 && !c.isNull(nameCol)) c.getString(nameCol) else "Video_$mediaStoreId"
                val title = if (titleCol >= 0 && !c.isNull(titleCol)) c.getString(titleCol) else displayName
                val duration = (if (durCol >= 0 && !c.isNull(durCol)) c.getLong(durCol) else 0L).coerceAtLeast(0L)
                val size = (if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L).coerceAtLeast(0L)
                val mimeType = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                val width = (if (widthCol >= 0 && !c.isNull(widthCol)) c.getInt(widthCol) else 0).coerceAtLeast(0)
                val height = (if (heightCol >= 0 && !c.isNull(heightCol)) c.getInt(heightCol) else 0).coerceAtLeast(0)
                val dateAdded = (if (dateAddCol >= 0 && !c.isNull(dateAddCol)) c.getLong(dateAddCol) else 0L).coerceAtLeast(0L)
                val dateModified = (if (dateModCol >= 0 && !c.isNull(dateModCol)) c.getLong(dateModCol) else 0L).coerceAtLeast(0L)
                val folder = MediaFolderKey.of(
                    volumeName = if (volumeCol >= 0 && !c.isNull(volumeCol)) c.getString(volumeCol) else null,
                    relativePath = if (relativePathCol >= 0 && !c.isNull(relativePathCol)) c.getString(relativePathCol) else null,
                    filePath = if (dataCol >= 0 && !c.isNull(dataCol)) c.getString(dataCol) else null,
                    bucketName = if (bucketCol >= 0 && !c.isNull(bucketCol)) c.getString(bucketCol) else null
                )

                val contentUri = ContentUris.withAppendedId(uri, mediaStoreId).toString()

                // Filter out non-video artifacts and 0-byte placeholders/corrupt fragments.
                // Duration = 0 is tolerated (un-probed row); the worker fills it in.
                if (size > 1024L) {
                    items.add(
                        MediaItemEntity(
                            mediaStoreId = mediaStoreId,
                            uri = contentUri,
                            title = title,
                            displayName = displayName,
                            durationMs = duration,
                            sizeBytes = size,
                            mimeType = mimeType,
                            width = width,
                            height = height,
                            frameRate = 0f,
                            dateAddedSec = dateAdded,
                            dateModifiedSec = dateModified,
                            folderPath = folder,
                            playbackPositionMs = 0L,
                            isCompleted = false,
                            lastPlayedTimestamp = 0L
                        )
                    )
                }
            }
        }

        items
    }
}
