package org.aptura.player.data.scanner

import org.aptura.player.data.database.MediaItemEntity
import kotlin.math.abs

/**
 * Marks the URI of a video that a backup knows and this phone has not found yet: `aptura-restore:<id>:<old URI>`.
 *
 * The old URI cannot be used as it is. A MediaStore URI is only a number, and on another phone, or after a reinstall,
 * the same number can belong to a different video, which would then receive the progress (launch audit LB-02). The id
 * comes from the video's name, size and length, so two videos that once had the same URI stay two rows.
 */
private const val PENDING_RESTORE_PREFIX = "aptura-restore:"

private const val DURATION_TOLERANCE_MS = 1_000L

internal fun isPendingRestoreUri(uri: String): Boolean = uri.startsWith(PENDING_RESTORE_PREFIX)

/** A restored video whose file has not been found on this phone. A scan attaches it when the file turns up. */
internal val MediaItemEntity.isPendingRestore: Boolean
    get() = isPendingRestoreUri(uri)

/** The URI under which a video from a backup waits for its file. Restoring the same backup again gives the same one. */
internal fun pendingRestoreUri(uri: String, displayName: String, sizeBytes: Long, durationMs: Long): String {
    if (isPendingRestoreUri(uri)) return uri
    val id = SafTreeScanner.computeSyntheticId("$displayName|$sizeBytes|$durationMs")
    return PENDING_RESTORE_PREFIX + java.lang.Long.toHexString(-id) + ":" + uri
}

/** The URI the video had on the phone that wrote the backup. */
internal fun originalUri(uri: String): String =
    if (isPendingRestoreUri(uri)) uri.removePrefix(PENDING_RESTORE_PREFIX).substringAfter(':') else uri

/**
 * Pairs videos from a backup with files on this phone by what the file is (name, size, length), never by URI alone.
 * Each file is given to at most one saved video, and a saved video with no certain match is left out.
 */
internal class SavedVideoMatcher(files: List<MediaItemEntity>) {

    private val byUri = files.associateBy { it.uri }
    private val bySize = files.filter { it.sizeBytes > 0L }.groupBy { it.sizeBytes }
    private val byName = files.filter { it.displayName.isNotBlank() }.groupBy { it.displayName }

    /** Returns the matching file for each saved video that has one, keyed by the saved video's own URI. */
    fun match(saved: List<MediaItemEntity>): Map<String, MediaItemEntity> {
        val matches = HashMap<String, MediaItemEntity>()
        val taken = HashSet<String>()
        val savedNames = saved.groupingBy { it.displayName }.eachCount()

        // The surest evidence goes first for every video, so a weaker match never takes a file from a stronger one.
        val passes = listOf<(MediaItemEntity) -> MediaItemEntity?>(
            { video -> byUri[originalUri(video.uri)]?.takeIf { it.uri !in taken && isSameFile(video, it) } },
            { video -> sameContent(video, taken) },
            { video -> onlyFileWithThatName(video, savedNames)?.takeIf { it.uri !in taken } }
        )
        for (pass in passes) {
            for (video in saved) {
                if (video.uri in matches) continue
                val file = pass(video) ?: continue
                matches[video.uri] = file
                taken += file.uri
            }
        }
        return matches
    }

    private fun sameContent(video: MediaItemEntity, taken: Set<String>): MediaItemEntity? {
        val candidates = bySize[video.sizeBytes].orEmpty().filter { it.uri !in taken && hasSameContent(video, it) }
        return candidates.firstOrNull { it.displayName == video.displayName } ?: candidates.singleOrNull()
    }

    /** For backups from before sizes were saved. A name that occurs twice on either side proves nothing. */
    private fun onlyFileWithThatName(video: MediaItemEntity, savedNames: Map<String, Int>): MediaItemEntity? {
        if (savedNames[video.displayName] != 1) return null
        return byName[video.displayName]?.singleOrNull()?.takeIf { !areSizesKnown(video, it) }
    }

    private fun isSameFile(a: MediaItemEntity, b: MediaItemEntity): Boolean =
        if (areSizesKnown(a, b)) hasSameContent(a, b) else hasSameName(a, b)

    private fun hasSameContent(a: MediaItemEntity, b: MediaItemEntity): Boolean {
        if (a.sizeBytes <= 0L || a.sizeBytes != b.sizeBytes) return false
        val areDurationsKnown = a.durationMs > 0L && b.durationMs > 0L
        return if (areDurationsKnown) abs(a.durationMs - b.durationMs) <= DURATION_TOLERANCE_MS else hasSameName(a, b)
    }

    private fun hasSameName(a: MediaItemEntity, b: MediaItemEntity): Boolean =
        a.displayName.isNotBlank() && a.displayName == b.displayName

    private fun areSizesKnown(a: MediaItemEntity, b: MediaItemEntity): Boolean = a.sizeBytes > 0L && b.sizeBytes > 0L
}
