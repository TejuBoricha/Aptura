package org.aptura.player.core.media

import android.content.Context
import android.net.Uri
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

sealed class ZipExtractionResult {
    data class Success(
        val extractedFile: File,
        val entryName: String,
        val mimeType: String
    ) : ZipExtractionResult()

    data class Failure(val reason: String) : ZipExtractionResult()
}

/**
 * Defensive extractor for subtitle files packaged inside `.zip` archives.
 * Defends against Zip Slip and zip bombs, and extracts the best candidate (.srt, .vtt, .ass, .ssa, .sub, .ttml, .dfxp).
 *
 * The archive as a whole is bounded, not only each subtitle (audit SEC-02): [ZipInputStream] unpacks every entry it
 * passes, so an entry that is skipped still costs the CPU of unpacking it. Every byte unpacked counts toward
 * [MAX_TOTAL_BYTES] and every entry toward [MAX_ENTRIES]. Each import gets its own folder, so two archives with an
 * entry of the same name cannot overwrite the file the player is reading, and a refused import leaves nothing behind.
 */
object SubtitleZipExtractor {

    /** 20 MB ceiling prevents disk exhaustion / Zip Bomb DoS attacks (FR-SUB-006). */
    const val MAX_SUBTITLE_BYTES = 20L * 1024L * 1024L

    /**
     * Everything one archive may unpack to, subtitle or not. A real subtitle pack is well under a few MB; this leaves
     * room for one largest allowed subtitle and a large cover image or two.
     */
    const val MAX_TOTAL_BYTES = 64L * 1024L * 1024L

    /** Entries in one archive, directories included. A season pack has tens; this is generous and still bounded. */
    const val MAX_ENTRIES = 1000

    /** Import folders older than this are removed the next time a zip is imported. A recent one may still be playing. */
    const val STALE_IMPORT_MS = 7L * 24L * 60L * 60L * 1000L

    /** Folder under the app's cache that holds the per-import folders. */
    const val EXTRACT_DIR_NAME = "subtitles_extracted"

    private const val TOO_MANY_ENTRIES =
        "This zip has too many files (more than 1000) to import safely. Extract the subtitle file from it first."
    private const val TOO_LARGE_UNPACKED =
        "This zip unpacks to more than 64 MB, which is too large to import safely. Extract the subtitle file from it first."
    private const val ENTRY_TOO_LARGE = "Security error: Subtitle file exceeds maximum allowed size (20 MB)"

    private val SUPPORTED_SUBTITLE_EXTENSIONS = mapOf(
        "srt" to "application/x-subrip",
        "vtt" to "text/vtt",
        "ass" to "text/x-ssa",
        "ssa" to "text/x-ssa",
        "sub" to "application/x-subrip",
        "ttml" to "application/ttml+xml",
        "dfxp" to "application/ttml+xml"
    )

    private val EPISODE_SXXEXX_REGEX = Regex("""(?i)(?:^|[^a-z0-9])s(\d{1,2})[._ -]?e(\d{1,3})(?:[^a-z0-9]|$)""")
    private val EPISODE_NXNN_REGEX = Regex("""(?i)(?:^|[^a-z0-9])(\d{1,2})x(\d{2,3})(?:[^a-z0-9]|$)""")
    private val ENGLISH_TOKEN_REGEX = Regex("""(?i)(?:^|[._ -])(en|eng|english)(?:[._ -]|$)""")

    private val LANGUAGE_ALIASES: Map<String, Set<String>> = mapOf(
        "en" to setOf("en", "eng", "english"),
        "es" to setOf("es", "spa", "spanish", "espanol"),
        "fr" to setOf("fr", "fra", "fre", "french"),
        "de" to setOf("de", "deu", "ger", "german"),
        "hi" to setOf("hi", "hin", "hindi"),
        "it" to setOf("it", "ita", "italian"),
        "ja" to setOf("ja", "jpn", "japanese"),
        "ko" to setOf("ko", "kor", "korean"),
        "pt" to setOf("pt", "por", "portuguese", "pt-br", "pob"),
        "ru" to setOf("ru", "rus", "russian"),
        "zh" to setOf("zh", "zho", "chi", "chinese", "chs", "cht"),
        "ar" to setOf("ar", "ara", "arabic"),
        "tr" to setOf("tr", "tur", "turkish"),
        "nl" to setOf("nl", "nld", "dut", "dutch"),
        "pl" to setOf("pl", "pol", "polish"),
        "sv" to setOf("sv", "swe", "swedish")
    )

