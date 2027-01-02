package org.aptura.player.core.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.Charset
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

sealed class SubtitleValidationResult {
    data class Valid(
        val displayName: String,
        val mimeType: String,
        val formatDescription: String,
        val validatedUri: Uri? = null
    ) : SubtitleValidationResult()

    data class Invalid(
        val reason: String
    ) : SubtitleValidationResult()
}

/**
 * Defensive validator for external subtitle file importation.
 * Supports direct subtitle files (.srt, .vtt, .ass, .ssa, .sub, .ttml, .dfxp) and subtitle-packed .zip archives.
 * Defends against binary injection and normalizes non-standard charsets (UTF-16, UTF-8-BOM, Windows-1252).
 */
object SubtitleFileValidator {

    private const val MAX_SUBTITLE_BYTES = 20 * 1024 * 1024 // 20 MB ceiling prevents OOM on mislabeled huge files

    private val REJECTED_EXTENSIONS = mapOf(
        "png" to R.string.subtitle_type_image_file,
        "jpg" to R.string.subtitle_type_image_file,
        "jpeg" to R.string.subtitle_type_image_file,
        "webp" to R.string.subtitle_type_image_file,
        "gif" to R.string.subtitle_type_image_file,
        "bmp" to R.string.subtitle_type_image_file,
        "mp4" to R.string.subtitle_type_video_file,
        "mkv" to R.string.subtitle_type_video_file,
        "avi" to R.string.subtitle_type_video_file,
        "mov" to R.string.subtitle_type_video_file,
        "webm" to R.string.subtitle_type_video_file,
        "mp3" to R.string.subtitle_type_audio_file,
        "wav" to R.string.subtitle_type_audio_file,
        "flac" to R.string.subtitle_type_audio_file,
        "m4a" to R.string.subtitle_type_audio_file,
        "pdf" to R.string.subtitle_type_pdf_document,
        "apk" to R.string.subtitle_type_android_package,
        "rar" to R.string.subtitle_type_rar_archive,
        "7z" to R.string.subtitle_type_7_zip_archive,
        "tar" to R.string.subtitle_type_tar_archive
    )

