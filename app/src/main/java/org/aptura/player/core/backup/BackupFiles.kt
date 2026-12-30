package org.aptura.player.core.backup

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.settings.ApturaSettingsRepository

/** Backups in the files a person picks. Every function throws when the file or the backup in it is no good. */
class BackupFiles(
    private val context: Context,
    private val settings: ApturaSettingsRepository,
    private val database: ApturaDatabase
) {
    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        // Everything is read before the file is opened, so a failure here leaves an older backup as it was.
        val current = settings.settingsFlow.first()
        val videos = database.mediaItemDao().getAllVideosRaw()
        val bookmarks = database.bookmarkDao().getAllBookmarksRaw()
        val playlists = ApturaBackupCoordinator.playlistsOf(database)
        // "wt" empties the file first, so a longer old backup leaves no tail behind.
        val stream = context.contentResolver.openOutputStream(uri, "wt")
        ApturaBackupCoordinator.exportToStream(stream, current, videos, bookmarks, playlists)
    }

    /** Only reads and checks the file. Nothing changes until [restore]. */
    suspend fun read(uri: Uri): BackupFile = withContext(Dispatchers.IO) {
        ApturaBackupCoordinator.readBackup(context.contentResolver.openInputStream(uri))
    }

    suspend fun restore(backup: BackupFile): ApturaBackupCoordinator.RestoreSummary =
        ApturaBackupCoordinator.restore(backup, settings, database)
}
