package org.aptura.player.core.backup

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.BookmarkDao
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.database.PlaylistDao
import org.aptura.player.data.database.PlaylistEntity
import org.aptura.player.data.scanner.SavedVideoMatcher
import org.aptura.player.data.scanner.hasUserData
import org.aptura.player.data.scanner.isPendingRestore
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages local, offline Storage Access Framework (SAF) JSON backups and restores (FEAT-05).
 * Encapsulates serialization of user settings, playback history, per-video preferences, bookmarks and playlists.
 * Zero network, local offline only (DEC-012, DEC-011).
 */
object ApturaBackupCoordinator {

    /** Version 2 added each video's size and length, which tell it apart from another video with the same URI. */
    const val BACKUP_VERSION = 2
    const val BACKUP_FORMAT = "aptura_backup"

    fun defaultBackupFileName(date: Date = Date()): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return "aptura-backup-${formatter.format(date)}.json"
    }

    suspend fun createBackupJson(
        settings: ApturaSettings,
        mediaItems: List<MediaItemEntity>,
        bookmarks: List<BookmarkEntity>,
        playlists: List<SavedPlaylist> = emptyList()
    ): String = withContext(Dispatchers.Default) {
        val root = JSONObject()
        root.put("format", BACKUP_FORMAT)
        root.put("version", BACKUP_VERSION)
        root.put("exportedAt", System.currentTimeMillis())

        // 1. Settings
        val settingsObj = JSONObject().apply {
            put("themeMode", settings.themeMode.name)
            put("accentColor", settings.accentColor.name)
            put("trueBlack", settings.trueBlack)
            put("defaultPlaybackSpeed", settings.defaultPlaybackSpeed.toDouble())
            put("defaultResizeMode", settings.defaultResizeMode)
            put("seekDeltaSeconds", settings.seekDeltaSeconds)
            put("backgroundAudioEnabled", settings.backgroundAudioEnabled)
            put("autoAdvanceCountdownSeconds", settings.autoAdvanceCountdownSeconds)
            put("subtitleFontSizeSp", settings.subtitleFontSizeSp)
            put("subtitleTextColorHex", settings.subtitleTextColorHex)
            put("subtitleBackgroundEnabled", settings.subtitleBackgroundEnabled)
            put("subtitleBackgroundOpacityPercent", settings.subtitleBackgroundOpacityPercent)
            put("subtitleBottomOffsetPercent", settings.subtitleBottomOffsetPercent)
            put("subtitleUseSystemStyle", settings.subtitleUseSystemStyle)
            settings.subtitleEncoding?.let { put("subtitleEncoding", it) }
            put("defaultDecoderStrategy", settings.defaultDecoderStrategy)
            put("defaultAudioDelayMs", settings.defaultAudioDelayMs)
            put("libraryLayout", settings.libraryLayout.name)
            put("libraryDensity", settings.libraryDensity.name)
            put("libraryDetail", settings.libraryDetail.name)
            put("folderLayout", settings.folderLayout.name)
            settings.librarySortName?.let { put("librarySortName", it) }
            put("isPrivateMode", settings.isPrivateMode)
            put("swapSwipeGestures", settings.swapSwipeGestures)
            put("volumeGestureEnabled", settings.volumeGestureEnabled)
            put("brightnessGestureEnabled", settings.brightnessGestureEnabled)
            put("swipeToSeekEnabled", settings.swipeToSeekEnabled)
            put("doubleTapToSeekEnabled", settings.doubleTapToSeekEnabled)
            put("holdFor2xSpeedEnabled", settings.holdFor2xSpeedEnabled)
            put("holdToUnlockEnabled", settings.holdToUnlockEnabled)
            put("matchVideoOrientation", settings.matchVideoOrientation)
            put("skipSilenceEnabled", settings.skipSilenceEnabled)
            put("playMode", settings.playMode.name)
            put("audioEffects", JSONObject().apply {
                val effects = settings.audioEffects
                put("enabled", effects.enabled)
                put("preset", effects.preset.name)
                put("bandLevelsMb", JSONArray(effects.bandLevelsMb))
                put("bassBoostPercent", effects.bassBoostPercent)
                put("virtualizerPercent", effects.virtualizerPercent)
                put("loudnessBoostPercent", effects.loudnessBoostPercent)
            })
            val safArray = JSONArray()
            settings.persistedSafFolders.forEach { safArray.put(it) }
            put("persistedSafFolders", safArray)
        }
        root.put("settings", settingsObj)

        // 2. Media Items (playback progress, per-video settings)
        val referredUris = bookmarks.mapTo(HashSet()) { it.mediaUri }
        playlists.forEach { referredUris += it.uris }
        val itemsArray = JSONArray()
        mediaItems.forEach { item ->
            // Only videos with something to restore. One with only bookmarks, or in a playlist, counts: without its name
            // and size here, those could not be given to the right file on another phone.
            if (item.hasUserData() || item.uri in referredUris) {
                val itemObj = JSONObject().apply {
                    put("uri", item.uri)
                    put("title", item.title)
                    put("displayName", item.displayName)
                    put("sizeBytes", item.sizeBytes)
                    put("durationMs", item.durationMs)
                    put("playbackPositionMs", item.playbackPositionMs)
                    put("isCompleted", item.isCompleted)
                    put("lastPlayedTimestamp", item.lastPlayedTimestamp)
                    put("resizeMode", item.resizeMode)
                    put("resizeModeOverridden", item.resizeModeOverridden)
                    put("playbackSpeed", item.playbackSpeed.toDouble())
                    put("speedOverridden", item.speedOverridden)
                    put("decoderStrategy", item.decoderStrategy)
                    put("decoderOverridden", item.decoderOverridden)
                    put("audioDelayMs", item.audioDelayMs)
                    put("audioDelayOverridden", item.audioDelayOverridden)
                    put("subtitleDelayMs", item.subtitleDelayMs)
                    item.customTitle?.let { put("customTitle", it) }
                    put("isHidden", item.isHidden)
                    put("isFavorite", item.isFavorite)
                }
                itemsArray.put(itemObj)
            }
        }
        root.put("mediaItems", itemsArray)

        // 3. Bookmarks
        val bookmarksArray = JSONArray()
        bookmarks.forEach { bm ->
            val bmObj = JSONObject().apply {
                put("mediaUri", bm.mediaUri)
                put("timestampMs", bm.timestampMs)
                put("note", bm.note)
                put("createdAtSec", bm.createdAtSec)
            }
            bookmarksArray.put(bmObj)
        }
        root.put("bookmarks", bookmarksArray)

        // 4. Playlists. Older versions of the app skip them.
        val playlistsArray = JSONArray()
        playlists.forEach { playlist ->
            playlistsArray.put(
                JSONObject()
                    .put("name", playlist.name)
                    .put("createdAtSec", playlist.createdAtSec)
                    .put("videos", JSONArray(playlist.uris))
            )
        }
        root.put("playlists", playlistsArray)

        root.toString(2)
    }

    /** The playlists as a backup keeps them. */
    suspend fun playlistsOf(database: ApturaDatabase): List<SavedPlaylist> = withContext(Dispatchers.IO) {
        database.withTransaction {
            val items = database.playlistDao().getAllItems().groupBy { it.playlistId }
            database.playlistDao().getAllPlaylists().map { playlist ->
                SavedPlaylist(playlist.name, playlist.createdAtSec, items[playlist.id].orEmpty().map { it.mediaUri })
            }
        }
    }

    /** Writes a backup. A null [outputStream] is what a file app returns when it cannot open the file: a failure. */
    suspend fun exportToStream(
        outputStream: OutputStream?,
        settings: ApturaSettings,
        mediaItems: List<MediaItemEntity>,
        bookmarks: List<BookmarkEntity>,
        playlists: List<SavedPlaylist> = emptyList()
    ) = withContext(Dispatchers.IO) {
        val stream = outputStream ?: throw IOException("The backup file could not be opened")
        stream.use {
            val json = createBackupJson(settings, mediaItems, bookmarks, playlists)
            it.write(json.toByteArray(Charsets.UTF_8))
            it.flush()
        }
    }

    /** Reads and checks a backup without changing anything, so the person can confirm before it is applied. */
    suspend fun readBackup(inputStream: InputStream?): BackupFile = withContext(Dispatchers.IO) {
        val stream = inputStream ?: throw IOException("The backup file could not be opened")
        stream.use { BackupFile.read(it) }
    }

    data class RestoreSummary(
        /** Every video of the backup, those in [videosWaiting] included. */
        val videosRestored: Int,
        val bookmarksRestored: Int,
        val settingsRestored: Boolean,
        /** Videos whose file is not on this phone yet. Their data is kept and attached when a scan finds the file. */
        val videosWaiting: Int = 0,
        /** Bookmarks of a video the backup does not describe, so nothing says which file they belong to. */
        val bookmarksSkipped: Int = 0
    )

    suspend fun restoreFromStream(
        inputStream: InputStream?,
        settingsRepo: ApturaSettingsRepository,
        database: ApturaDatabase
    ): RestoreSummary = restore(readBackup(inputStream), settingsRepo, database)

    /** Applies [backup] completely or, if anything fails, not at all (launch audit LB-03). */
    suspend fun restore(
        backup: BackupFile,
        settingsRepo: ApturaSettingsRepository,
        database: ApturaDatabase
    ): RestoreSummary = withContext(Dispatchers.IO) {
        val settings = backup.settingsOnto(settingsRepo.settingsFlow.first())
        database.withTransaction {
            val library = database.mediaItemDao().getAllVideosRaw()
            val matches = SavedVideoMatcher(library.filterNot { it.isPendingRestore })
                .match(backup.videos.map { it.identity })

            restoreVideos(backup, library, matches, database)
            val uris = BackupUris(backup, library, matches)
            val bookmarksRestored = restoreBookmarks(backup, uris, database.bookmarkDao())
            restorePlaylists(backup, uris, database.playlistDao())

            // Last, and one single write: if it fails, the transaction undoes the videos and bookmarks too.
            settings?.let { settingsRepo.restoreFromBackup(it) }

            RestoreSummary(
                videosRestored = backup.videoCount,
                bookmarksRestored = bookmarksRestored,
                settingsRestored = settings != null,
                videosWaiting = backup.videoCount - matches.size,
                bookmarksSkipped = backup.bookmarkCount - bookmarksRestored
            )
        }
    }

    private suspend fun restoreVideos(
        backup: BackupFile,
        library: List<MediaItemEntity>,
        matches: Map<String, MediaItemEntity>,
        database: ApturaDatabase
    ) {
        val waiting = library.filter { it.isPendingRestore }.associateBy { it.uri }
        val restored = backup.videos.map { video ->
            val waitingUri = video.identity.uri
            val file = matches[waitingUri]
            if (file != null && waitingUri in waiting) {
                // An earlier restore left this video waiting, and its file is here now.
                database.mediaItemDao().deleteByUri(waitingUri)
                database.bookmarkDao().remapMediaUri(waitingUri, file.uri)
                database.playlistDao().remapMediaUri(waitingUri, file.uri)
            }
            video.restoreOnto(file ?: waiting[waitingUri] ?: video.identity)
        }
        database.mediaItemDao().insertOrUpdateAll(restored)
    }

    /** Which video of this library each URI of the backup stands for. */
    private class BackupUris(backup: BackupFile, library: List<MediaItemEntity>, matches: Map<String, MediaItemEntity>) {
        private val libraryUris = library.mapTo(HashSet()) { it.uri }
        private val restoredUris = backup.videos.associate { video ->
            video.backupUri to (matches[video.identity.uri]?.uri ?: video.identity.uri)
        }

        // Older backups leave out videos that only had bookmarks. Their URI can be trusted only when the backup's other
        // videos show that it was written on this phone, with this media index.
        private val known = backup.videos.filter { it.backupUri in libraryUris }
        private val isFromThisLibrary = known.isNotEmpty() && known.all { restoredUris[it.backupUri] == it.backupUri }

        /** Null when nothing says which file it was. */
        operator fun get(backupUri: String): String? = restoredUris[backupUri]
            ?: backupUri.takeIf { it in libraryUris && (isFromThisLibrary || !it.startsWith(MEDIA_STORE)) }
    }

    /** A playlist that already exists by name gets the videos it does not have; restoring twice changes nothing. */
    private suspend fun restorePlaylists(backup: BackupFile, uris: BackupUris, dao: PlaylistDao) {
        for (saved in backup.playlists) {
            val videos = saved.uris.mapNotNull { uris[it] }
            val existing = dao.getAllPlaylists().firstOrNull { it.name == saved.name }
            val id = existing?.id ?: dao.insertPlaylist(PlaylistEntity(name = saved.name, createdAtSec = saved.createdAtSec))
            dao.append(id, videos)
        }
    }

    /** Returns how many of the backup's bookmarks are now in the library, those that already were included. */
    private suspend fun restoreBookmarks(
        backup: BackupFile,
        uris: BackupUris,
        dao: BookmarkDao
    ): Int {
        val existing = dao.getAllBookmarksRaw().mapTo(HashSet()) { Triple(it.mediaUri, it.timestampMs, it.note) }
        var restored = 0
        for (bookmark in backup.bookmarks) {
            val uri = uris[bookmark.mediaUri] ?: continue
            if (existing.add(Triple(uri, bookmark.timestampMs, bookmark.note))) {
                dao.insertBookmark(bookmark.copy(mediaUri = uri))
            }
            restored++
        }
        return restored
    }

    private const val MEDIA_STORE = "content://media/"
}
