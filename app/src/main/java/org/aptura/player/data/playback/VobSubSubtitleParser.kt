@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import android.graphics.Bitmap
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.util.Consumer
import androidx.media3.exoplayer.text.SubtitleDecoderFactory
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SimpleSubtitleDecoder
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.SubtitleDecoder
import androidx.media3.extractor.text.SubtitleParser
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Extends Media3's [DefaultSubtitleParserFactory]. SubRip goes through [LenientSubripParser], and the app reads embedded DVD VobSub (`application/vobsub`, MKV `S_VOBSUB`
 * and MP4 subpicture) with its own parser, so both Blu-ray PGS and DVD VobSub bitmap tracks render natively (audit
 * PROD-G5). Media3 has had a VobSub parser of its own since 1.6; ours stays until the two are compared on real discs.
 */
class ApturaSubtitleParserFactory(
    private val delegate: DefaultSubtitleParserFactory = DefaultSubtitleParserFactory()
) : SubtitleParser.Factory {

    override fun supportsFormat(format: Format): Boolean =
        delegate.supportsFormat(format) || format.sampleMimeType == MimeTypes.APPLICATION_VOBSUB

    override fun getCueReplacementBehavior(format: Format): Int =
        if (format.sampleMimeType == MimeTypes.APPLICATION_VOBSUB) {
            Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE
        } else {
            delegate.getCueReplacementBehavior(format)
        }

    override fun create(format: Format): SubtitleParser {
        if (format.sampleMimeType == MimeTypes.APPLICATION_VOBSUB) {
            return VobSubSubtitleParser(format.initializationData)
        }
        val parser = delegate.create(format)
        return if (format.sampleMimeType == MimeTypes.APPLICATION_SUBRIP) LenientSubripParser(parser) else parser
    }

    companion object {
        fun asDecoderFactory(
            parserFactory: SubtitleParser.Factory = ApturaSubtitleParserFactory()
        ): SubtitleDecoderFactory = object : SubtitleDecoderFactory {
            override fun supportsFormat(format: Format): Boolean =
                SubtitleDecoderFactory.DEFAULT.supportsFormat(format) || parserFactory.supportsFormat(format)

            override fun createDecoder(format: Format): SubtitleDecoder {
                // Media3's own factory would answer for the formats this app reads its own way, so those go first.
                val readHere = format.sampleMimeType == MimeTypes.APPLICATION_VOBSUB ||
                    format.sampleMimeType == MimeTypes.APPLICATION_SUBRIP
                if (!readHere && SubtitleDecoderFactory.DEFAULT.supportsFormat(format)) {
                    return SubtitleDecoderFactory.DEFAULT.createDecoder(format)
                }
                val parser = parserFactory.create(format)
                return object : SimpleSubtitleDecoder("ApturaSubtitleDecoder") {
                    override fun decode(data: ByteArray, length: Int, reset: Boolean): Subtitle {
                        if (reset) parser.reset()
                        return parser.parseToLegacySubtitle(data, 0, length)
                    }
                }
            }
        }
    }
}

/**
 * Pure-Kotlin DVD-Video Sub-Picture Unit (SPU) parser for embedded `application/vobsub` subtitle streams.
 * Bounds memory and control-sequence traversal so malformed or adversarial SPU packets fail closed without crashing.
 */
