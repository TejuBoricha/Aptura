package org.aptura.player.core.invariants

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every text a person can read comes from `res/values/strings.xml`, so that it can be translated (launch audit IMP-01).
 * Android lint only looks for this in XML layouts; Aptura's screens are Kotlin, so this test reads the Kotlin.
 */
class HardcodedTextTest {

    @Test
    fun screensTakeTheirTextsFromTheResources() {
        val files = screenSources()
        assertTrue("the sources were not read", files.size > 60)
        val found = files.flatMap { file -> readableTexts(file.readText()).map { "${file.name}: \"$it\"" } }
        assertEquals("move these to strings.xml, or say in ALLOWED why they stay as they are", emptyList<String>(), found)
    }

    @Test
    fun theCheckNoticesAText_andLeavesOtherStringsAlone() {
        assertEquals(listOf("No videos found"), readableTexts("""Text(text = "No videos found")"""))
        assertEquals(listOf("Delete ${'$'}{video.title}?"), readableTexts("""title = "Delete ${'$'}{video.title}?""""))
        assertEquals(listOf("Retry"), readableTexts("""label = "Retry", // try again"""))
        val fine = """
            // "A comment about something"
            Modifier.testTag("Some screen")
            val route = "library"
            val size = "${'$'}width x ${'$'}height"
            ApturaDiagnostics.logEvent(EventCode.EV_006, payload = mapOf("Action" to "Open file"))
        """.trimIndent()
        assertEquals(emptyList<String>(), readableTexts(fine))
    }

    private fun screenSources(): List<File> {
        val root = listOf("src/main/java/org/aptura/player", "app/src/main/java/org/aptura/player").map(::File).first { it.isDirectory }
        val folders = listOf("ui", "widget", "theme").map { File(root, it) }.filter { it.isDirectory }
        return folders.flatMap { folder -> folder.walkTopDown().filter { it.extension == "kt" } } +
            listOf(File(root, "MainActivity.kt"), File(root, "Navigation.kt"))
    }

    /** The string literals in [source] that look like words for a person rather than a key, a tag or a pattern. */
    private fun readableTexts(source: String): List<String> = source.lineSequence()
        .filterNot { NOT_FOR_PEOPLE.containsMatchIn(it) }
        .map { it.replace(TRAILING_COMMENT, "") }
        .flatMap { line -> LITERAL.findAll(line).map { it.groupValues[1] } }
        .filter { it !in ALLOWED && looksLikeWords(it) }
        .toList()

    private fun looksLikeWords(literal: String): Boolean {
        val words = literal.replace(TEMPLATE, "").replace("\\n", " ")
        return TWO_WORDS.containsMatchIn(words) || CAPITALISED.containsMatchIn(words)
    }

    private companion object {
        val LITERAL = Regex(""""((?:[^"\\]|\\.)*)"""")
        val TRAILING_COMMENT = Regex("""//[^"]*$""")
        val TEMPLATE = Regex("""\$\{[^}]*}|\$\w+""")
        val TWO_WORDS = Regex("""[A-Za-z]{2,},? [A-Za-z]{2,}""")
        val CAPITALISED = Regex("""^\W*[A-Z][a-z]{2,}""")

        /** Comments, test tags, annotations, patterns, developer errors and the diagnostics log. */
        val NOT_FOR_PEOPLE = Regex(
            """^\s*(\*|//|/\*)|testTag\(|TAG\b|Regex\(|logEvent|ApturaDiagnostics|mapOf\(|appendLine|@|""" +
                """\b(require|check|error)\(|IOException\(|IllegalState"""
        )

        /** Names, which are the same in every language, and English that goes to the support inbox. */
        val ALLOWED = setOf(
            "Aptura",
            "Media3 · Jetpack Compose · Room",
            "WebM",
            "Blu-ray PGS",
            "DVD VobSub",
            "Shift_JIS",
            "Subdl",
            "OpenSubtitles Web",
            "Aptura Diagnostics",
            "Aptura Redacted Diagnostic Report",
            "[Aptura Feedback] Query / Report - v\${AppVersion.versionName(context)} (build \${AppVersion.versionCode(context)})",
            // A label in the log, never shown.
            "<all videos>",
            // Half of a nested template: only digits come out of it.
            "\${String.format(locale, "
        )
    }
}
