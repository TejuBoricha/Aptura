package org.aptura.player.data.transfer

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.work.WorkInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.aptura.player.core.media.MediaFileTransfer
import org.aptura.player.core.media.MediaTransferJob
import org.aptura.player.core.media.VideoTransfers
import org.aptura.player.core.settings.PlayerSettingsStore

/** [VideoTransfers] with the journal as its memory and WorkManager as its engine. */
class DeviceVideoTransfers(
    private val context: Context,
    private val settings: PlayerSettingsStore
) : VideoTransfers {

    override suspend fun current(): MediaTransferJob? =
        withContext(Dispatchers.IO) { MediaTransferJournal.read(context) }

    override fun observe(jobId: String): Flow<VideoTransfers.Update> =
        MediaTransferScheduler.observe(context, jobId).map { infos ->
            val info = MediaTransferScheduler.pickActive(infos)
            val ended = infos.map { it.state }.filter(MediaTransferScheduler::isTerminal)
            val isActive = MediaTransferScheduler.isActive(info)
            VideoTransfers.Update(
                job = current(),
                isActive = isActive,
                // WorkManager preempted the run (for example its ten-minute window) or pruned it.
                wasInterrupted = !isActive && ended.all { it == WorkInfo.State.CANCELLED },
                progress = info?.progress?.let(MediaTransferWorker::progressFrom)
            )
        }

    override suspend fun start(job: MediaTransferJob): VideoTransfers.Start {
        keepTransferGrant(context, job.destination)
        return when (MediaTransferScheduler.start(context, job)) {
            MediaTransferScheduler.StartResult.Started -> VideoTransfers.Start.STARTED
            MediaTransferScheduler.StartResult.AlreadyRunning -> VideoTransfers.Start.ALREADY_RUNNING
            MediaTransferScheduler.StartResult.Unfinished -> VideoTransfers.Start.UNFINISHED
        }
    }

    override fun resume(jobId: String) = MediaTransferScheduler.resume(context, jobId)

    override fun cancel(jobId: String) = MediaTransferScheduler.cancel(context, jobId)

    override suspend fun clear(jobId: String) = withContext(Dispatchers.IO) {
        val existing = MediaTransferJournal.read(context)?.takeIf { it.id == jobId }
        if (existing != null && !existing.copyFinished) {
            existing.inProgressDestination?.let { partial ->
                MediaFileTransfer.deletePartial(context, partial.toUri())
            }
        }
        MediaTransferJournal.clearIf(context, jobId)
        if (existing != null) {
            // Unreadable settings: better to keep a permission too long than to take a library folder away.
            val libraryFolders = runCatching { settings.settingsFlow.first().persistedSafFolders }.getOrNull()
            if (libraryFolders != null) releaseTemporaryTransferGrant(context, existing.destination, libraryFolders)
        }
    }
}

/** Keeps access to a folder the person just picked, so that the copy can go on after the app was closed. */
private fun keepTransferGrant(context: Context, destinationUri: String) {
    if (!destinationUri.startsWith("content://")) return
    try {
        context.contentResolver.takePersistableUriPermission(
            destinationUri.toUri(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    } catch (_: SecurityException) {
        // Some providers grant access for this session only; the copy still works while it lasts.
    }
}

/**
 * Releases a temporary persistable SAF READ|WRITE grant acquired for a one-off copy/move destination once the
 * transfer finishes, unless that tree URI is one of the user's persisted library folders (audit DAT-10).
 */
internal fun releaseTemporaryTransferGrant(
    context: Context,
    destinationUri: String,
    persistedSafFolders: Set<String>
) {
    if (!destinationUri.startsWith("content://")) return
    if (destinationUri in persistedSafFolders) return
    try {
        context.contentResolver.releasePersistableUriPermission(
            destinationUri.toUri(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    } catch (_: SecurityException) {
    } catch (_: IllegalArgumentException) {
    }
}