internal class VobSubSubtitleParser(
    initializationData: List<ByteArray>
) : SubtitleParser {

    private val planeWidth: Int
    private val planeHeight: Int
    private val paletteRgb: IntArray

    init {
        var parsedWidth = DEFAULT_PLANE_WIDTH
        var parsedHeight = DEFAULT_PLANE_HEIGHT
        val colors = DEFAULT_PALETTE.copyOf()

        val headerText = initializationData.joinToString("\n") { bytes ->
            runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault("")
        }
        for (rawLine in headerText.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("size:", ignoreCase = true)) {
                val dims = line.substringAfter(':').trim().lowercase()
                val w = dims.substringBefore('x', "").trim().toIntOrNull()
                val h = dims.substringAfter('x', "").trim().toIntOrNull()
                if (w != null && h != null && w in 16..8192 && h in 16..8192) {
                    parsedWidth = w
                    parsedHeight = h
                }
            } else if (line.startsWith("palette:", ignoreCase = true)) {
                val entries = line.substringAfter(':').split(',')
                entries.take(16).forEachIndexed { idx, token ->
                    val cleanHex = token.trim().removePrefix("#")
                    cleanHex.toIntOrNull(16)?.let { rgb ->
                        colors[idx] = rgb and 0xFFFFFF
                    }
                }
            }
        }
        planeWidth = parsedWidth
        planeHeight = parsedHeight
        paletteRgb = colors
    }

    override fun getCueReplacementBehavior(): Int = Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE

    override fun parse(
        data: ByteArray,
        offset: Int,
        length: Int,
        outputOptions: SubtitleParser.OutputOptions,
        output: Consumer<CuesWithTiming>
    ) {
        if (length < 4 || offset < 0 || offset + length > data.size) {
            output.accept(CuesWithTiming(emptyList(), C.TIME_UNSET, C.TIME_UNSET))
            return
        }
        val packet = maybeInflateZlib(data, offset, length)
        val parsed = decodeSpuPacket(packet)
        if (parsed == null) {
            output.accept(CuesWithTiming(emptyList(), C.TIME_UNSET, C.TIME_UNSET))
        } else {
            output.accept(CuesWithTiming(listOf(parsed.first), C.TIME_UNSET, parsed.second))
        }
    }

    private fun decodeSpuPacket(packet: ByteArray): Pair<Cue, Long>? {
        if (packet.size < 8) return null
        val declaredSize = readU16(packet, 0)
        val limit = if (declaredSize in 8..packet.size) declaredSize else packet.size
        val firstCtrlOffset = readU16(packet, 2)
        if (firstCtrlOffset !in 4 until limit) return null

        val colorIndices = intArrayOf(0, 1, 2, 3)
        val alphas = intArrayOf(0, 255, 255, 255)
        var left = -1
        var right = -1
        var top = -1
        var bottom = -1
        var evenOffset = -1
        var oddOffset = -1
        var hasDisplayCommand = false
        var startTicks = 0
        var stopTicks: Int? = null

        var seqOffset = firstCtrlOffset
        var guard = 0
        while (seqOffset in 4..(limit - 4) && guard++ < MAX_CONTROL_SEQUENCES) {
            val dateTicks = readU16(packet, seqOffset)
            val nextSeqOffset = readU16(packet, seqOffset + 2)
            var pos = seqOffset + 4
            cmdLoop@ while (pos < limit) {
                when (packet[pos++].toInt() and 0xFF) {
                    CMD_FSTA_DSP, CMD_STA_DSP -> {
                        if (!hasDisplayCommand) {
                            hasDisplayCommand = true
                            startTicks = dateTicks
                        }
                    }
                    CMD_STP_DSP -> {
                        if (hasDisplayCommand && stopTicks == null && dateTicks >= startTicks) {
                            stopTicks = dateTicks
                        }
                    }
                    CMD_SET_COLOR -> {
                        if (pos + 2 > limit) return null
                        val b0 = packet[pos++].toInt() and 0xFF
                        val b1 = packet[pos++].toInt() and 0xFF
                        colorIndices[3] = (b0 ushr 4) and 0x0F
                        colorIndices[2] = b0 and 0x0F
                        colorIndices[1] = (b1 ushr 4) and 0x0F
                        colorIndices[0] = b1 and 0x0F
                    }
                    CMD_SET_CONTR -> {
                        if (pos + 2 > limit) return null
                        val b0 = packet[pos++].toInt() and 0xFF
                        val b1 = packet[pos++].toInt() and 0xFF
                        alphas[3] = ((b0 ushr 4) and 0x0F) * 17
                        alphas[2] = (b0 and 0x0F) * 17
                        alphas[1] = ((b1 ushr 4) and 0x0F) * 17
                        alphas[0] = (b1 and 0x0F) * 17
                    }
                    CMD_SET_DAREA -> {
                        if (pos + 6 > limit) return null
                        val b0 = packet[pos++].toInt() and 0xFF
                        val b1 = packet[pos++].toInt() and 0xFF
                        val b2 = packet[pos++].toInt() and 0xFF
                        val b3 = packet[pos++].toInt() and 0xFF
                        val b4 = packet[pos++].toInt() and 0xFF
                        val b5 = packet[pos++].toInt() and 0xFF
                        left = (b0 shl 4) or (b1 ushr 4)
                        right = ((b1 and 0x0F) shl 8) or b2
                        top = (b3 shl 4) or (b4 ushr 4)
                        bottom = ((b4 and 0x0F) shl 8) or b5
                    }
                    CMD_SET_DSPXA -> {
                        if (pos + 4 > limit) return null
                        evenOffset = readU16(packet, pos)
                        oddOffset = readU16(packet, pos + 2)
                        pos += 4
                    }
                    CMD_CHG_COLCON -> {
                        if (pos + 2 > limit) return null
                        val paramLen = readU16(packet, pos)
                        if (paramLen < 2 || pos + paramLen > limit) return null
                        pos += paramLen
                    }
                    CMD_END -> break@cmdLoop
                    else -> break@cmdLoop
                }
            }
            if (nextSeqOffset <= seqOffset || nextSeqOffset >= limit) break
            seqOffset = nextSeqOffset
        }

        val width = right - left + 1
        val height = bottom - top + 1
        if (left < 0 || top < 0 || width !in 1..4096 || height !in 1..4096) return null
        if (width.toLong() * height.toLong() > MAX_BITMAP_PIXELS) return null
        if (evenOffset !in 4 until firstCtrlOffset || oddOffset !in 4 until firstCtrlOffset) return null
        if (alphas.all { it == 0 }) return null

        val argbLut = IntArray(4) { idx ->
            val rgb = paletteRgb[colorIndices[idx].coerceIn(0, 15)]
            (alphas[idx].coerceIn(0, 255) shl 24) or rgb
        }

        val pixels = IntArray(width * height)
        decodeFieldRows(
            packet = packet,
            startOffset = evenOffset,
            endLimit = firstCtrlOffset,
            width = width,
            height = height,
            startRow = 0,
            argbLut = argbLut,
            pixels = pixels
        )
        if (height > 1) {
            decodeFieldRows(
                packet = packet,
                startOffset = oddOffset,
                endLimit = firstCtrlOffset,
                width = width,
                height = height,
                startRow = 1,
                argbLut = argbLut,
                pixels = pixels
            )
        }

        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val effectivePlaneW = maxOf(planeWidth, right + 1).toFloat()
        val effectivePlaneH = maxOf(planeHeight, bottom + 1).toFloat()

        val cue = Cue.Builder()
            .setBitmap(bitmap)
            .setPosition(left.toFloat() / effectivePlaneW)
            .setPositionAnchor(Cue.ANCHOR_TYPE_START)
            .setLine(top.toFloat() / effectivePlaneH, Cue.LINE_TYPE_FRACTION)
            .setLineAnchor(Cue.ANCHOR_TYPE_START)
            .setSize(width.toFloat() / effectivePlaneW)
            .setBitmapHeight(height.toFloat() / effectivePlaneH)
            .build()

        val durationUs = stopTicks?.let { stop ->
            ((stop - startTicks).coerceAtLeast(1) * 1_024_000L) / 90L
        } ?: DEFAULT_VOBSUB_DURATION_US

        return cue to durationUs
    }

    private fun decodeFieldRows(
        packet: ByteArray,
        startOffset: Int,
        endLimit: Int,
        width: Int,
        height: Int,
        startRow: Int,
        argbLut: IntArray,
        pixels: IntArray
    ) {
        var bytePos = startOffset
        var lowNibble = false

        fun nextNibble(): Int {
            if (bytePos >= endLimit) return -1
            val b = packet[bytePos].toInt() and 0xFF
            return if (!lowNibble) {
                lowNibble = true
                (b ushr 4) and 0x0F
            } else {
                lowNibble = false
                bytePos++
                b and 0x0F
            }
        }

        fun alignToByte() {
            if (lowNibble) {
                lowNibble = false
                bytePos++
            }
        }

        var row = startRow
        while (row < height && bytePos < endLimit) {
            var x = 0
            while (x < width) {
                val n0 = nextNibble()
                if (n0 < 0) return
                val code: Int = if (n0 >= 0x4) {
                    n0
                } else {
                    val n1 = nextNibble()
                    if (n1 < 0) return
                    val two = (n0 shl 4) or n1
                    if (two >= 0x10) {
                        two
                    } else {
                        val n2 = nextNibble()
                        if (n2 < 0) return
                        val three = (two shl 4) or n2
                        if (three >= 0x040) {
                            three
                        } else {
                            val n3 = nextNibble()
                            if (n3 < 0) return
                            (three shl 4) or n3
                        }
                    }
                }
                val rawRun = code ushr 2
                val colorIdx = code and 0x03
                val runLength = if (rawRun == 0) (width - x) else minOf(rawRun, width - x)
                val argb = argbLut[colorIdx]
                val rowBase = row * width
                for (i in 0 until runLength) {
                    pixels[rowBase + x + i] = argb
                }
                x += runLength
            }
            alignToByte()
            row += 2
        }
    }

    private fun maybeInflateZlib(data: ByteArray, offset: Int, length: Int): ByteArray {
        if (length >= 2) {
            val b0 = data[offset].toInt() and 0xFF
            val b1 = data[offset + 1].toInt() and 0xFF
            val looksLikeZlib = (b0 and 0x0F) == 0x08 && ((b0 shl 8) + b1) % 31 == 0
            if (looksLikeZlib) {
                val inflater = Inflater()
                try {
                    inflater.setInput(data, offset, length)
                    val out = ByteArrayOutputStream(minOf(length * 2, 64 * 1024))
                    val buf = ByteArray(8192)
                    var total = 0
                    while (!inflater.finished()) {
                        val n = inflater.inflate(buf)
                        if (n == 0) {
                            if (inflater.needsInput() || inflater.needsDictionary()) break
                        } else {
                            total += n
                            if (total > MAX_INFLATED_BYTES) return data.copyOfRange(offset, offset + length)
                            out.write(buf, 0, n)
                        }
                    }
                    if (total >= 8) return out.toByteArray()
                } catch (_: DataFormatException) {
                    // Not zlib-compressed; parse raw bytes below.
                } finally {
                    inflater.end()
                }
            }
        }
        return data.copyOfRange(offset, offset + length)
    }

    private fun readU16(bytes: ByteArray, index: Int): Int =
        ((bytes[index].toInt() and 0xFF) shl 8) or (bytes[index + 1].toInt() and 0xFF)

    companion object {
        private const val DEFAULT_PLANE_WIDTH = 720
        private const val DEFAULT_PLANE_HEIGHT = 480
        private const val DEFAULT_VOBSUB_DURATION_US = 5_000_000L
        private const val MAX_CONTROL_SEQUENCES = 64
        private const val MAX_BITMAP_PIXELS = 4_194_304L
        private const val MAX_INFLATED_BYTES = 4 * 1024 * 1024

        private const val CMD_FSTA_DSP = 0x00
        private const val CMD_STA_DSP = 0x01
        private const val CMD_STP_DSP = 0x02
        private const val CMD_SET_COLOR = 0x03
        private const val CMD_SET_CONTR = 0x04
        private const val CMD_SET_DAREA = 0x05
        private const val CMD_SET_DSPXA = 0x06
        private const val CMD_CHG_COLCON = 0x07
        private const val CMD_END = 0xFF

        private val DEFAULT_PALETTE = intArrayOf(
            0x000000, 0xFFFFFF, 0x808080, 0xC0C0C0,
            0xFFFF00, 0xFF0000, 0x00FF00, 0x0000FF,
            0x00FFFF, 0xFF00FF, 0x404040, 0x800000,
            0x008000, 0x000080, 0x808000, 0x800080
        )
    }
}
