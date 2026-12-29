package org.aptura.player.data.scanner

import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.repository.MediaRepositoryImpl
import kotlin.math.abs

/**
 * File Reconciliation Engine adhering to spec/04 FR-LIB-018 and FR-LIB-021.
 *
 * Detects moved, renamed, unmounted, or restored video files during library scans.
 * Ensures zero data loss: user watch progress, completion state, and bookmarks
 * are never silently wiped when an external drive/SD card is unplugged or a file is renamed.
 */
object FileReconciliationEngine {

    data class ReconciliationResult(
        val itemsToUpsert: List<MediaItemEntity>,
        val idsToDelete: List<Long>,
        val movedCount: Int,
        val missingCount: Int,
        val restoredCount: Int,
        val newCount: Int,
        /** old URI -> new URI for files detected as moved/renamed, so dependants (bookmarks) can follow. */
        val uriRemaps: Map<String, String> = emptyMap()
    )

    /**
     * Reconciles newly scanned video items against currently persisted database items.
     *
     * @param scannedItems Items discovered during the current scan (MediaStore + SAF trees)
     * @param existingItems Items currently recorded in the Room database
     */
    fun reconcile(
        scannedItems: List<MediaItemEntity>,
        existingItems: List<MediaItemEntity>
    ): ReconciliationResult {
        val itemsToUpsert = mutableListOf<MediaItemEntity>()
        val idsToDelete = mutableListOf<Long>()
        val uriRemaps = mutableMapOf<String, String>()

        var movedCount = 0
        var missingCount = 0
        var restoredCount = 0
        var newCount = 0

        // Index scanned items by URI and MediaStore ID
        val scannedByUri = scannedItems.associateBy { it.uri }.toMutableMap()
        val scannedById = scannedItems.associateBy { it.mediaStoreId }.toMutableMap()

        // Track scanned items that have been paired with an existing item
        val matchedScannedUris = mutableSetOf<String>()
        val unmatchedExisting = mutableListOf<MediaItemEntity>()

        // Pass 1: Direct Matching (exact URI or MediaStore ID)
        for (existing in existingItems) {
            val matchedScanned = scannedByUri.remove(existing.uri) ?: scannedById.remove(existing.mediaStoreId)

            if (matchedScanned != null) {
                scannedByUri.remove(matchedScanned.uri)
                scannedById.remove(matchedScanned.mediaStoreId)
                matchedScannedUris.add(matchedScanned.uri)

                if (matchedScanned.uri != existing.uri) {
                    uriRemaps[existing.uri] = matchedScanned.uri
                }

                val wasMissing = existing.isMissing
                if (wasMissing) {
                    restoredCount++
                }

                // Preserve EVERY user-owned column (progress, per-video preferences, rename, hidden flag),
                // and skip writing unchanged rows on rescan so Room writes scale with deltas, not library size (PERF-03).
                val merged = matchedScanned.withUserDataFrom(existing).copy(isMissing = false)
                if (merged != existing) {
                    itemsToUpsert.add(merged)
                }
            } else {
                unmatchedExisting.add(existing)
            }
        }

        // Remaining scanned items that haven't been matched directly, indexed by sizeBytes for O(1) lookup (audit DAT-17)
        val remainingScanned = scannedItems.filter { it.uri !in matchedScannedUris }.toMutableList()
        val remainingBySize = HashMap<Long, MutableList<MediaItemEntity>>()
        for (candidate in remainingScanned) {
            if (candidate.sizeBytes > 0L) {
                remainingBySize.getOrPut(candidate.sizeBytes) { mutableListOf() }.add(candidate)
            }
        }

        // Pass 2: Heuristic Matching for Renamed / Moved Files (FR-LIB-018)
        // Matches by identical file size and duration within ±1000ms
        // Videos restored from a backup wait for their file under a stand-in URI and are matched after this, more strictly.
        val (pendingRestores, unmatchedKnown) = unmatchedExisting.partition { it.isPendingRestore }
        for (existing in unmatchedKnown) {
            val sizeBucket = if (existing.sizeBytes > 0L) remainingBySize[existing.sizeBytes] else null
            val candidateIndex = sizeBucket?.indexOfFirst { candidate ->
                abs(candidate.durationMs - existing.durationMs) <= 1000L
            } ?: -1

            if (candidateIndex >= 0 && sizeBucket != null) {
                val candidate = sizeBucket.removeAt(candidateIndex)
                remainingScanned.remove(candidate)
                matchedScannedUris.add(candidate.uri)
                movedCount++

                // Transfer all user data from the existing item to its new location/name
                itemsToUpsert.add(candidate.withUserDataFrom(existing).copy(isMissing = false))
                if (candidate.uri != existing.uri) {
                    uriRemaps[existing.uri] = candidate.uri
                }

                ApturaDiagnostics.logEvent(
                    code = EventCode.EV_006,
                    // No titles or file names: a diagnostic report must not name what the person watches (audit PRIV-01).
                    payload = mapOf(
                        "reconciliation" to "file_moved_or_renamed",
                        "sizeBytes" to existing.sizeBytes.toString()
                    )
                )
            } else if (existing.folderPath == MediaRepositoryImpl.EXTERNAL_FOLDER_PATH) {
                // External single-open history rows (UX-02) come from opening a file outside scanned folders
                // and must not be marked missing by a library scan.
                if (existing.isMissing) {
                    itemsToUpsert.add(existing.copy(isMissing = false))
                }
            } else {
                // Pass 3: Unmatched existing files are marked as missing (FR-LIB-018, FR-LIB-021)
                // NEVER silently delete; preserve bookmarks and progress for when the storage reconnects
                if (!existing.isMissing) {
                    missingCount++
                    itemsToUpsert.add(existing.copy(isMissing = true))
                }
            }
        }

        // Pass 3b: Give each new file the progress a restored backup holds for it (launch audit LB-02). A restored video
        // without a file here stays as it is, already marked missing.
        val restoredFiles = SavedVideoMatcher(remainingScanned).match(pendingRestores)
        for (pending in pendingRestores) {
            val file = restoredFiles[pending.uri] ?: continue
            restoredCount++
            itemsToUpsert.add(file.withUserDataFrom(pending).copy(isMissing = false))
            uriRemaps[pending.uri] = file.uri
        }
        val restoredFileUris = restoredFiles.values.mapTo(HashSet()) { it.uri }
        remainingScanned.removeAll { it.uri in restoredFileUris }

        // Pass 4: Remaining scanned items are genuinely brand new files
        for (scanned in remainingScanned) {
            newCount++
            itemsToUpsert.add(scanned.copy(isMissing = false))
        }

        return ReconciliationResult(
            itemsToUpsert = itemsToUpsert,
            idsToDelete = idsToDelete,
            movedCount = movedCount,
            missingCount = missingCount,
            restoredCount = restoredCount,
            newCount = newCount,
            uriRemaps = uriRemaps
        )
    }
}
