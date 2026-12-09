package io.github.excusemi.pulsesquared.plugin.jsruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The runtime's report and summary lines: every key in English, every English text in Dutch, shown in the app's language. */
class RuntimeTextsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val used = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
        .flatMap { f -> Regex("""\btr\(\s*(?:if \([^)]*\) )?"([a-z_.]+)"(?: else "([a-z_.]+)")?""").findAll(f.readText()).flatMap { m -> m.groupValues.drop(1).filter { it.isNotEmpty() } } }.toSet()

    @Test fun everyKeyUsedIsInEnglish() {
        assertEquals(true, used.size > 30)
        assertEquals(emptyList<String>(), used.filter { it !in RuntimeTexts.EN && "$it.other" !in RuntimeTexts.EN })
    }

    @Test fun everyEnglishTextHasDutch() {
        val ph = Regex("""\{\w+}""")
        fun of(t: String) = ph.findAll(t).map { it.value }.toSet()
        assertEquals(emptyList<String>(), RuntimeTexts.EN.keys.filter { k -> RuntimeTexts.NL[k]?.let { of(it) != of(RuntimeTexts.EN.getValue(k)) } ?: true })
        assertEquals(setOf("en", "nl"), JsRuntimePlugin().strings.keys)
    }

    /** A permission never shows a raw kind ("Receive: WATCH_BUTTON_PRESSED"): every kind a manifest may name has its words. */
    @Test fun everyEventKindHasItsWords() {
        val kinds = io.github.excusemi.pulsesquared.plugin.api.EventKind.entries.map { it.name } + JsCalendar.SOON
        assertEquals(emptyList<String>(), kinds.filter { it !in EVENT_KINDS })
        assertEquals(emptyList<String>(), EVENT_KINDS.keys.filter { it !in kinds })
    }

    @Test fun checkSpeaksTheAppsLanguage() {
        val m = (ManifestParser.parse(PluginLibraryTest.manifest("note")) as ManifestResult.Ok).manifest
        val nl = Words { io.github.excusemi.pulsesquared.plugin.api.PluginLocale(listOf("nl-BE")) }
        assertEquals(listOf("Geen fouten", "Luistert naar: WATCH_BUTTON_PRESSED", "Mag aanroepen: niets"), CheckReport(m, emptyList(), setOf("WATCH_BUTTON_PRESSED")).lines(nl).take(3))
        assertEquals(listOf("No errors", "Listens to: nothing", "May call: nothing"), CheckReport(m, emptyList()).lines())
        // The decimal mark of the language; the log's own lines keep the point.
        assertEquals("0,3 ms", RunStats.ms(300_000, nl.numbers))
        assertEquals("0.3 ms", RunStats.ms(300_000))
    }

    @Test fun theLinesComeInTheAppsLanguage() = runBlocking {
        val host = FakeHost() // nl-BE
        val files = mapOf("manifest.yaml" to PluginLibraryTest.manifest("note"), "index.js" to PluginLibraryTest.code())
        UserPluginStore(host.storage()).setPending("note", PendingVersion(files, GitHubRepo("me/plugins").let { PluginSource(PluginSource.Kind.CHANNEL, it.name, it.id, "note") }, 1L))
        val rt = JsRuntimePlugin(QuickJsEngine()) { System.currentTimeMillis() + 60_000 }
        rt.activate(host)
        rt.checkGitHub()
        assertEquals(listOf("Nieuw: Note 0.1.0", "Van: Van GitHub me/plugins (note)", "index.js toegevoegd", "manifest.yaml toegevoegd"), rt.folderView.changes.single().summary)
        assertEquals("Geen repository: eigenaar/naam, of de github.com-link", rt.addGitHub("not a repository", ""))
        assertEquals("Vandaag niet gedraaid", RunStats().summary(java.time.LocalDate.now(), Words { host.localeNow }))
        val stats = RunStats().apply { record(2_000_000, java.time.LocalDate.now()) }
        assertEquals("1 keer gedraaid vandaag, gemiddeld 2,0 ms, max 2,0 ms", stats.summary(java.time.LocalDate.now(), Words { host.localeNow }))
        host.localeNow = io.github.excusemi.pulsesquared.plugin.api.PluginLocale(listOf("en"))
        rt.onEvent(io.github.excusemi.pulsesquared.plugin.api.WatchEvent.LocaleChanged(host.localeNow))
        rt.checkGitHub()
        assertEquals("New: Note 0.1.0", rt.folderView.changes.single().summary.first())
        rt.deactivate()
    }
}
