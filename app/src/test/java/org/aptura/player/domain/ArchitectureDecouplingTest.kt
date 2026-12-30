package org.aptura.player.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Architectural Decoupling Invariant Test (RQ-09 & ADR-001).
 * Verifies that the domain layer (org.aptura.player.domain) is completely pure Kotlin
 * and contains ZERO dependencies on Android framework or AndroidX APIs.
 * This guarantees clean architecture and future cross-platform/iOS portability.
 */
class ArchitectureDecouplingTest {

    @Test
    fun domainLayer_containsZeroAndroidImports() {
        // Resolve project domain directory relative to module root
        val domainDir = File("src/main/java/org/aptura/player/domain")
        assertTrue("Domain directory must exist at ${domainDir.absolutePath}", domainDir.exists())

        val kotlinFiles = domainDir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("Domain directory must contain Kotlin source files", kotlinFiles.isNotEmpty())

        val forbiddenImportPrefixes = listOf(
            "import android.",
            "import androidx."
        )

        val violations = mutableListOf<String>()

        for (file in kotlinFiles) {
            val lines = file.readLines()
            for ((index, line) in lines.withIndex()) {
                val trimmed = line.trim()
                for (prefix in forbiddenImportPrefixes) {
                    if (trimmed.startsWith(prefix)) {
                        violations.add("${file.name}:${index + 1} -> $trimmed")
                    }
                }
            }
        }

        assertTrue(
            "Domain layer MUST be pure Kotlin with zero Android/AndroidX dependencies.\nViolations found:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    /** Launch audit IMP-18: what a screen needs is handed to it, so it can be drawn and tested without the real data. */
    @Test
    fun screens_doNotReachIntoTheDataLayer() {
        val screens = File("src/main/java/org/aptura/player/ui").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("The ui directory must contain Kotlin source files", screens.isNotEmpty())

        val violations = screens.flatMap { file ->
            file.readLines().withIndex().filter { (_, line) -> reachesIntoData(line) }
                .map { (index, line) -> "${file.name}:${index + 1} -> ${line.trim()}" }
        }

        assertTrue(
            "ui/ must use domain and core, and get the rest from AppContainer.\nFound:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    /** Launch audit IMP-03: a file that grows past this holds more than one thing; move a part out. */
    @Test
    fun screenFiles_stayShortEnoughToRead() {
        val tooLong = File("src/main/java/org/aptura/player/ui").walkTopDown().filter { it.extension == "kt" }
            .map { it.name to it.readLines().size }.filter { (_, lines) -> lines > MAX_SCREEN_FILE_LINES }.toList()
        assertTrue("Files in ui/ over $MAX_SCREEN_FILE_LINES lines: $tooLong", tooLong.isEmpty())
    }

    @Test
    fun theDataLayerCheck_noticesAnImportAndAFullName() {
        assertTrue(reachesIntoData("import org.aptura.player.data.database.ApturaDatabase"))
        assertTrue(reachesIntoData("    val db = org.aptura.player.data.database.ApturaDatabase.getInstance(context)"))
        assertFalse(reachesIntoData("import org.aptura.player.domain.model.DomainMediaItem"))
    }

    private companion object {
        const val MAX_SCREEN_FILE_LINES = 800
    }

    private fun reachesIntoData(line: String) = "org.aptura.player.data." in line
}
