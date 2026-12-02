package com.grepho.cozydoubling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * [UI-02] Every screen reads in the user's language: each English string exists in every
 * translation, with the same placeholders, and none of them can break the resource build.
 *
 * Reads the resource files straight from disk (unit tests run with the module folder as the
 * working directory), so a string added in English only fails here before lint or a user sees it.
 */
class StringResourcesTest {

    private val res = File("src/main/res")
    private val english = parse(File(res, "values/strings.xml"))

    /** Every values-xx folder with a strings.xml, so a new language is checked without editing this test. */
    private val translations: Map<String, Map<String, List<String>>> =
        res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").isFile }!!
            .sortedBy { it.name }
            .associate { it.name to parse(File(it, "strings.xml")) }

    private val placeholder = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z%]""")

    @Test
    fun theAppShipsInSixLanguages() {
        assertEquals(
            listOf("values-de", "values-es", "values-fr", "values-it", "values-tr"),
            translations.keys.toList()
        )
    }

    @Test
    fun everyEnglishStringIsTranslatedIntoEveryLanguage() {
        val missing = translations.flatMap { (locale, strings) ->
            english.keys.filter { it !in strings }.map { "$locale/$it" }
        }
        assertTrue("English-only strings: $missing", missing.isEmpty())
    }

    @Test
    fun noTranslationIsEmpty() {
        val empty = translations.flatMap { (locale, strings) ->
            strings.filterValues { values -> values.isEmpty() || values.any { it.isBlank() } }.keys.map { "$locale/$it" }
        }
        assertTrue("Empty translations: $empty", empty.isEmpty())
    }

    @Test
    fun noLanguageKeepsStringsTheAppNoLongerHas() {
        val stale = translations.flatMap { (locale, strings) ->
            strings.keys.filter { it !in english }.map { "$locale/$it" }
        }
        assertTrue("Strings with no English source: $stale", stale.isEmpty())
    }

    @Test
    fun translationsKeepTheEnglishPlaceholders() {
        val wrong = mutableListOf<String>()
        for ((locale, strings) in translations) {
            for ((key, values) in strings) {
                val expected = placeholders(english[key] ?: continue)
                // A plural's "one" form may say "a" instead of the number, so plurals are compared as a whole.
                val actual = placeholders(values)
                if (actual != expected) wrong += "$locale/$key: expected $expected, found $actual"
            }
        }
        assertTrue("Placeholders differ: $wrong", wrong.isEmpty())
    }

    @Test
    fun apostrophesAreEscapedEverywhere() {
        // aapt fails the build on a bare apostrophe (French and Italian use them all the time).
        val bare = Regex("""(?<!\\)'""")
        val unescaped = (mapOf("values" to english) + translations).flatMap { (locale, strings) ->
            strings.filterValues { values -> values.any { !it.isQuoted() && bare.containsMatchIn(it) } }
                .keys.map { "$locale/$it" }
        }
        assertTrue("Unescaped apostrophes: $unescaped", unescaped.isEmpty())
    }

    private fun placeholders(values: List<String>): Set<String> =
        values.flatMap { value -> placeholder.findAll(value).map { it.value } }.filter { it != "%%" }.toSet()

    private fun String.isQuoted() = length >= 2 && startsWith('"') && endsWith('"')

    /** Translatable strings and plurals by name; a plural's value is the text of each of its items. */
    private fun parse(file: File): Map<String, List<String>> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val out = linkedMapOf<String, List<String>>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.getAttribute("translatable") == "false") continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> out[name] = listOf(node.textContent)
                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    out[name] = (0 until items.length).map { items.item(it).textContent }
                }
            }
        }
        return out
    }
}
