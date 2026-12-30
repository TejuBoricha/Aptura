package org.aptura.player

import android.content.Context
import org.aptura.player.core.backup.BackupFiles
import org.aptura.player.core.media.VideoTransfers
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.repository.MediaRepositoryImpl
import org.aptura.player.data.repository.PlaylistRepositoryImpl
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.data.transfer.DeviceVideoTransfers
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.repository.PlaylistRepository

/**
 * The one place where the screens' data sources are put together, so that a screen gets what it needs handed to it and
 * no file in `ui/` has to know what is behind it (launch audit IMP-18). Small enough to need no library for it.
 */
internal class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settings by lazy { ApturaSettingsRepository(appContext) }
    val media: MediaRepository by lazy {
        MediaRepositoryImpl(database.mediaItemDao(), database.bookmarkDao(), appContext, database = database)
    }
    val playlists: PlaylistRepository by lazy { PlaylistRepositoryImpl(database.playlistDao(), database.mediaItemDao()) }
    val transfers: VideoTransfers by lazy { DeviceVideoTransfers(appContext, settings) }
    val backups by lazy { BackupFiles(appContext, settings, database) }

    private val database by lazy { ApturaDatabase.getInstance(appContext) }
}
