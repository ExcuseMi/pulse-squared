package io.github.excusemi.pulsesquared.i18n

import io.github.excusemi.pulsesquared.catalog.CatalogText
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.dutch
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.english
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.placeholders
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * English (values/) is the default, Dutch (values-nl/) the first translation: every English key has a Dutch entry
 * unless it is marked translatable="false", with the same placeholders and the plural forms Dutch needs.
 */
class TranslationsTest {
    private fun xmlLine(key: String, text: String) = "<string name=\"$key\">" + text.replace("'", "\\'").replace("&", "&amp;").replace("<", "&lt;") + "</string>"

    @Test fun everyEnglishKeyHasADutchEntry() {
        val missing = english.keys.filter { it !in english.notTranslated && it !in dutch.keys }
        assertEquals("English keys without Dutch (add them to values-nl/strings.xml or mark translatable=\"false\")", emptyList<String>(), missing)
    }

    @Test fun dutchHasNoKeyEnglishLacks() {
        assertEquals("Dutch keys without an English default", emptyList<String>(), dutch.keys.filter { it !in english.keys })
        assertEquals("keys marked not translated but translated", emptyList<String>(), dutch.keys.filter { it in english.notTranslated })
    }

    @Test fun placeholdersAreTheSameInBoth() {
        val wrong = english.strings.filter { (k, v) -> dutch.strings[k]?.let { placeholders(it) != placeholders(v) } == true }.keys +
            english.plurals.filter { (k, v) -> dutch.plurals[k]?.any { (q, t) -> placeholders(t) != placeholders(v[q] ?: v.getValue("other")) } == true }.keys
        assertEquals("Dutch texts with other placeholders than the English", emptyList<String>(), wrong.toList())
    }

    @Test fun pluralsHaveOneAndOther() {
        val wrong = (english.plurals + dutch.plurals.mapKeys { "nl:" + it.key }).filter { (_, v) -> !v.keys.containsAll(setOf("one", "other")) }.keys
        assertEquals("plurals without one and other", emptyList<String>(), wrong.toList())
    }

    /** The catalog's English is the source; the resources hold the same text under its key, and the Dutch one. */
    @Test fun everyCatalogTextIsInBothLanguages() {
        val entries = CatalogText.entries()
        val missing = entries.filter { (k, v) -> english.strings[k] != v }
        assertEquals("catalog texts missing or different in values/strings.xml:\n" + missing.map { (k, v) -> xmlLine(k, v) }.joinToString("\n"), emptyMap<String, String>(), missing)
        assertEquals("catalog keys without Dutch", emptyList<String>(), entries.keys.filter { it !in dutch.strings })
        assertEquals("catalog keys in the resources that the catalog no longer has", emptyList<String>(),
            english.keys.filter { it.startsWith("catalog_") && it !in entries })
    }
}
