package org.aptura.player.domain.playlist

/** A video as a playlist file names it. */
data class M3uEntry(
    /** A path or an address, exactly as written. */
    val location: String,
    val title: String = "",
    val durationMs: Long = 0L
)

/** A video of the library, as an M3U file can name it. */
data class LibraryFile(
    val uri: String,
    /** Folder and file name, such as `/storage/emulated/0/Movies/Film.mkv`. */
    val path: String
)

/**
 * Reads and writes M3U, the plain text playlist that nearly every player understands (launch audit ADD-02).
 *
 * A file names videos by path, and the same video rarely has the same path in two places. So a video is found by its
 * file name first, and the folders before it only decide between several of that name.
 */
object M3uPlaylist {

    private const val HEADER = "#EXTM3U"
    private const val NAME = "#PLAYLIST:"
    private const val INFO = "#EXTINF:"

    class Content(val name: String?, val entries: List<M3uEntry>)

    fun parse(text: String): Content {
        var name: String? = null
        var info: String? = null
        val entries = mutableListOf<M3uEntry>()
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith(NAME, ignoreCase = true) ->
                    name = line.substring(NAME.length).trim().takeIf { it.isNotEmpty() }
                line.startsWith(INFO, ignoreCase = true) -> info = line.substring(INFO.length)
                line.startsWith("#") -> Unit
                else -> {
                    // "123 key=value,Title": the seconds end at the first space or comma.
                    val seconds = info?.takeWhile { it != ',' && it != ' ' }?.toDoubleOrNull() ?: 0.0
                    entries += M3uEntry(
                        location = line,
                        title = info?.substringAfter(',', "")?.trim().orEmpty(),
                        durationMs = if (seconds > 0.0) (seconds * 1000).toLong() else 0L
                    )
                    info = null
                }
            }
        }
        return Content(name, entries)
    }

    fun write(name: String, entries: List<M3uEntry>): String = buildString {
        append(HEADER).append('\n')
        append(NAME).append(oneLine(name)).append('\n')
        for (entry in entries) {
            val seconds = if (entry.durationMs > 0L) (entry.durationMs + 500L) / 1000L else -1L
            append(INFO).append(seconds).append(',').append(oneLine(entry.title)).append('\n')
            append(oneLine(entry.location)).append('\n')
        }
    }

    /** The library's URI for each entry, in the file's order; null where the library has no such video. */
    fun match(entries: List<M3uEntry>, library: List<LibraryFile>): List<String?> {
        val byUri = library.associateBy { it.uri }
        val byName = library.groupBy { segments(it.path).lastOrNull().orEmpty() }
        return entries.map { entry ->
            byUri[entry.location]?.uri ?: run {
                val wanted = segments(pathOf(entry.location))
                val candidates = wanted.lastOrNull()?.let { byName[it] }.orEmpty()
                candidates.maxByOrNull { commonEnd(segments(it.path), wanted) }?.uri
            }
        }
    }

    /** `file:///storage/My%20Films/a.mkv` as a path. A plain path may hold a real `%`, so it is left alone. */
    private fun pathOf(location: String): String =
        if (location.startsWith("file:", ignoreCase = true)) percentDecoded(location.substring("file:".length)) else location

    private fun segments(path: String): List<String> =
        path.split('/', '\\').filter { it.isNotEmpty() && it != "." }.map { it.lowercase() }

    private fun commonEnd(a: List<String>, b: List<String>): Int =
        a.asReversed().zip(b.asReversed()).takeWhile { (x, y) -> x == y }.size

    private fun percentDecoded(text: String): String {
        val bytes = ArrayList<Byte>(text.length)
        var i = 0
        while (i < text.length) {
            val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) {
                bytes += code.toByte()
                i += 3
            } else {
                val end = if (text[i].isHighSurrogate() && i + 1 < text.length) i + 2 else i + 1
                text.substring(i, end).encodeToByteArray().forEach { bytes += it }
                i = end
            }
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun oneLine(text: String): String = text.replace('\r', ' ').replace('\n', ' ').trim()
}
