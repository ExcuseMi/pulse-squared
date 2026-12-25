package io.github.excusemi.pulsesquared.i18n

import io.github.excusemi.pulsesquared.catalog.CatalogText
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.english
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.placeholders
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.translations
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * English (values/) is the default, Dutch (values-nl/) and German (values-de/) its translations: every English key has
 * an entry in each unless it is marked translatable="false", in the same build's folder, with the same placeholders
 * and the plural forms the language needs.
 */
class TranslationsTest {
    private fun xmlLine(key: String, text: String) = "<string name=\"$key\">" + text.replace("'", "\\'").replace("&", "&amp;").replace("<", "&lt;") + "</string>"

    @Test fun everyEnglishKeyIsTranslated() {
        for (folder in listOf("values-nl", "values-de")) {
            val own = StringTable.perBuild(folder)
            val missing = StringTable.perBuild("values").flatMap { (res, en) -> (en.keys - en.notTranslated - own.getValue(res).keys).map { "$res: $it" } }
            assertEquals("English keys not in $folder (add them there or mark translatable=\"false\")", emptyList<String>(), missing)
        }
    }

    @Test fun noTranslationHasAKeyEnglishLacks() = translations.forEach { (name, t) ->
        assertEquals("$name keys without an English default", emptyList<String>(), t.keys.filter { it !in english.keys })
        assertEquals("$name: keys marked not translated but translated", emptyList<String>(), t.keys.filter { it in english.notTranslated })
    }

    @Test fun placeholdersAreTheSameInAll() = translations.forEach { (name, t) ->
        val wrong = english.strings.filter { (k, v) -> t.strings[k]?.let { placeholders(it) != placeholders(v) } == true }.keys +
            english.plurals.filter { (k, v) -> t.plurals[k]?.any { (q, s) -> placeholders(s) != placeholders(v[q] ?: v.getValue("other")) } == true }.keys
        assertEquals("$name texts with other placeholders than the English", emptyList<String>(), wrong.toList())
    }

    /** A routine's sentence keeps its {places}: a chip stands in each. */
    @Test fun sentencePlacesAreTheSameInAll() = translations.forEach { (name, t) ->
        fun places(s: String) = Regex("""\{[a-z0-9_]+\}""").findAll(s).map { it.value }.sorted().toList()
        assertEquals("$name texts with other {places} than the English", emptyList<String>(),
            english.strings.filter { (k, v) -> t.strings[k]?.let { places(it) != places(v) } == true }.keys.toList())
    }

    @Test fun pluralsHaveOneAndOther() {
        val wrong = (translations + ("English" to english)).flatMap { (name, t) -> t.plurals.filter { (_, v) -> !v.keys.containsAll(setOf("one", "other")) }.keys.map { "$name $it" } }
        assertEquals("plurals without one and other", emptyList<String>(), wrong)
        for ((name, t) in translations) assertEquals("$name: a plural that is a string, or the reverse", emptyList<String>(), english.plurals.keys.filter { it !in t.plurals })
    }

    /** Android keeps a space at an end only inside straight quotes: "Paused: " in curly quotes shows them and glues the next word. */
    @Test fun quotedSpacesAreQuotedInAll() = translations.forEach { (name, t) ->
        val quoted = english.strings.filter { (_, v) -> v.length > 1 && v.startsWith('"') && v.endsWith('"') }
        assertEquals(name, emptyList<String>(), quoted.keys.filter { k -> t.strings[k]?.let { it.startsWith('"') && it.endsWith('"') } != true })
    }

    /** The catalog's English is the source; the resources hold the same text under its key, and the translated ones. */
    @Test fun everyCatalogTextIsInAllLanguages() {
        val entries = CatalogText.entries()
        val missing = entries.filter { (k, v) -> english.strings[k] != v }
        assertEquals("catalog texts missing or different in values/strings.xml:\n" + missing.map { (k, v) -> xmlLine(k, v) }.joinToString("\n"), emptyMap<String, String>(), missing)
        for ((name, t) in translations) assertEquals("catalog keys without $name", emptyList<String>(), entries.keys.filter { it !in t.strings })
        assertEquals("catalog keys in the resources that the catalog no longer has", emptyList<String>(),
            english.keys.filter { it.startsWith("catalog_") && it !in entries })
    }
}
