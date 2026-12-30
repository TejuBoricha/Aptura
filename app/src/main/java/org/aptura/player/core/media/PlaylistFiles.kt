package org.aptura.player.core.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Reads and writes the playlist files the person picks (launch audit ADD-02). Call off the main thread. */
object PlaylistFiles {

    class PickedFile(val name: String, val text: String)

    /** A playlist is a few lines of text. Anything larger is some other file, picked by mistake. */
    internal const val MAX_BYTES = 2 * 1024 * 1024

    private const val DEFAULT_NAME = "Playlist"

    @Throws(IOException::class)
    fun read(context: Context, uri: Uri): PickedFile {
        val bytes = context.contentResolver.openInputStream(uri)?.use(::readLimited) ?: throw IOException("No stream")
        return PickedFile(displayName(context, uri)?.substringBeforeLast('.')?.trim().orEmpty().ifEmpty { DEFAULT_NAME }, decode(bytes))
    }

    @Throws(IOException::class)
    fun write(context: Context, uri: Uri, text: String) {
        // "wt" empties the file first, so a longer old playlist leaves no tail behind.
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No stream")
        stream.use { it.write(text.encodeToByteArray()) }
    }

    /** `.m3u8` says that the text is UTF-8, which plain `.m3u` leaves open. */
    fun fileNameFor(playlistName: String): String {
        val safe = playlistName.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").trim().take(MAX_NAME)
        return "${safe.ifEmpty { DEFAULT_NAME }}.m3u8"
    }

    internal fun readLimited(stream: InputStream): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) return bytes.toByteArray()
            bytes.write(buffer, 0, count)
            if (bytes.size() > MAX_BYTES) throw IOException("Too large for a playlist")
        }
    }

    /** Old `.m3u` files are often not UTF-8; text that is not valid UTF-8 is read as Latin-1, which any bytes are. */
    internal fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, Charsets.ISO_8859_1)
    }

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private const val MAX_NAME = 80
}