    @JvmOverloads
    fun extractSubtitleFromZip(
        context: Context,
        zipUri: Uri,
        preferredVideoTitle: String? = null,
        preferredLanguage: String? = Locale.getDefault().language
    ): ZipExtractionResult {
        val inputStream: InputStream = try {
            context.contentResolver.openInputStream(zipUri)
                ?: return ZipExtractionResult.Failure("Cannot open input stream for zip file")
        } catch (e: Throwable) {
            return ZipExtractionResult.Failure("Failed to read zip archive: ${e.message}")
        }

        return extractSubtitleFromStream(context, inputStream, preferredVideoTitle, preferredLanguage)
    }

    @JvmOverloads
    fun extractSubtitleFromStream(
        context: Context,
        inputStream: InputStream,
        preferredVideoTitle: String? = null,
        preferredLanguage: String? = Locale.getDefault().language
    ): ZipExtractionResult {
        val root = File(context.cacheDir, EXTRACT_DIR_NAME).apply { mkdirs() }
        pruneStaleImports(root)
        val importDir = File(root, "import_${UUID.randomUUID()}").apply { mkdirs() }

        val result = try {
            ZipInputStream(inputStream).use { zis ->
                scan(zis, importDir, preferredVideoTitle, preferredLanguage)
            }
        } catch (e: Throwable) {
            ZipExtractionResult.Failure("Corrupted zip archive: ${e.message}")
        }

        // A refused import must not leave files, or even an empty folder, in the cache.
        if (result !is ZipExtractionResult.Success) importDir.deleteRecursively()
        return result
    }

    private class Candidate(val file: File, val name: String, val mimeType: String, val score: Int)

    private fun scan(
        zis: ZipInputStream,
        importDir: File,
        preferredVideoTitle: String?,
        preferredLanguage: String?
    ): ZipExtractionResult {
        val canonicalImportDir = importDir.canonicalPath + File.separator
        val buffer = ByteArray(8192)
        val headerSample = ByteArray(16)
        var best: Candidate? = null
        var sawBitmapSubtitle = false
        var entries = 0
        var unpacked = 0L

        var entry = zis.nextEntry
        while (entry != null) {
            if (++entries > MAX_ENTRIES) return ZipExtractionResult.Failure(TOO_MANY_ENTRIES)

            val fileName = entry.name.substringAfterLast("/").substringAfterLast("\\")
            val ext = fileName.substringAfterLast(".", "").lowercase()
            if (!entry.isDirectory && (ext == "sup" || ext == "pgs" || ext == "idx")) {
                sawBitmapSubtitle = true
            }
            val mimeType = SUPPORTED_SUBTITLE_EXTENSIONS[ext]
            val wanted = !entry.isDirectory && mimeType != null

            var destination: File? = null
            if (wanted) {
                // Validate path against Zip Slip vulnerability, prefixing with entry index to avoid collisions
                val safeFileName = "${entries}_$fileName"
                destination = File(importDir, safeFileName)
                if (!destination.canonicalPath.startsWith(canonicalImportDir)) {
                    return ZipExtractionResult.Failure("Security error: Zip entry path escapes output directory")
                }
            }

            // Unpack every entry through the same counted loop, wanted or not: skipping one inflates it anyway.
            // Never break early when a preferred language matches — remaining entries must still be checked against
            // MAX_ENTRIES and MAX_TOTAL_BYTES (audit SEC-02), and a later entry may match the exact episode (FEAT-08).
            var entryBytes = 0L
            var headerLen = 0
            val out = destination?.let { FileOutputStream(it) }
            try {
                var read = zis.read(buffer)
                while (read >= 0) {
                    if (headerLen < headerSample.size && read > 0) {
                        val copyCount = minOf(read, headerSample.size - headerLen)
                        System.arraycopy(buffer, 0, headerSample, headerLen, copyCount)
                        headerLen += copyCount
                    }
                    entryBytes += read
                    unpacked += read
                    if (unpacked > MAX_TOTAL_BYTES) return ZipExtractionResult.Failure(TOO_LARGE_UNPACKED)
                    if (wanted && entryBytes > MAX_SUBTITLE_BYTES) return ZipExtractionResult.Failure(ENTRY_TOO_LARGE)
                    out?.write(buffer, 0, read)
                    read = zis.read(buffer)
                }
            } finally {
                out?.close()
            }

            if (wanted && destination != null) {
                val isBinaryBitmapSub = ext == "sub" &&
                    (SubtitleFileValidator.isVobSubMpegPack(headerSample, headerLen) ||
                        SubtitleFileValidator.isPgsSupData(headerSample, headerLen))
                if (entryBytes == 0L) {
                    // An empty 0-byte entry must never displace a valid subtitle (audit SHT-10).
                    destination.delete()
                } else if (isBinaryBitmapSub) {
                    // A DVD VobSub binary .sub must never displace a valid text subtitle in the same archive (PROD-G5).
                    sawBitmapSubtitle = true
                    destination.delete()
                } else {
                    val candidateScore = scoreCandidate(
                        entryName = entry.name,
                        preferredVideoTitle = preferredVideoTitle,
                        preferredLanguage = preferredLanguage
                    )
                    val previous = best
                    if (previous == null || candidateScore > previous.score) {
                        // Only the chosen file is kept: the one it replaces is deleted as soon as it loses.
                        if (previous != null && previous.file != destination) previous.file.delete()
                        best = Candidate(destination, fileName, mimeType, candidateScore)
                    } else if (destination != previous.file) {
                        destination.delete()
                    }
                }
            }

            zis.closeEntry()
            entry = zis.nextEntry
        }

        val chosen = best
        return when {
            chosen != null ->
                ZipExtractionResult.Success(extractedFile = chosen.file, entryName = chosen.name, mimeType = chosen.mimeType)
            sawBitmapSubtitle ->
                ZipExtractionResult.Failure(
                    "Zip archive contains Blu-ray PGS or DVD VobSub image subtitles (.sup / .idx / .sub), which " +
                        "cannot be imported as standalone external files. Embedded PGS and VobSub tracks inside " +
                        "MKV or MP4 containers play automatically, or choose a text subtitle (.srt, .vtt, .ass)."
                )
            else ->
                ZipExtractionResult.Failure("Zip archive contains no recognized subtitle files (.srt, .vtt, .ass)")
        }
    }

