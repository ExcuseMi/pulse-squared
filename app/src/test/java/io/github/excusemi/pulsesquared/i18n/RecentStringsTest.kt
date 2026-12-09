package io.github.excusemi.pulsesquared.i18n

import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.dutch
import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.english
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The event texts name their key and their English in the code (Words.t("key", "English", ...)): every such key is in
 * values/ with that same English and in values-nl/, so a Recent row never falls back to English in Dutch.
 */
class RecentStringsTest {
    private val sources = listOf("log", "phoneevents/PhoneEventText.kt", "ui/settings/PhoneEventsScreen.kt", "ui/recent/ResWords.kt", "catalog/MeasurementHints.kt",
        "ui/health/history/WorkoutModels.kt", "surf/SurfText.kt", "ui/health/BodyLines.kt", "ui/today/TodayModel.kt",
        "plugins/ui/PluginDetails.kt", "plugins/AccessGuard.kt", "insights/InsightText.kt")
        .map { File("src/main/java/io/github/excusemi/pulsesquared/$it") }
        .flatMap { f -> if (f.isDirectory) f.listFiles { x -> x.extension == "kt" }!!.toList() else listOf(f) }

    private val calls: Map<String, String> = sources.flatMap { f ->
        CALL.findAll(f.readText()).map { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"").replace("\\$", "$") }.toList()
    }.toMap()

    @Test fun theCodeNamesEventTexts() = assertTrue("no Words.t calls found: the pattern is out of date", calls.size > 50)

    @Test fun everyEventTextIsInEnglishWithTheSameText() {
        val wrong = calls.filter { (k, v) -> english.strings[k] != v }.map { (k, v) -> "$k: code '$v', values '${english.strings[k]}'" }
        assertEquals("event texts missing or different in values/ (strings_recent.xml, strings_hints.xml)", emptyList<String>(), wrong)
    }

    @Test fun everyEventTextIsInDutch() =
        assertEquals("event texts without Dutch", emptyList<String>(), calls.keys.filter { it !in dutch.strings }.sorted())

    private val pluralCalls: Map<String, Pair<String, String>> = sources.flatMap { f ->
        PLURAL.findAll(f.readText()).map { m -> m.groupValues[1] to (unq(m.groupValues[2]) to unq(m.groupValues[3])) }.toList()
    }.toMap()

    /** Words.plural("key", n, "one", "other", ...): a `<plurals>` key with that English one and other, and Dutch. */
    @Test fun everyPluralIsInBothLanguages() {
        assertTrue("no Words.plural calls found: the pattern is out of date", pluralCalls.size >= 4)
        val wrong = pluralCalls.filter { (k, v) -> english.plurals[k]?.let { it["one"] to it["other"] } != v }.keys
        assertEquals("plurals missing or different in values/", emptyList<String>(), wrong.sorted())
        assertEquals("plurals without Dutch", emptyList<String>(), pluralCalls.keys.filter { it !in dutch.plurals }.sorted())
    }

    private fun unq(s: String) = s.replace("\\\"", "\"").replace("\\$", "$")

    private companion object {
        val PLURAL = Regex("""\bplural\("(\w+)", [^,]+, "((?:[^"\\]|\\.)*)", "((?:[^"\\]|\\.)*)"""")
        val CALL = Regex("""\bt\("(\w+)", "((?:[^"\\]|\\.)*)"""")
    }
}
