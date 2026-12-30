package org.aptura.player.core.invariants

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Every language has every text, with the same values in it as the English one (launch audit IMP-01). A text left out
 * would show in English in the middle of a translated screen; a missing or extra `%1$s` would show the wrong thing or
 * crash the screen that formats it. Android lint warns about some of this; this test makes it a rule.
 */
class TranslationsTest {

    private class Texts(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>, val fixed: Set<String>)

    private val res = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }
    private val english = read(File(res, "values/strings.xml"))
    private val languages = res.listFiles().orEmpty()
        .filter { it.name.startsWith("values-") && File(it, "strings.xml").isFile }
        .associate { it.name.removePrefix("values-") to read(File(it, "strings.xml")) }

    @Test
    fun theLanguagesAreTheOnesAndroidOffers() {
        val config = parse(File(res, "xml/locales_config.xml")).getElementsByTagName("locale")
        val offered = (0 until config.length).map { (config.item(it) as Element).getAttribute("android:name") }
        assertEquals(offered.sorted(), (languages.keys.map { it.replace("-r", "-") } + "en").sorted())
        assertEquals("a language needs its plural forms in this test", languages.keys, PLURAL_FORMS.keys)
    }

    @Test
    fun everyLanguageHasEveryText_andNoneThatIsGone() {
        assertTrue("the English texts were not read", english.strings.size > 1000 && english.plurals.size > 40)
        languages.forEach { (language, texts) ->
            assertEquals(language, english.strings.keys - english.fixed, texts.strings.keys)
            assertEquals(language, english.plurals.keys, texts.plurals.keys)
        }
    }

    @Test
    fun everyTranslationTakesTheSameValues() {
        val wrong = languages.flatMap { (language, texts) ->
            texts.strings.filter { (name, text) -> values(text) != values(english.strings.getValue(name)) }.keys.map { "$language $it" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** A form for one or two may say the number in words, so it can leave a value out. It can't ask for a new one. */
    @Test
    fun everyCountHasTheFormsOfItsLanguage_withTheSameValues() {
        languages.forEach { (language, texts) ->
            texts.plurals.forEach { (name, forms) ->
                val expected = english.plurals.getValue(name).values.flatMap(::values).toSet()
                assertEquals("$language $name", PLURAL_FORMS.getValue(language), forms.keys)
                assertEquals("$language $name", english.plurals.getValue(name).getValue("other").let(::values), values(forms.getValue("other")))
                forms.forEach { (form, text) -> assertTrue("$language $name $form", expected.containsAll(values(text))) }
            }
        }
    }

    @Test
    fun noTranslationIsEmpty() {
        languages.forEach { (language, texts) ->
            val empty = texts.strings.filterValues { it.isBlank() }.keys + texts.plurals.filterValues { forms -> forms.values.any { it.isBlank() } }.keys
            assertEquals(language, emptySet<String>(), empty)
        }
    }

    /** Without the invisible mark, a line written from right to left shows ".srt" as "srt." and "+5" as "5+". */
    @Test
    fun arabicMarksWhatIsReadFromLeftToRight() {
        val arabic = languages.getValue("ar")
        val texts = arabic.strings + arabic.plurals.flatMap { (name, forms) -> forms.map { "$name ${it.key}" to it.value } }
        val unmarked = texts.filterValues { UNMARKED_LEFT_TO_RIGHT.containsMatchIn(it) }.keys
        assertEquals(emptySet<String>(), unmarked)
    }

    private fun values(text: String): Set<String> = VALUE.findAll(text).map { it.value }.toSortedSet()

    private fun parse(file: File) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

    private fun read(file: File): Texts {
        val document = parse(file)
        fun all(tag: String) = document.getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
        fun Element.items() = getElementsByTagName("item").let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
        val strings = all("string")
        return Texts(
            strings = strings.associate { it.getAttribute("name") to it.textContent },
            plurals = all("plurals").associate { plural ->
                plural.getAttribute("name") to plural.items().associate { it.getAttribute("quantity") to it.textContent }
            },
            fixed = strings.filter { it.getAttribute("translatable") == "false" }.map { it.getAttribute("name") }.toSet()
        )
    }

    private companion object {
        /** An extension or a signed number at the start of a word, with no `\u200E` in front. */
        val UNMARKED_LEFT_TO_RIGHT = Regex("""(?<![A-Za-z0-9%$]|\\u200E)(\.(srt|vtt|ass|ssa|ttml|sub|sup|idx|zip)\b|[+±−]\d)""")
        val VALUE = Regex("""%(\d+\$)?[\d.,]*[a-zA-Z]""")

        /** The forms a count takes, from the Unicode plural rules. */
        val PLURAL_FORMS = mapOf(
            "ar" to setOf("zero", "one", "two", "few", "many", "other"),
            "de" to setOf("one", "other"),
            "es" to setOf("one", "many", "other"),
            "fr" to setOf("one", "many", "other"),
            "hi" to setOf("one", "other"),
            "pt-rBR" to setOf("one", "many", "other")
        )
    }
}
