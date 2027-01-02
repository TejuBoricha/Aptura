package org.aptura.player.data.scanner

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Locale
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.platform.PermissionHelper
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.settings.ApturaSettingsRepository

/**
 * Background worker for local media library ingest using WorkManager.
 * Ingests MediaStore videos and persisted SAF document trees, applying FileReconciliationEngine
 * to preserve user progress, bookmarks, and detect moved/renamed/unmounted files (FR-LIB-004, FR-LIB-018, FR-LIB-021).
 */
class MediaScanWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    internal data class SafDedupeKey(
        val physicalFolder: String,
        val sizeBytes: Long,
        val lowerDisplayName: String
    )

    companion object {
        const val TAG_ONE_TIME_SCAN = "aptura_media_scan_one_time"
        const val TAG_PERIODIC_SCAN = "aptura_media_scan_periodic"
        private const val BATCH_SIZE = 250
        private const val MAX_UNAVAILABLE_RETRIES = 3
        private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

        /**
         * Resolves the canonical lowercase physical storage folder (volume + relative folder path) for a MediaStore
         * item or an ExternalStorageProvider SAF document URI, so SAF deduplication only drops true duplicates on
         * the same storage volume and folder rather than legitimate copies on another folder or SD card (audit DAT-12).
         * Returns null for 3rd-party SAF providers or bare bucket names where physical location cannot be proven.
         */
        internal fun canonicalPhysicalFolder(item: MediaItemEntity): String? {
            if (item.uri.startsWith("content://$EXTERNAL_STORAGE_AUTHORITY/")) {
                val docId = try {
                    DocumentsContract.getDocumentId(item.uri.toUri())
                } catch (_: IllegalArgumentException) {
                    return null
                }
                val colonIdx = docId.indexOf(':')
                if (colonIdx <= 0) return null
                val volumeRaw = docId.substring(0, colonIdx)
                val relWithFile = docId.substring(colonIdx + 1).trimStart('/')
                val parentRel = if ('/' in relWithFile) relWithFile.substringBeforeLast('/') else ""
                val volumeName = if (volumeRaw.equals("primary", ignoreCase = true)) "external_primary" else volumeRaw
                return MediaFolderKey.fromRelativePath(volumeName, parentRel)
                    ?.trimEnd('/')
                    ?.lowercase(Locale.ROOT)
            }
            val clean = item.folderPath.trim().trimEnd('/')
            if (!clean.startsWith("/storage/")) return null
            return MediaFolderKey.normalizePrimaryEmulatedPath(clean).lowercase(Locale.ROOT)
        }

        internal fun safDedupeKeyFor(item: MediaItemEntity): SafDedupeKey? {
            if (item.sizeBytes <= 0L) return null
            val folder = canonicalPhysicalFolder(item) ?: return null
            return SafDedupeKey(
                physicalFolder = folder,
                sizeBytes = item.sizeBytes,
                lowerDisplayName = item.displayName.lowercase(Locale.ROOT)
            )
        }

        /**
         * Fills in durations for MediaStore rows the platform has not probed yet
         * (fresh screen recordings/downloads land with DURATION null).
         *
         * Two resolutions, both cheap:
         *  - A row whose previous scan already knows the duration and whose file size is unchanged
         *    carries that duration forward (no platform API call, no duration regression to 0:00).
         *  - A genuinely unknown row is measured once with MediaMetadataRetriever. Failed probes keep
         *    durationMs = 0 (the grid hides an unknown badge) and retry on the next scan only.
         */
        internal fun resolveMissingDurations(
            context: Context,
            items: List<MediaItemEntity>,
            existingByUri: Map<String, MediaItemEntity>,
            onItemCheck: () -> Unit = {}
        ): List<MediaItemEntity> {
            // Fast path: every row already carries a duration — nothing to resolve.
            val needsResolution = items.any { it.durationMs <= 0L && it.sizeBytes > 1024L }
            if (!needsResolution) {
                return items
            }

            var retriever: android.media.MediaMetadataRetriever? = null
            try {
                return items.map { item ->
                    onItemCheck()
                    if (item.durationMs > 0L || item.sizeBytes <= 1024L) {
                        return@map item
                    }
                    val existing = existingByUri[item.uri]
                    // Same size = unchanged file: carry the previously measured duration forward. A replaced file is
                    // measured below, or it would show no length until the scan after this one (launch audit BUG-15).
                    if (existing != null && existing.durationMs > 0L && existing.sizeBytes == item.sizeBytes) {
                        return@map item.copy(durationMs = existing.durationMs)
                    }
                    if (retriever == null) {
                        retriever = android.media.MediaMetadataRetriever()
                    }
                    try {
                        retriever.setDataSource(context, item.uri.toUri())
                        val durationMs = retriever
                            .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                        if (durationMs > 0L) item.copy(durationMs = durationMs) else item
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        // Unreadable/corrupt file: keep durationMs = 0 and show it without a badge.
                        item
                    }
                }
            } finally {
                try {
                    retriever?.release()
                } catch (_: Throwable) {}
            }
        }

        /**
         * Drops SAF items that duplicate an already-scanned MediaStore or earlier SAF entry at the same URI
         * or the exact same physical storage folder, file size, and case-insensitive filename (audit DAT-12).
         */
        internal fun deduplicateSafItems(
            safItems: List<MediaItemEntity>,
            seenUris: MutableSet<String>,
            seenLocationKeys: MutableSet<SafDedupeKey>
        ): List<MediaItemEntity> {
            val result = ArrayList<MediaItemEntity>(safItems.size)
            for (saf in safItems) {
                val locationKey = safDedupeKeyFor(saf)
                if (saf.uri in seenUris || (locationKey != null && locationKey in seenLocationKeys)) {
                    continue
                }
                seenUris.add(saf.uri)
                if (locationKey != null) {
                    seenLocationKeys.add(locationKey)
                }
                result.add(saf)
            }
            return result
        }

        /**
         * Merges one scan's findings into the library in a single transaction: reconciles them against the stored rows,
         * writes the rows and moved bookmarks, and deletes the rows that are really gone. Returns the rows it wrote.
         *
         * [startSnapshot] is what the library held when the scan began. The scan has been reading the storage since,
         * often for minutes, and the person has kept using the app: finishing, renaming, hiding or deleting videos. So the
         * merge is not made against that snapshot. It reads the rows again inside the transaction that writes them, and
         * the person's changes win (audit DATA-05). The snapshot only tells which rows were removed meanwhile.
         */
        internal suspend fun persistScan(
            database: ApturaDatabase,
            scanned: List<MediaItemEntity>,
            startSnapshot: List<MediaItemEntity>,
            hasStorage: Boolean
        ): List<MediaItemEntity> {
            val dao = database.mediaItemDao()

            // One transaction holds the write lock from the read to the last write, so nothing the person does can land in
            // between and then be overwritten.
            return database.withTransaction {
                // The library as it is now, not as it was when the scan began.
                val current = dao.getAllVideosRaw()

                // A row that was there when the scan began and is gone now was removed meanwhile (a deletion, a removed
                // folder). The scan saw its file before that, so it must not bring the row back. If the file is still
                // there, the next scan will find it.
                // However, a row whose URI changed in place while keeping the same Room ID was renamed concurrently
                // (e.g. SAF rename via renameAndRemapUri) — preserve its new URI/name instead of treating it as removed
                // or reverting the rename (audit DAT-14).
                val currentUris = current.mapTo(HashSet()) { it.uri }
                val currentById = HashMap<Long, MediaItemEntity>(current.size)
                for (row in current) {
                    if (row.id > 0L) currentById[row.id] = row
                }
                val concurrentlyRenamedByOldUri = HashMap<String, MediaItemEntity>()
                val removed = ArrayList<MediaItemEntity>()
                for (snap in startSnapshot) {
                    if (snap.uri in currentUris) continue
                    val renamedCurrent = if (snap.id > 0L) currentById[snap.id] else null
                    if (renamedCurrent != null) {
                        concurrentlyRenamedByOldUri[snap.uri] = renamedCurrent
                    } else {
                        removed.add(snap)
                    }
                }
                val removedUris = removed.mapTo(HashSet()) { it.uri }
                val removedStoreIds = removed.mapTo(HashSet()) { it.mediaStoreId }
                val filteredScanned = scanned
                    .filterNot { it.uri in removedUris || it.mediaStoreId in removedStoreIds }
                    .map { item ->
                        val renamed = concurrentlyRenamedByOldUri[item.uri]
                        if (renamed != null) {
                            item.copy(
                                mediaStoreId = renamed.mediaStoreId,
                                uri = renamed.uri,
                                displayName = renamed.displayName,
                                title = renamed.title
                            )
                        } else {
                            item
                        }
                    }
                val found = if (concurrentlyRenamedByOldUri.isNotEmpty()) {
                    filteredScanned.distinctBy { it.uri }
                } else {
                    filteredScanned
                }

                // 3. Reconcile scanned items against the rows as they are now
                val reconciliation = FileReconciliationEngine.reconcile(
                    scannedItems = found,
                    existingItems = current
                )

                // Separate genuinely missing external/progress-bearing items from deleted internal MediaStore files with no
                // user data at all. "No user data" means every column the person owns (audit DATA-04), see
                // isPurgeableMissingRow. It is decided from the current rows, so a video the person has just played is not
                // taken for one with no data.
                val playlistDao = database.playlistDao()
                val playlistUris = playlistDao.getAllItems().mapTo(HashSet()) { it.mediaUri }
                // A video in a playlist is the person's data too: its row is what finds the file again after a move.
                fun isPurgeable(item: MediaItemEntity) =
                    item.uri !in playlistUris && isPurgeableMissingRow(item, hasStorage)
                val (staleInternalToDelete, itemsToUpsert) = reconciliation.itemsToUpsert.partition(::isPurgeable)
                val foundUris = found.mapTo(HashSet(found.size)) { it.uri }
                val foundStoreIds = found.mapTo(HashSet(found.size)) { it.mediaStoreId }
                val allIdsToDelete = reconciliation.idsToDelete +
                    staleInternalToDelete.mapNotNull { it.id.takeIf { id -> id > 0L } } +
                    current.filter { item ->
                        isPurgeable(item) &&
                            item.uri !in foundUris &&
                            item.mediaStoreId !in foundStoreIds
                    }.mapNotNull { it.id.takeIf { id -> id > 0L } }

                // 4. Upsert, bookmark remapping and obsolete deletion
                if (itemsToUpsert.isNotEmpty()) {
                    itemsToUpsert.chunked(BATCH_SIZE).forEach { batch ->
                        dao.insertOrUpdateAll(batch)
                    }
                }

                // 4b. Keep bookmarks and playlists attached to files whose URI changed (moved/renamed SAF documents)
                val bookmarkDao = database.bookmarkDao()
                reconciliation.uriRemaps.forEach { (oldUri, newUri) ->
                    bookmarkDao.remapMediaUri(oldUri, newUri)
                    playlistDao.remapMediaUri(oldUri, newUri)
                }

                // 5. Delete obsolete IDs if any were explicitly flagged
                if (allIdsToDelete.isNotEmpty()) {
                    allIdsToDelete.distinct().chunked(500).forEach { batch ->
                        dao.deleteByIds(batch)
                    }
                }

                itemsToUpsert
            }
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val hasStorage = PermissionHelper.hasStoragePermission(applicationContext)
        // Missing MediaStore rows may only be pruned when full library access is granted; under Android 14+ limited
        // visual access (READ_MEDIA_VISUAL_USER_SELECTED) unselected videos are temporarily invisible, not deleted.
        val hasFullStorage = PermissionHelper.hasFullStoragePermission(applicationContext)

        val settingsRepo = ApturaSettingsRepository(applicationContext)
        val persistedFolders = try {
            settingsRepo.settingsFlow.first().persistedSafFolders
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            emptySet()
        }

        // If user has neither platform storage permission nor any SAF custom folder, fail early
        if (!hasStorage && persistedFolders.isEmpty()) {
            return@withContext Result.failure()
        }

        try {
            val database = ApturaDatabase.getInstance(applicationContext)
            val dao = database.mediaItemDao()
            val existingVideos = dao.getAllVideosRaw()
            val existingByUri = existingVideos.associateBy { it.uri }

            val allScanned = mutableListOf<MediaItemEntity>()

            // 1. Scan Android MediaStore if platform permission is granted
            if (hasStorage) {
                val mediaStoreScanner = MediaStoreScanner(applicationContext.contentResolver)
                val mediaStoreItems = mediaStoreScanner.scanAllVideos()
                // MediaStore leaves DURATION null until some app probes a freshly written file.
                // Carry known durations forward (unchanged files) and measure the rest once, so
                // new videos appear complete instead of 0:00, and old ones never regress.
                allScanned.addAll(
                    resolveMissingDurations(
                        context = applicationContext,
                        items = mediaStoreItems,
                        existingByUri = existingByUri,
                        onItemCheck = { coroutineContext.ensureActive() }
                    )
                )
            }

            // 2. Scan each persisted SAF folder tree (differential metadata skip for unchanged files)
            if (persistedFolders.isNotEmpty()) {
                val safScanner = SafTreeScanner(applicationContext)
                val seenUris = allScanned.mapTo(HashSet(allScanned.size)) { it.uri }
                val seenLocationKeys = HashSet<SafDedupeKey>(allScanned.size)
                for (existing in allScanned) {
                    safDedupeKeyFor(existing)?.let { seenLocationKeys.add(it) }
                }
                for (folderUriStr in persistedFolders) {
                    coroutineContext.ensureActive()
                    try {
                        val treeUri = folderUriStr.toUri()
                        val safItems = safScanner.scanTree(treeUri, existingByUri)
                        val deduplicatedSaf = deduplicateSafItems(
                            safItems = safItems,
                            seenUris = seenUris,
                            seenLocationKeys = seenLocationKeys
                        )
                        allScanned.addAll(deduplicatedSaf)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        // Skip unreadable or revoked SAF tree without failing overall scan
                    }
                }
            }

            // 3. Merge the findings into the library, in one transaction (see persistScan).
            val itemsToUpsert = persistScan(database, allScanned, existingVideos, hasFullStorage)

            // 4c. Pre-warm persistent thumbnail disk cache for first batch of visible, existing scanned items (audit DAT-21)
            val preheatItems = itemsToUpsert.filter { !it.isMissing && !it.isHidden }.take(24)
            for (item in preheatItems) {
                coroutineContext.ensureActive()
                try {
                    ThumbnailRepository.getOrCreateThumbnail(
                        context = applicationContext,
                        uri = item.uri,
                        dateModifiedSec = item.dateModifiedSec
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {}
            }

            Result.success()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: MediaStoreUnavailableException) {
            ApturaDiagnostics.logEvent(
                code = EventCode.EV_006,
                payload = mapOf(
                    "stage" to "MediaScanWorker",
                    "error" to e.javaClass.simpleName,
                    "attempt" to runAttemptCount.toString()
                )
            )
            if (runAttemptCount < MAX_UNAVAILABLE_RETRIES) Result.retry() else Result.failure()
        } catch (e: Exception) {
            ApturaDiagnostics.logEvent(
                code = EventCode.EV_006,
                payload = mapOf(
                    "stage" to "MediaScanWorker",
                    "error" to e.javaClass.simpleName
                )
            )
            Result.failure()
        }
    }
}
