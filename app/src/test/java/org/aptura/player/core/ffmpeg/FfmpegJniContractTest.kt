package org.aptura.player.core.ffmpeg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `verifyReleaseApk` checks that R8 kept the native methods named in `ffmpegNativeMethods` (app/build.gradle.kts). The list
 * is written by hand, because the library registers its methods itself and exports no symbols to read them from. A native
 * method that a new Media3 adds would otherwise go unchecked, and renaming it silently loses the extension.
 */
class FfmpegJniContractTest {

    private fun repoFile(path: String): File =
        listOf(path, "../$path").map(::File).firstOrNull { it.exists() } ?: error("$path was not found")

    @Test
    fun theReleaseCheck_namesEveryNativeMethodOfTheVendoredClasses() {
        val folder = repoFile("app/src/main/java/androidx/media3/decoder/ffmpeg")
        val declared = folder.listFiles().orEmpty().filter { it.extension == "java" }.flatMap { file ->
            Regex("""\bnative\s+[\w.]+\s+(\w+)\s*\(""").findAll(file.readText()).map { file.nameWithoutExtension to it.groupValues[1] }
        }.toSet()
        val block = repoFile("app/build.gradle.kts").readText().substringAfter("ffmpegNativeMethods = listOf(").substringBefore(")")
        val checked = Regex(""""(\w+)" to "(\w+)"""").findAll(block).map { it.groupValues[1] to it.groupValues[2] }.toSet()

        assertTrue("no native methods found; the pattern no longer matches the files", declared.isNotEmpty())
        assertEquals(declared, checked)
    }
}
