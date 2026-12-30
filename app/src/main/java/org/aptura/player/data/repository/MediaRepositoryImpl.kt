package org.aptura.player.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.aptura.player.R
import org.aptura.player.core.media.ChapterExtractor
import org.aptura.player.core.platform.AppText
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.BookmarkDao
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemDao
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.database.toDomainBookmark
import org.aptura.player.data.database.toDomainMediaItem
import org.aptura.player.data.scanner.SafTreeScanner
import org.aptura.player.domain.model.Bookmark
import org.aptura.player.domain.model.Chapter
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.usecase.ResumeRules

/**
 * Concrete implementation of MediaRepository backed by Room MediaItemDao and BookmarkDao.
 * Enforces explicit IO dispatcher for database operations and reactive Flow streaming.
 */
class MediaRepositoryImpl(
    private val mediaItemDao: MediaItemDao,
    private val bookmarkDao: BookmarkDao? = null,
    private val context: Context? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val database: ApturaDatabase? = null
) : MediaRepository {

    companion object {
        const val EXTERNAL_FOLDER_PATH = "External"
    }

    constructor(
        mediaItemDao: MediaItemDao,
        ioDispatcher: CoroutineDispatcher
    ) : this(mediaItemDao, null, null, ioDispatcher, null)

    constructor(
        mediaItemDao: MediaItemDao,
        bookmarkDao: BookmarkDao?,
        ioDispatcher: CoroutineDispatcher
    ) : this(mediaItemDao, bookmarkDao, null, ioDispatcher, null)

    private suspend fun runAtomically(block: suspend () -> Unit) {
        val db = database
        if (db != null) db.withTransaction { block() } else block()
    }

    override fun getAllVideos(): Flow<List<DomainMediaItem>> {
        return mediaItemDao.getAllVideosSortedByDate()
            .map { list ->
                list.filter { it.folderPath != EXTERNAL_FOLDER_PATH }
                    .map { it.toDomainMediaItem() }
            }
            .flowOn(ioDispatcher)
    }

    override fun getVideosInFolder(folderPath: String): Flow<List<DomainMediaItem>> {
        return mediaItemDao.getVideosByFolder(folderPath)
            .map { list -> list.map { it.toDomainMediaItem() } }
            .flowOn(ioDispatcher)
    }

    override fun getAllFolders(): Flow<List<String>> {
        return mediaItemDao.getAllFolders()
            .map { folders -> folders.filter { it != EXTERNAL_FOLDER_PATH } }
            .flowOn(ioDispatcher)
    }

    override fun searchVideos(query: String): Flow<List<DomainMediaItem>> {
        return mediaItemDao.searchVideos(query)
            .map { list ->
                list.filter { it.folderPath != EXTERNAL_FOLDER_PATH }
                    .map { it.toDomainMediaItem() }
            }
            .flowOn(ioDispatcher)
    }

    override suspend fun getVideoByUri(uri: String): DomainMediaItem? = withContext(ioDispatcher) {
        mediaItemDao.getVideoByUri(uri)?.toDomainMediaItem()
    }

    override suspend fun savePlaybackPosition(
        uri: String,
        positionMs: Long,
        isCompleted: Boolean
    ): Unit = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val existing = mediaItemDao.getVideoByUri(uri)
        if (existing == null) {
            val title = extractTitleFromUri(uri)
            mediaItemDao.insertOrUpdate(
                MediaItemEntity(
                    mediaStoreId = SafTreeScanner.computeSyntheticId(uri),
                    uri = uri,
                    title = title,
                    displayName = title,
                    durationMs = 0L,
                    sizeBytes = 0L,
                    dateAddedSec = now / 1000L,
                    mimeType = "video/*",
                    folderPath = EXTERNAL_FOLDER_PATH,
                    playbackPositionMs = positionMs,
                    isCompleted = isCompleted,
                    lastPlayedTimestamp = now
                )
            )
        } else {
            // One rule for every writer (the screen, the background recorder, the end of a video): a position this near
            // the end is a finished video, however the last tick and the "ended" save happened to be ordered.
            val finished = isCompleted || ResumeRules.isFinished(positionMs, existing.durationMs)
            mediaItemDao.updatePlaybackPosition(uri, positionMs, finished, now)
        }
    }

    override suspend fun removeVideoFromLibrary(uri: String): Unit = withContext(ioDispatcher) {
        runAtomically {
            mediaItemDao.deleteByUri(uri)
            bookmarkDao?.deleteBookmarksForMedia(uri)
            database?.playlistDao()?.deleteItemsForMedia(uri)
        }
    }

    override suspend fun markVideoMissing(uri: String): Unit = withContext(ioDispatcher) {
        mediaItemDao.updateMissingStatusByUri(uri, true)
    }

    override suspend fun hideVideo(uri: String): Unit = withContext(ioDispatcher) {
        mediaItemDao.hideByUri(uri)
    }

    override suspend fun unhideVideo(uri: String): Unit = withContext(ioDispatcher) {
        val existing = mediaItemDao.getVideoByUri(uri) ?: return@withContext
        mediaItemDao.insertOrUpdate(existing.copy(isHidden = false))
    }

    override suspend fun setVideoFavorite(uri: String, isFavorite: Boolean): Unit = withContext(ioDispatcher) {
        mediaItemDao.setFavoriteByUri(uri, isFavorite)
    }

    override suspend fun restoreHiddenVideos(): Unit = withContext(ioDispatcher) {
        mediaItemDao.restoreAllHidden()
    }

    override fun getHiddenVideos(): Flow<List<DomainMediaItem>> =
        mediaItemDao.getHiddenVideos().map { list -> list.map { it.toDomainMediaItem() } }.flowOn(ioDispatcher)

    override fun getHiddenVideoCount(): Flow<Int> {
        return mediaItemDao.getHiddenCount().flowOn(ioDispatcher)
    }

    override suspend fun renameVideo(
        uri: String,
        newName: String,
        newUri: String?,
        newDisplayName: String?
    ): Unit = withContext(ioDispatcher) {
        val clean = newName.trim()
        if (clean.isBlank()) return@withContext

        val targetUri = newUri?.takeIf { it.isNotBlank() && it != uri } ?: uri
        val displayName = newDisplayName?.trim()?.takeIf { it.isNotBlank() }
        if (targetUri == uri && displayName == null) {
            // A title-only update must not replace the real file name (and its extension) in the index.
            mediaItemDao.updateCustomTitle(uri, clean)
            return@withContext
        }

        runAtomically {
            mediaItemDao.renameAndRemapUri(uri, targetUri, displayName ?: clean, clean)
            if (targetUri != uri) {
                // Bookmarks use the media URI as their foreign key; a SAF rename would otherwise orphan them.
                bookmarkDao?.remapMediaUri(uri, targetUri)
                database?.playlistDao()?.remapMediaUri(uri, targetUri)
            }
        }
    }

    override suspend fun getLibraryStatistics(): org.aptura.player.domain.repository.LibraryStatistics = withContext(ioDispatcher) {
        val raw = mediaItemDao.getAllVideosRaw()
        if (raw.any { it.folderPath == EXTERNAL_FOLDER_PATH }) {
            val libraryItems = raw.filter { !it.isHidden && it.folderPath != EXTERNAL_FOLDER_PATH }
            org.aptura.player.domain.repository.LibraryStatistics(
                totalVideos = libraryItems.size,
                totalDurationMs = libraryItems.sumOf { it.durationMs },
                totalSizeBytes = libraryItems.sumOf { it.sizeBytes }
            )
        } else {
            val count = mediaItemDao.getMediaItemCount()
            val duration = mediaItemDao.getTotalDurationMs() ?: 0L
            val size = mediaItemDao.getTotalSizeBytes() ?: 0L
            org.aptura.player.domain.repository.LibraryStatistics(
                totalVideos = count,
                totalDurationMs = duration,
                totalSizeBytes = size
            )
        }
    }

    override fun observeLibraryStatistics(): Flow<org.aptura.player.domain.repository.LibraryStatistics> =
        mediaItemDao.getAllVideosSortedByDate().map { raw ->
            val libraryItems = raw.filter { !it.isHidden && it.folderPath != EXTERNAL_FOLDER_PATH }
            org.aptura.player.domain.repository.LibraryStatistics(
                totalVideos = libraryItems.size,
                totalDurationMs = libraryItems.sumOf { it.durationMs },
                totalSizeBytes = libraryItems.sumOf { it.sizeBytes }
            )
        }.flowOn(ioDispatcher)

    override fun getBookmarks(mediaUri: String): Flow<List<Bookmark>> {
        return (bookmarkDao?.getBookmarksForMedia(mediaUri) ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .map { list -> list.map { it.toDomainBookmark() } }
            .flowOn(ioDispatcher)
    }

    override suspend fun addBookmark(mediaUri: String, timestampMs: Long, note: String): Long {
        return withContext(ioDispatcher) {
            bookmarkDao?.insertBookmark(
                BookmarkEntity(
                    mediaUri = mediaUri,
                    timestampMs = timestampMs,
                    note = note
                )
            ) ?: 0L
        }
    }

    override fun getMissingVideos(): Flow<List<DomainMediaItem>> {
        return mediaItemDao.getMissingVideos()
            .map { list ->
                list.filter { it.folderPath != EXTERNAL_FOLDER_PATH }
                    .map { it.toDomainMediaItem() }
            }
            .flowOn(ioDispatcher)
    }

    override suspend fun clearMissingVideos(): Unit = withContext(ioDispatcher) {
        runAtomically {
            mediaItemDao.getRemovableMissingUris(EXTERNAL_FOLDER_PATH).forEach { uri ->
                mediaItemDao.deleteByUri(uri)
                bookmarkDao?.deleteBookmarksForMedia(uri)
                database?.playlistDao()?.deleteItemsForMedia(uri)
            }
        }
    }

    override suspend fun removeVideosByUriPrefix(uriPrefix: String): Unit = withContext(ioDispatcher) {
        if (uriPrefix.isNotBlank()) {
            runAtomically {
                mediaItemDao.deleteByUriPrefix(uriPrefix)
                bookmarkDao?.deleteBookmarksByUriPrefix(uriPrefix)
                database?.playlistDao()?.deleteItemsByUriPrefix(uriPrefix)
            }
        }
    }

    override suspend fun deleteBookmark(id: Long) {
        withContext(ioDispatcher) {
            bookmarkDao?.deleteBookmarkById(id)
        }
    }

    override suspend fun updateBookmarkNote(id: Long, note: String) {
        withContext(ioDispatcher) {
            bookmarkDao?.updateBookmarkNote(id, note.trim())
        }
    }

    override suspend fun savePlaybackPreferences(
        uri: String,
        resizeMode: String,
        playbackSpeed: Float,
        decoderStrategy: Int?,
        audioDelayMs: Long,
        subtitleDelayMs: Long,
        audioDelayOverridden: Boolean,
        resizeModeOverridden: Boolean,
        speedOverridden: Boolean
    ): Unit = withContext(ioDispatcher) {
        val effectiveResizeMode = if (resizeModeOverridden) resizeMode else "FIT"
        val effectiveSpeed = if (speedOverridden) playbackSpeed else 1.0f
        val effectiveAudioDelay = if (audioDelayOverridden) audioDelayMs else 0L
        val existing = mediaItemDao.getVideoByUri(uri)
        if (existing == null) {
            val title = extractTitleFromUri(uri)
            mediaItemDao.insertOrUpdate(
                MediaItemEntity(
                    mediaStoreId = SafTreeScanner.computeSyntheticId(uri),
                    uri = uri,
                    title = title,
                    displayName = title,
                    durationMs = 0L,
                    sizeBytes = 0L,
                    dateAddedSec = System.currentTimeMillis() / 1000L,
                    mimeType = "video/*",
                    folderPath = EXTERNAL_FOLDER_PATH,
                    resizeMode = effectiveResizeMode,
                    resizeModeOverridden = resizeModeOverridden,
                    playbackSpeed = effectiveSpeed,
                    speedOverridden = speedOverridden,
                    decoderStrategy = decoderStrategy ?: 0,
                    decoderOverridden = decoderStrategy != null,
                    audioDelayMs = effectiveAudioDelay,
                    audioDelayOverridden = audioDelayOverridden,
                    subtitleDelayMs = subtitleDelayMs
                )
            )
        } else {
            mediaItemDao.updatePlaybackPreferences(
                uri = uri,
                resizeMode = effectiveResizeMode,
                resizeModeOverridden = resizeModeOverridden,
                playbackSpeed = effectiveSpeed,
                speedOverridden = speedOverridden,
                decoderStrategy = decoderStrategy ?: 0,
                decoderOverridden = decoderStrategy != null,
                audioDelayMs = effectiveAudioDelay,
                audioDelayOverridden = audioDelayOverridden,
                subtitleDelayMs = subtitleDelayMs
            )
        }
    }

    override suspend fun resetPlaybackPreferences(uri: String): Unit = withContext(ioDispatcher) {
        mediaItemDao.resetPlaybackPreferences(uri)
    }

    override suspend fun clearAllAudioDelayOverrides(): Unit = withContext(ioDispatcher) {
        mediaItemDao.clearAllAudioDelayOverrides()
    }

    override suspend fun clearAllPlaybackHistory(): Unit = withContext(ioDispatcher) {
        mediaItemDao.clearAllPlaybackHistory()
    }

    private fun extractTitleFromUri(uri: String): String = try {
        if (uri.startsWith("content://") && context != null) {
            val parsed = android.net.Uri.parse(uri)
            context.contentResolver.query(
                parsed,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIdx != -1 && cursor.moveToFirst()) {
                    val name = cursor.getString(nameIdx)
                    if (!name.isNullOrBlank() && !name.all { it.isDigit() }) return name
                }
            }
        }
        val decoded = java.net.URLDecoder.decode(uri, "UTF-8")
        val candidate = decoded.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/').substringAfterLast(':')
        if (candidate.isNotBlank() && !candidate.all { it.isDigit() }) {
            candidate
        } else {
            AppText.get(R.string.common_external_video)
        }
    } catch (_: Throwable) {
        AppText.get(R.string.common_external_video)
    }

    override suspend fun getChapters(uri: String): List<Chapter> = withContext(ioDispatcher) {
        val ctx = context ?: return@withContext emptyList()
        try {
            val parsedUri = Uri.parse(uri)
            ChapterExtractor.extractChapters(ctx, parsedUri)
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
