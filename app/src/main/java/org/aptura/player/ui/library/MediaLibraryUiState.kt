package org.aptura.player.ui.library

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Virtual folder key representing the Starred / Favorites collection in the library (FEAT-12). */
const val FAVORITES_COLLECTION_KEY = "__aptura_favorites__"

/**
 * UI State for the Media Library Grid screen.
 * Follows Unidirectional Data Flow (UDF) with immutable data classes (coding-standards.md).
 */
@Immutable
sealed interface MediaLibraryUiState {
    data object Loading : MediaLibraryUiState

    data class Empty(
        val isFiltered: Boolean = false,
        val query: String = "",
        val isPermissionDenied: Boolean = false,
        val isPartialMediaAccess: Boolean = false
    ) : MediaLibraryUiState

    data class Success(
        val videos: List<VideoCardUiModel>,
        val folders: List<String> = emptyList(),
        val selectedFolder: String? = null,
        val searchQuery: String = "",
        val sortOrder: LibrarySortOrder = LibrarySortOrder.DATE_ADDED_DESC,
        val totalCount: Int = videos.size,
        val isRefreshing: Boolean = false,
        val isLimitedMode: Boolean = false,
        val isPartialMediaAccess: Boolean = false,
        /** Started-but-unfinished videos, most recently played first. Empty while searching or inside a folder. */
        val continueWatching: List<VideoCardUiModel> = emptyList(),
        /**
         * Whole-library figures for the wide-screen sidebar. They deliberately do not change when a folder or search
         * filter is active: the sidebar describes the collection, while the grid describes the current view.
         */
        val libraryVideoCount: Int = totalCount,
        val libraryDurationMs: Long = 0L,
        val librarySizeBytes: Long = 0L,
        /** Total videos marked as favorite across the whole library (FEAT-12). */
        val favoriteCount: Int = 0,
        /** Videos per folder path, including folders that are not in the current filtered result. */
        val folderCounts: Map<String, Int> = emptyMap(),
        /** What each folder holds and which video stands in for it, for the folder browser. Whole-library, like the counts. */
        val folderSummaries: Map<String, FolderSummary> = emptyMap()
    ) : MediaLibraryUiState
}

/** A folder at a glance: how much is in it and a picture to show for it. */
@Immutable
data class FolderSummary(
    val videoCount: Int,
    val totalBytes: Long,
    val totalDurationMs: Long,
    /** The video whose frame stands for the folder (the one added last that is not missing), or null if none can. */
    val coverUri: String? = null,
    val coverDateModifiedSec: Long = 0L
)

enum class LibrarySortOrder(@param:StringRes private val nameRes: Int) {
    DATE_ADDED_DESC(R.string.library_recently_added),
    DATE_ADDED_ASC(R.string.library_oldest_first),
    LAST_PLAYED_DESC(R.string.library_recently_played),
    TITLE_ASC(R.string.library_title_a_z),
    DURATION_DESC(R.string.library_longest_first),
    SIZE_DESC(R.string.library_largest_first);

    val displayName: String get() = AppText.get(nameRes)
}

@Immutable
data class VideoCardUiModel(
    val uri: String,
    val title: String,
    val durationFormatted: String,
    val fileSizeFormatted: String,
    val folderName: String,
    val progressFraction: Float = 0f,
    val isCompleted: Boolean = false,
    val isMissing: Boolean = false,
    val isFavorite: Boolean = false,
    val rawItem: DomainMediaItem
)