    @JvmOverloads
    fun validate(
        context: Context,
        uri: Uri,
        overrideCharset: Charset? = null,
        preferredVideoTitle: String? = null
    ): SubtitleValidationResult {
        // 1. Resolve real display name from ContentResolver or URI
        val resolvedName = resolveDisplayName(context, uri)
        val extension = resolvedName.substringAfterLast('.', "").lowercase()

        // 2. Check for Zip Archive Support
        val contentMime = try {
            context.contentResolver.getType(uri)
        } catch (_: Throwable) {
            null
        }

        val isZip = extension == "zip" || contentMime == "application/zip" || contentMime == "application/x-zip-compressed"
        if (isZip) {
            return when (val zipResult = SubtitleZipExtractor.extractSubtitleFromZip(context, uri, preferredVideoTitle)) {
                is ZipExtractionResult.Success -> {
                    val extracted = zipResult.extractedFile
                    if (!extracted.exists() || extracted.length() == 0L) {
                        return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_extracted_subtitle_file_from_zip_is))
                    }
                    val rawCheckBytes = try {
                        val buf = ByteArray(minOf(extracted.length().toInt(), 512))
                        java.io.FileInputStream(extracted).use { it.read(buf) }
                        buf
                    } catch (_: IOException) {
                        ByteArray(0)
                    }
                    if (rawCheckBytes.isNotEmpty() && isBinaryOrImage(rawCheckBytes, rawCheckBytes.size)) {
                        return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_extracted_file_contains_binary_data_not, zipResult.entryName))
                    }
                    val normalizedFile = SubtitleCharsetNormalizer.normalizeToUtf8(zipResult.extractedFile, context.cacheDir, overrideCharset)
                    if (zipResult.entryName.endsWith(".sub", ignoreCase = true) && !hasSubripCues(normalizedFile)) {
                        return SubtitleValidationResult.Invalid(
                            AppText.get(R.string.subtitle_unsupported_sub_format_only_microdvd_text, zipResult.entryName)
                        )
                    }
                    SubtitleValidationResult.Valid(
                        displayName = zipResult.entryName,
                        mimeType = zipResult.mimeType,
                        formatDescription = AppText.get(R.string.subtitle_extracted_from_zip),
                        validatedUri = Uri.fromFile(normalizedFile)
                    )
                }
                is ZipExtractionResult.Failure -> {
                    SubtitleValidationResult.Invalid(zipResult.reason)
                }
            }
        }

        if (contentMime != null) {
            when {
                contentMime.startsWith("image/") -> {
                    return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_file_is_an_image_please, resolvedName))
                }
                contentMime.startsWith("video/") -> {
                    return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_file_is_a_video_please, resolvedName))
                }
                contentMime.startsWith("audio/") -> {
                    return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_file_is_an_audio_track, resolvedName))
                }
                contentMime == "application/pdf" -> {
                    return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_file_is_a_pdf_document, resolvedName))
                }
            }
        }

        // 3. Check Extension
        REJECTED_EXTENSIONS[extension]?.let { typeId ->
            val typeDesc = AppText.get(typeId)
            return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_cannot_import_please_select_a_srt, typeDesc, resolvedName))
        }

        // 4. Inspect file header / magic bytes (detect binary files masquerading as text)
        val rawBytes: ByteArray = try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_cannot_open_file_stream_for, resolvedName))
            stream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var totalRead = 0
                while (true) {
                    val read = s.read(buf)
                    if (read == -1) break
                    totalRead += read
                    if (totalRead > MAX_SUBTITLE_BYTES) {
                        return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_file_exceeds_the_20_mb, resolvedName))
                    }
                    out.write(buf, 0, read)
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) {
                    return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_subtitle_file_is_empty, resolvedName))
                }
                val checkLen = minOf(bytes.size, 512)
                bitmapSubtitleImportNotice(bytes, checkLen, extension, resolvedName)?.let { notice ->
                    return SubtitleValidationResult.Invalid(notice)
                }
                if (isBinaryOrImage(bytes, checkLen)) {
                    return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_selected_file_contains_binary_or_image, resolvedName))
                }
                bytes
            }
        } catch (e: Exception) {
            return SubtitleValidationResult.Invalid(AppText.get(R.string.subtitle_unable_to_read_file, e.message ?: AppText.get(R.string.subtitle_access_denied)))
        }

        // 5. Normalize non-UTF-8 / BOM-prefixed subtitle files so Media3 parsers receive clean UTF-8
        val normalizedFile = try {
            SubtitleCharsetNormalizer.normalizeBytesToUtf8File(rawBytes, resolvedName, context.cacheDir, overrideCharset)
        } catch (_: Throwable) {
            null
        }
        val effectiveUri = normalizedFile?.let { Uri.fromFile(it) } ?: uri

        // 6. Determine Media3 MIME type and format description
        val (mimeType, formatDesc) = when (extension) {
            "vtt" -> Pair("text/vtt", "WebVTT")
            "ass", "ssa" -> Pair("text/x-ssa", "SubStation Alpha")
            "srt" -> Pair("application/x-subrip", "SubRip (SRT)")
            "sub" -> {
                if (normalizedFile == null || !hasSubripCues(normalizedFile)) {
                    return SubtitleValidationResult.Invalid(
                        AppText.get(R.string.subtitle_unsupported_sub_format_only_microdvd_text, resolvedName)
                    )
                }
                Pair("application/x-subrip", "MicroDVD")
            }
            "ttml", "dfxp" -> Pair("application/ttml+xml", "Timed Text Markup Language (TTML)")
            else -> {
                // If extension is not explicitly one of .srt/.vtt/.ass/.ssa/.sub/.ttml/.dfxp
                // sniff content from the already-read buffer (or normalized UTF-8 file) without re-opening SAF (audit SHT-23).
                sniffSubtitleFormat(rawBytes, normalizedFile) ?: return SubtitleValidationResult.Invalid(
                    AppText.get(R.string.subtitle_unsupported_file_extension_supported_subtitle, extension)
                )
            }
        }

        return SubtitleValidationResult.Valid(
            displayName = resolvedName,
            mimeType = mimeType,
            formatDescription = formatDesc,
            validatedUri = effectiveUri
        )
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        try {
            if (uri.scheme == "content") {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex != -1) {
                            val name = cursor.getString(nameIndex)
                            if (!name.isNullOrBlank()) {
                                return name
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}

        // Fallback: URL-decode the last path segment
        val segment = uri.lastPathSegment
        if (!segment.isNullOrBlank()) {
            return try {
                val decoded = URLDecoder.decode(segment, "UTF-8")
                decoded.substringAfterLast('/')
            } catch (_: IllegalArgumentException) {
                segment.substringAfterLast('/')
            }
        }

        return AppText.get(R.string.common_external_subtitle)
    }

    internal fun isPgsSupData(buffer: ByteArray, length: Int, extension: String = ""): Boolean {
        if (extension == "sup" || extension == "pgs") return true
        // Blu-ray PGS segments begin with "PG" (0x50 0x47), 8 bytes of PTS/DTS, and a segment type (0x14..0x17 or 0x80).
        if (length >= 13 && buffer[0] == 0x50.toByte() && buffer[1] == 0x47.toByte()) {
            val segType = buffer[10].toInt() and 0xFF
            return segType == 0x14 || segType == 0x15 || segType == 0x16 || segType == 0x17 || segType == 0x80
        }
        return false
    }

    internal fun isVobSubIdxData(buffer: ByteArray, length: Int, extension: String = ""): Boolean {
        if (extension == "idx") return true
        if (length < 18) return false
        val prefix = String(buffer, 0, minOf(length, 64), Charsets.US_ASCII).trimStart('\uFEFF', ' ', '\t')
        return prefix.startsWith("# VobSub index file", ignoreCase = true)
    }

    internal fun isVobSubMpegPack(buffer: ByteArray, length: Int): Boolean =
        length >= 4 &&
            buffer[0] == 0x00.toByte() &&
            buffer[1] == 0x00.toByte() &&
            buffer[2] == 0x01.toByte() &&
            buffer[3] == 0xBA.toByte()

    internal fun bitmapSubtitleImportNotice(
        buffer: ByteArray,
        length: Int,
        extension: String,
        displayName: String
    ): String? = when {
        isPgsSupData(buffer, length, extension) ->
            AppText.get(R.string.subtitle_blu_ray_pgs_is_an_image, displayName)
        isVobSubIdxData(buffer, length, extension) || (extension == "sub" && isVobSubMpegPack(buffer, length)) ->
            AppText.get(R.string.subtitle_dvd_vobsub_is_an_image_based, displayName)
        else -> null
    }

    fun isBinaryOrImage(buffer: ByteArray, length: Int): Boolean {
        // PNG magic: 89 50 4E 47
        if (length >= 4 && buffer[0] == 0x89.toByte() && buffer[1] == 0x50.toByte() && buffer[2] == 0x4E.toByte() && buffer[3] == 0x47.toByte()) return true
        // JPEG magic: FF D8 FF
        if (length >= 3 && buffer[0] == 0xFF.toByte() && buffer[1] == 0xD8.toByte() && buffer[2] == 0xFF.toByte()) return true
        // GIF magic: GIF8
        if (length >= 4 && buffer[0] == 'G'.code.toByte() && buffer[1] == 'I'.code.toByte() && buffer[2] == 'F'.code.toByte() && buffer[3] == '8'.code.toByte()) return true
        // WebP magic: RIFF....WEBP
        if (length >= 12 && buffer[0] == 'R'.code.toByte() && buffer[1] == 'I'.code.toByte() && buffer[2] == 'F'.code.toByte() && buffer[3] == 'F'.code.toByte()) return true
        // PDF magic: %PDF
        if (length >= 4 && buffer[0] == '%'.code.toByte() && buffer[1] == 'P'.code.toByte() && buffer[2] == 'D'.code.toByte() && buffer[3] == 'F'.code.toByte()) return true
        // ZIP/APK/JAR magic: PK\x03\x04
        if (length >= 4 && buffer[0] == 'P'.code.toByte() && buffer[1] == 'K'.code.toByte() && buffer[2] == 0x03.toByte() && buffer[3] == 0x04.toByte()) return true

        // UTF-16 and UTF-32 text files (with or without BOM) naturally contain 0x00 padding bytes.
        if (SubtitleCharsetNormalizer.isUtf16OrUtf32(buffer, length)) {
            return false
        }

        // Check for high concentration of non-printable control characters (excluding whitespace \t, \n, \r)
        var nonPrintableCount = 0
        for (i in 0 until minOf(length, 128)) {
            val b = buffer[i].toInt() and 0xFF
            if (b == 0) return true // Null byte in non-UTF-16 text subtitle indicates binary file
            if (b < 32 && b != 9 && b != 10 && b != 13) {
                nonPrintableCount++
            }
        }
        return nonPrintableCount > 5
    }

    internal fun sniffSubtitleFormat(rawBytes: ByteArray, normalizedFile: java.io.File? = null): Pair<String, String>? {
        return try {
            val firstFewLines = if (normalizedFile != null && normalizedFile.isFile) {
                normalizedFile.bufferedReader(Charsets.UTF_8).use { reader ->
                    (1..10).mapNotNull { reader.readLine() }.joinToString("\n")
                }
            } else {
                val sampleLen = minOf(rawBytes.size, 4096)
                java.io.ByteArrayInputStream(rawBytes, 0, sampleLen).bufferedReader(Charsets.UTF_8).use { reader ->
                    (1..10).mapNotNull { reader.readLine() }.joinToString("\n")
                }
            }
            when {
                firstFewLines.contains("WEBVTT", ignoreCase = true) -> Pair("text/vtt", "WebVTT")
                firstFewLines.contains("[Script Info]", ignoreCase = true) -> Pair("text/x-ssa", "SubStation Alpha")
                firstFewLines.contains("<tt", ignoreCase = true) -> Pair("application/ttml+xml", "Timed Text Markup Language (TTML)")
                firstFewLines.contains("-->") -> Pair("application/x-subrip", "SubRip (SRT)")
                SubtitleCharsetNormalizer.isMicroDvd(firstFewLines) -> Pair("application/x-subrip", "MicroDVD")
                else -> null
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun hasSubripCues(file: java.io.File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        return try {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                (1..25).any { reader.readLine()?.contains("-->") == true }
            }
        } catch (_: IOException) {
            false
        }
    }
}