    @VisibleForTesting
    internal fun extractEpisodeCode(text: String): Pair<Int, Int>? {
        EPISODE_SXXEXX_REGEX.find(text)?.let { m ->
            val s = m.groupValues[1].toIntOrNull()
            val e = m.groupValues[2].toIntOrNull()
            if (s != null && e != null) return s to e
        }
        EPISODE_NXNN_REGEX.find(text)?.let { m ->
            val s = m.groupValues[1].toIntOrNull()
            val e = m.groupValues[2].toIntOrNull()
            if (s != null && e != null) return s to e
        }
        return null
    }

    /**
     * Scores a subtitle archive entry against [preferredVideoTitle] (episode numbers + release/title tokens)
     * and [preferredLanguage] (active user locale first, English second).
     */
    @VisibleForTesting
    internal fun scoreCandidate(
        entryName: String,
        preferredVideoTitle: String? = null,
        preferredLanguage: String? = null
    ): Int {
        val fileName = entryName.substringAfterLast("/").substringAfterLast("\\")
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val stem = fileName.substringBeforeLast('.')
        var score = 0

        // 1. Episode & title alignment (season packs)
        if (!preferredVideoTitle.isNullOrBlank()) {
            val targetEpisode = extractEpisodeCode(preferredVideoTitle)
            val entryEpisode = extractEpisodeCode(entryName)
            if (targetEpisode != null && entryEpisode != null) {
                score += if (targetEpisode == entryEpisode) 1000 else -400
            }
            val titleTokens = tokenizeForMatching(preferredVideoTitle)
            if (titleTokens.isNotEmpty()) {
                val entryTokens = tokenizeForMatching(entryName)
                val overlap = titleTokens.intersect(entryTokens).size
                score += minOf(overlap * 30, 150)
            }
        }

        // 2. Language match (word-delimited token match so "Avengers" never matches "en", audit SHT-10)
        val stemTokens = stem.lowercase(Locale.ROOT)
            .split(Regex("[._ \\-()\\[\\]]+"))
            .filter { it.isNotBlank() }
            .toSet()

        val normalizedLang = preferredLanguage
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.substringBefore('-')
            ?.substringBefore('_')
            ?.takeIf { it.isNotBlank() }

        if (normalizedLang != null) {
            val aliases = LANGUAGE_ALIASES[normalizedLang] ?: setOf(normalizedLang)
            if (stemTokens.any { it in aliases }) {
                score += 200
            }
        }
        if (ENGLISH_TOKEN_REGEX.containsMatchIn(stem)) {
            score += 100
        }

        // 3. Slight preference for native Media3 cue formats over frame-based .sub when everything else ties
        if (ext == "srt" || ext == "vtt" || ext == "ass" || ext == "ssa") {
            score += 10
        }

        return score
    }

    private val NOISE_TOKENS = setOf(
        "1080p", "720p", "2160p", "480p", "x264", "x265", "h264", "h265", "hevc",
        "web", "webrip", "webdl", "bluray", "bdrip", "hdr", "mp4", "mkv", "avi", "srt", "sub", "ass", "vtt"
    )

    private fun tokenizeForMatching(text: String): Set<String> =
        text.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in NOISE_TOKENS }
            .toSet()

    /** Removes import folders (and loose files from older versions) that have not been touched for [STALE_IMPORT_MS]. */
    private fun pruneStaleImports(root: File) {
        val cutoff = System.currentTimeMillis() - STALE_IMPORT_MS
        root.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) child.deleteRecursively()
        }
    }
}