object MediaFormatters {

    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "0:00"
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60

        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /** Compact collection runtime for the library sidebar: "11h 51m", "45m", "2h". */
    fun formatRuntime(durationMs: Long): String {
        if (durationMs <= 0L) return AppText.get(R.string.library_runtime_minutes, 0)
        val totalMinutes = (durationMs + 59_999L) / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> AppText.get(R.string.library_runtime_hours_minutes, hours, minutes)
            hours > 0L -> AppText.get(R.string.library_runtime_hours, hours)
            else -> AppText.get(R.string.library_runtime_minutes, minutes)
        }
    }

    /**
     * "752 MB", "3.9 GB", "10.8 MB". One decimal only below 10, where it carries information; above that a decimal is
     * noise, and a grid that mixed "782 MB" with "753.4 MB" looked inconsistent.
     * Respects [locale] decimal separators (audit I18N-03), but keeps the digits Latin like the unit and the durations.
     */
    fun formatFileSize(bytes: Long, locale: Locale = Locale.getDefault()): String {
        if (bytes <= 0L) return AppText.leftToRight("0 B")
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        val latin = withLatinDigits(locale)
        val zeroDecimalSuffix = "${DecimalFormatSymbols.getInstance(latin).decimalSeparator}0"

        fun scaled(value: Double, unit: String): String =
            if (value < 10.0) {
                String.format(latin, "%.1f", value).removeSuffix(zeroDecimalSuffix) + " $unit"
            } else {
                "${Math.round(value)} $unit"
            }

        return AppText.leftToRight(
            when {
                gb >= 1.0 -> scaled(gb, "GB")
                mb >= 1.0 -> scaled(mb, "MB")
                kb >= 1.0 -> "${Math.round(kb)} KB"
                else -> "$bytes B"
            }
        )
    }

    private fun withLatinDigits(locale: Locale): Locale =
        if (DecimalFormatSymbols.getInstance(locale).zeroDigit == '0') {
            locale
        } else {
            Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("nu", "latn").build()
        }

    private val KNOWN_VIDEO_EXTENSIONS = setOf(
        "MP4", "MKV", "WEBM", "3GP", "MOV", "TS", "M2TS", "AVI", "FLV", "WMV", "M4V", "OGV"
    )

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** The short quality name people use ("4K", "1080p"), or null when the size is unknown. */
    fun qualityLabel(width: Int, height: Int): String? {
        if (width <= 0 || height <= 0) return null
        val shortEdge = minOf(width, height)
        val longEdge = maxOf(width, height)
        return when {
            shortEdge >= 2160 || longEdge >= 3840 -> "4K"
            shortEdge >= 1440 || longEdge >= 2560 -> "1440p"
            shortEdge >= 1080 || longEdge >= 1920 -> "1080p"
            shortEdge >= 720 || longEdge >= 1280 -> "720p"
            shortEdge >= 480 || longEdge >= 854 -> "480p"
            else -> "${shortEdge}p"
        }
    }

    fun calculateProgressFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L || positionMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /** "12 min left", "1 h 5 min left", "Less than 1 min left" — what a viewer wants to know about a half-watched video. */
    fun formatRemaining(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0L) return AppText.get(R.string.library_unknown_length)
        val remainingMinutes = ((durationMs - positionMs).coerceAtLeast(0L) + 59_999L) / 60_000L
        return when {
            remainingMinutes < 1L -> AppText.get(R.string.library_less_than_1_min_left)
            remainingMinutes < 60L -> AppText.get(R.string.library_min_left, remainingMinutes)
            remainingMinutes % 60L == 0L -> AppText.get(R.string.library_h_left, remainingMinutes / 60L)
            else -> AppText.get(R.string.library_h_min_left, remainingMinutes / 60L, remainingMinutes % 60L)
        }
    }

    fun formatExactBytes(bytes: Long, locale: Locale = Locale.getDefault()): String {
        if (bytes <= 0L) return AppText.get(R.string.library_0_bytes)
        return AppText.get(R.string.library_exact_bytes, String.format(withLatinDigits(locale), "%,d", bytes))
    }

    fun formatTimestamp(seconds: Long, locale: Locale = Locale.getDefault()): String {
        if (seconds <= 0L) return AppText.get(R.string.common_unknown)
        val date = java.util.Date(seconds * 1000L)
        val datePart = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, locale).format(date)
        val timePart = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale).format(date)
        return "$datePart · $timePart"
    }

    fun formatResolution(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return AppText.get(R.string.common_unknown)
        val shortEdge = minOf(width, height)
        val longEdge = maxOf(width, height)
        val quality = when {
            shortEdge >= 2160 || longEdge >= 3840 -> "4K UHD"
            shortEdge >= 1440 || longEdge >= 2560 -> "2K QHD"
            shortEdge >= 1080 || longEdge >= 1920 -> "1080p FHD"
            shortEdge >= 720 || longEdge >= 1280 -> "720p HD"
            shortEdge >= 480 || longEdge >= 854 -> "480p SD"
            else -> "${shortEdge}p"
        }
        val ratio = when {
            Math.abs((width.toDouble() / height) - (16.0 / 9)) < 0.05 -> "16:9"
            Math.abs((width.toDouble() / height) - (9.0 / 16)) < 0.05 -> "9:16"
            Math.abs((width.toDouble() / height) - (4.0 / 3)) < 0.05 -> "4:3"
            Math.abs((width.toDouble() / height) - (3.0 / 4)) < 0.05 -> "3:4"
            Math.abs((width.toDouble() / height) - (21.0 / 9)) < 0.08 -> "21:9"
            else -> {
                val g = gcd(width, height)
                if (g > 1 && width / g <= 32 && height / g <= 32) {
                    "${width / g}:${height / g}"
                } else {
                    "$width:$height"
                }
            }
        }
        return AppText.leftToRight("$width × $height ($quality · $ratio)")
    }

    fun formatContainer(mimeType: String?, title: String): String {
        val ext = title.substringAfterLast('.', "").uppercase(Locale.ROOT)
        if (ext in KNOWN_VIDEO_EXTENSIONS) {
            return if (ext == "MKV") "MKV (Matroska)" else ext
        }
        return when (mimeType?.lowercase(Locale.ROOT)) {
            "video/mp4" -> "MP4"
            "video/x-matroska" -> "MKV (Matroska)"
            "video/webm" -> "WebM"
            "video/3gpp" -> "3GP"
            "video/quicktime" -> "MOV"
            "video/mp2ts" -> "MPEG-TS"
            "video/x-msvideo" -> "AVI"
            else -> mimeType?.substringAfter('/')?.uppercase(Locale.ROOT) ?: AppText.get(R.string.common_unknown)
        }
    }

    fun cleanTitle(rawTitle: String): String =
        if (rawTitle.isBlank()) AppText.get(R.string.common_untitled) else org.aptura.player.domain.model.cleanDisplayTitle(rawTitle)
}
