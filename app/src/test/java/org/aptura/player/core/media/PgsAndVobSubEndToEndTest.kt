@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.view.View
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.ui.SubtitleView
import androidx.test.core.app.ApplicationProvider
import org.aptura.player.data.playback.ApturaSubtitleParserFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Audit PROD-G5: End-to-end verification of Blu-ray PGS (`application/pgs`) and DVD VobSub (`application/vobsub`)
 * bitmap subtitle decoding and rendering through [ApturaSubtitleParserFactory] + [SubtitleView], plus honest
 * disclosures when users pick standalone `.sup`, `.idx`, or binary VobSub `.sub` files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PgsAndVobSubEndToEndTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun bluRayPgsSample_decodesThroughApturaSubtitleFactoryAndRendersBitmapOnSubtitleView() {
        val factory = ApturaSubtitleParserFactory()
        val format = Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_PGS).build()
        assertTrue("ApturaSubtitleParserFactory must support application/pgs", factory.supportsFormat(format))

        val parser = factory.create(format)
        val pgsSample = buildValidPgsDisplaySet(width = 8, height = 4)
        val emitted = mutableListOf<CuesWithTiming>()
        parser.parse(pgsSample, 0, pgsSample.size, SubtitleParser.OutputOptions.allCues()) { emitted += it }

        assertTrue("PGS display set must emit at least one cue", emitted.isNotEmpty())
        val cue = emitted.flatMap { it.cues }.firstOrNull { it.bitmap != null }
        assertNotNull("Decoded PGS cue must carry a rendered bitmap", cue)
        val bitmap = cue!!.bitmap!!
        assertEquals(8, bitmap.width)
        assertEquals(4, bitmap.height)
        assertTrue("Decoded PGS bitmap must contain opaque pixels", Color.alpha(bitmap.getPixel(4, 2)) > 200)

        assertTrue("SubtitleView must paint the PGS bitmap cue onto its canvas", rendersNonEmptyOnSubtitleView(cue))
    }

    @Test
    fun dvdVobSubSample_decodesRawAndZlibPackets_honorsStopDuration_andRendersOnSubtitleView() {
        val idxHeader = (
            "size: 64x32\n" +
                "palette: 000000, ffffff, 808080, ff0000, 00ff00, 0000ff, ffff00, ff00ff, " +
                "00ffff, 404040, c0c0c0, 800000, 008000, 000080, 808000, 800080\n"
            ).toByteArray(Charsets.UTF_8)

        val factory = ApturaSubtitleParserFactory()
        val format = Format.Builder()
            .setSampleMimeType(MimeTypes.APPLICATION_VOBSUB)
            .setInitializationData(listOf(idxHeader))
            .build()
        assertTrue("ApturaSubtitleParserFactory must support application/vobsub", factory.supportsFormat(format))
        assertTrue(
            "DecoderFactory bridge must also support application/vobsub",
            ApturaSubtitleParserFactory.asDecoderFactory(factory).supportsFormat(format)
        )

        val parser = factory.create(format)
        val spuPacket = buildValidVobSubSpuPacketWithStop(stopDateTicks = 180)
        val emitted = mutableListOf<CuesWithTiming>()
        parser.parse(spuPacket, 0, spuPacket.size, SubtitleParser.OutputOptions.allCues()) { emitted += it }

        assertEquals(1, emitted.size)
        val timed = emitted.single()
        // 180 ticks * 1_024_000 / 90 = 2_048_000 us (~2.048 s)
        assertEquals(2_048_000L, timed.durationUs)
        val cue = timed.cues.single()
        val bitmap = checkNotNull(cue.bitmap)
        assertEquals(8, bitmap.width)
        assertEquals(4, bitmap.height)
        assertTrue("Decoded VobSub bitmap must contain opaque white pixels", Color.alpha(bitmap.getPixel(3, 1)) > 200)
        assertEquals(0xFFFFFF, bitmap.getPixel(3, 1) and 0xFFFFFF)

        // Zlib-compressed MKV S_VOBSUB sample (ContentCompAlgo = 0) must inflate and decode identically
        val zlibPacket = zlibCompress(spuPacket)
        val zlibEmitted = mutableListOf<CuesWithTiming>()
        parser.parse(zlibPacket, 0, zlibPacket.size, SubtitleParser.OutputOptions.allCues()) { zlibEmitted += it }
        assertEquals(1, zlibEmitted.single().cues.size)
        assertNotNull(zlibEmitted.single().cues.single().bitmap)

        // Malformed / cyclic control-offset SPU packets must fail closed (empty cue list, no hang or crash)
        val malformed = byteArrayOf(0x00, 0x10, 0x00, 0x04, 0x00, 0x00, 0x00, 0x04, 0x05, 0x01)
        val malformedEmitted = mutableListOf<CuesWithTiming>()
        parser.parse(malformed, 0, malformed.size, SubtitleParser.OutputOptions.allCues()) { malformedEmitted += it }
        assertTrue(malformedEmitted.single().cues.isEmpty())

        assertTrue("SubtitleView must paint the VobSub bitmap cue onto its canvas", rendersNonEmptyOnSubtitleView(cue))
    }

    @Test
    fun standaloneSupIdxAndVobSubFiles_explainEmbeddedSupportInsteadOfGenericBinaryError() {
        val supFile = temporaryFolder.newFile("Movie.2024.en.sup").apply {
            writeBytes(byteArrayOf(0x50, 0x47, 0, 0, 0, 0, 0, 0, 0, 0, 0x16, 0x00, 0x00))
        }
        val idxFile = temporaryFolder.newFile("Movie.2024.en.idx").apply {
            writeText("# VobSub index file, v7 (do not modify this line!)\nsize: 720x480\n")
        }
        val vobSubFile = temporaryFolder.newFile("Movie.2024.en.sub").apply {
            writeBytes(byteArrayOf(0x00, 0x00, 0x01, 0xBA.toByte(), 0x44, 0x00, 0x04, 0x00))
        }

        val supResult = SubtitleFileValidator.validate(context, Uri.fromFile(supFile))
        assertTrue(supResult is SubtitleValidationResult.Invalid)
        assertTrue((supResult as SubtitleValidationResult.Invalid).reason.contains("Blu-ray PGS"))
        assertTrue(supResult.reason.contains("Embedded PGS tracks inside MKV"))

        val idxResult = SubtitleFileValidator.validate(context, Uri.fromFile(idxFile))
        assertTrue(idxResult is SubtitleValidationResult.Invalid)
        assertTrue((idxResult as SubtitleValidationResult.Invalid).reason.contains("DVD VobSub"))

        val subResult = SubtitleFileValidator.validate(context, Uri.fromFile(vobSubFile))
        assertTrue(subResult is SubtitleValidationResult.Invalid)
        assertTrue((subResult as SubtitleValidationResult.Invalid).reason.contains("DVD VobSub"))
    }

    @Test
    fun zipWithVobSubOnlyDisclosesLimitation_andMixedZipPrefersTextSubtitleOverBinaryVobSub() {
        val vobSubPackHeader = byteArrayOf(0x00, 0x00, 0x01, 0xBA.toByte(), 0x44, 0x00, 0x04, 0x00)
        val idxContent = "# VobSub index file, v7\nsize: 720x480\n".toByteArray(Charsets.UTF_8)

        val bitmapOnlyZip = buildZip(
            linkedMapOf(
                "Film.S01E01.en.idx" to idxContent,
                "Film.S01E01.en.sub" to vobSubPackHeader
            )
        )
        val bitmapOnlyResult = SubtitleZipExtractor.extractSubtitleFromStream(
            context = context,
            inputStream = ByteArrayInputStream(bitmapOnlyZip),
            preferredVideoTitle = "Film.S01E01.mkv",
            preferredLanguage = "en"
        )
        assertTrue(bitmapOnlyResult is ZipExtractionResult.Failure)
        assertTrue((bitmapOnlyResult as ZipExtractionResult.Failure).reason.contains("Blu-ray PGS or DVD VobSub"))

        val srtBytes = "1\n00:00:01,000 --> 00:00:04,000\nHello from text SRT\n".toByteArray(Charsets.UTF_8)
        val mixedZipFile = temporaryFolder.newFile("mixed_pack.zip").apply {
            writeBytes(
                buildZip(
                    linkedMapOf(
                        "Film.S01E01.en.idx" to idxContent,
                        "Film.S01E01.en.sub" to vobSubPackHeader,
                        "captions.srt" to srtBytes
                    )
                )
            )
        }
        val mixedValidation = SubtitleFileValidator.validate(
            context = context,
            uri = Uri.fromFile(mixedZipFile),
            preferredVideoTitle = "Film.S01E01.mkv"
        )
        assertTrue("Expected valid SRT extraction from mixed archive, got $mixedValidation", mixedValidation is SubtitleValidationResult.Valid)
        assertEquals("captions.srt", (mixedValidation as SubtitleValidationResult.Valid).displayName)
    }

    private fun rendersNonEmptyOnSubtitleView(cue: Cue): Boolean {
        val subtitleView = SubtitleView(context)
        subtitleView.setCues(listOf(cue))
        val widthSpec = View.MeasureSpec.makeMeasureSpec(128, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(72, View.MeasureSpec.EXACTLY)
        subtitleView.measure(widthSpec, heightSpec)
        subtitleView.layout(0, 0, 128, 72)

        val target = Bitmap.createBitmap(128, 72, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        subtitleView.draw(canvas)

        for (y in 0 until target.height) {
            for (x in 0 until target.width) {
                if (target.getPixel(x, y) != 0) return true
            }
        }
        return false
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater()
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(256)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun buildValidPgsDisplaySet(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()

        fun writeSegment(type: Int, payload: ByteArray) {
            out.write(type)
            out.write((payload.size ushr 8) and 0xFF)
            out.write(payload.size and 0xFF)
            out.write(payload)
        }

        writeSegment(0x14, byteArrayOf(0x00, 0x00, 0x01, 235.toByte(), 128.toByte(), 128.toByte(), 255.toByte()))

        val rle = ByteArrayOutputStream()
        repeat(height) {
            repeat(width) { rle.write(0x01) }
            rle.write(0x00)
            rle.write(0x00)
        }
        val rleBytes = rle.toByteArray()
        val dataLen = 4 + rleBytes.size
        val ods = ByteArrayOutputStream().apply {
            write(0x00); write(0x00)
            write(0x00)
            write(0xC0)
            write((dataLen ushr 16) and 0xFF)
            write((dataLen ushr 8) and 0xFF)
            write(dataLen and 0xFF)
            write((width ushr 8) and 0xFF); write(width and 0xFF)
            write((height ushr 8) and 0xFF); write(height and 0xFF)
            write(rleBytes)
        }.toByteArray()
        writeSegment(0x15, ods)

        val pcs = byteArrayOf(
            0x00, 0x80.toByte(),
            0x00, 0x48,
            0x10,
            0x00, 0x01,
            0x80.toByte(),
            0x00,
            0x00,
            0x01,
            0x00, 0x00,
            0x00,
            0x00,
            0x00, 0x10,
            0x00, 0x30
        )
        writeSegment(0x16, pcs)
        writeSegment(0x80, ByteArray(0))
        return out.toByteArray()
    }

    /** Synthesizes a valid 42-byte DVD SPU packet with both start (seq 0 at offset 12) and stop (seq 1 at offset 36). */
    private fun buildValidVobSubSpuPacketWithStop(stopDateTicks: Int): ByteArray = byteArrayOf(
        0x00, 0x2A, // total SPU packet size = 42 bytes
        0x00, 0x0C, // first control sequence offset = 12
        // Even field RLE (offset 4, 2 rows of 8 pixels)
        0x99.toByte(), 0x99.toByte(), 0x99.toByte(), 0x99.toByte(),
        // Odd field RLE (offset 8, 2 rows of 8 pixels)
        0x99.toByte(), 0x99.toByte(), 0x99.toByte(), 0x99.toByte(),
        // Control sequence 0 at offset 12 (24 bytes -> next at offset 36 = 0x0024)
        0x00, 0x00, // start date = 0
        0x00, 0x24, // next control sequence offset = 36
        0x03, 0x11, 0x11, // SET_COLOR: all indices -> palette entry 1 (#FFFFFF)
        0x04, 0xFF.toByte(), 0xFF.toByte(), // SET_CONTR: full alpha
        0x05, 0x00, 0x40, 0x0B, 0x00, 0x40, 0x07, // SET_DAREA: x = 4..11 (w=8), y = 4..7 (h=4)
        0x06, 0x00, 0x04, 0x00, 0x08, // SET_DSPXA: even = 4, odd = 8
        0x01, // STA_DSP
        0xFF.toByte(), // CMD_END
        // Control sequence 1 at offset 36 (6 bytes -> self-terminating)
        ((stopDateTicks ushr 8) and 0xFF).toByte(), (stopDateTicks and 0xFF).toByte(),
        0x00, 0x24, // next = self (end of chain)
        0x02, // STP_DSP
        0xFF.toByte() // CMD_END
    )
}
