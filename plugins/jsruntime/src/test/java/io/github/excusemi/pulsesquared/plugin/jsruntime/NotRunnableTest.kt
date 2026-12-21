package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber

/**
 * A plugin that is on but cannot run with this app (made for an older plugin interface, an error in its manifest, its
 * code missing): it stays on, its state names why, and one App line says so.
 */
class NotRunnableTest {
    private val lines = mutableListOf<Pair<String?, String>>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += tag to message }
    }

    @Before fun plant() = Timber.plant(tree)
    @After fun uproot() = Timber.uproot(tree)

    private fun manifest(spi: String, extra: String = "") = """
        id: tides
        name: Tides
        version: 0.3.1
        spi: $spi
        permissions:
          events: [WATCH_BUTTON_PRESSED]
    """.trimIndent() + extra + "\n"

    private fun stored(manifest: String, code: Boolean = true) = StoredPlugin(
        "tides",
        PluginFiles(mapOf(Manifest.FILE to manifest) + if (code) mapOf("index.js" to "on('WATCH_BUTTON_PRESSED', () => {});\n") else emptyMap()),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED"), source = PluginSource.folder("tides"),
    )

    private fun started(p: StoredPlugin): JsRuntimePlugin = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.activate(host) }
    }

    private fun appLines() = lines.filter { it.first == "App" && "is on but not running" in it.second }.map { it.second }

    @Test fun madeForAnOlderInterfaceStaysOnAndSaysWhy() = runBlocking {
        val rt = started(stored(manifest("0.4.9")))
        val s = JsRuntimePlugin.userPluginStates().single()
        assertTrue(s.on)
        assertFalse(s.running)
        assertEquals("the name from the manifest it cannot run", "Tides", s.name)
        assertTrue(s.note!!, s.note!!.contains("0.4.9") && s.note!!.contains(PluginApi.VERSION))
        assertEquals(listOf("Plugins: Tides 0.3.1 (tides) is on but not running: On, not running: made for plugin interface 0.4.9, this app runs ${PluginApi.VERSION}; it runs again once its update is in"), appLines())
        rt.deactivate()
    }

    @Test fun anotherManifestErrorNamesTheError() = runBlocking {
        val rt = started(stored(manifest(PluginApi.VERSION, "\nbogus: 1")))
        val s = JsRuntimePlugin.userPluginStates().single()
        assertTrue(s.on && !s.running)
        assertTrue(s.note!!, s.note!!.contains("bogus"))
        assertTrue(appLines().single().contains("Check finds errors (manifest.yaml:"))
        rt.deactivate()
    }

    @Test fun missingCodeSaysWhichFile() = runBlocking {
        val rt = started(stored(manifest(PluginApi.VERSION), code = false))
        assertTrue(JsRuntimePlugin.userPluginStates().single().note!!.contains("index.js"))
        assertTrue(appLines().single().endsWith("On, not running: index.js is missing"))
        rt.deactivate()
    }

    @Test fun theLineIsLoggedOnceNotAtEveryRefresh() = runBlocking {
        val rt = started(stored(manifest("0.4.9")))
        rt.sync()
        rt.sync()
        assertEquals(1, appLines().size)
        rt.deactivate()
    }

    @Test fun aRunningPluginLogsNoSuchLine() = runBlocking {
        val rt = started(stored(manifest(PluginApi.VERSION)))
        assertTrue(JsRuntimePlugin.userPluginStates().single().running)
        assertTrue(appLines().isEmpty())
        rt.deactivate()
    }

    /** Its update from the same source asks for nothing the person did not approve for the old one: it goes in at once. */
    @Test fun anUpdateOfAVersionThisAppCannotReadUsesWhatWasApproved() = runBlocking {
        val store = UserPluginStore(MemStorage())
        val library = PluginLibrary(store, QuickJsEngine()) { 1_000L }
        store.save(stored(manifest("0.4.9")))
        val next = PluginFiles(mapOf(Manifest.FILE to manifest(PluginApi.VERSION).replace("0.3.1", "0.4.0"), "index.js" to "on('WATCH_BUTTON_PRESSED', () => {});\n"))
        assertEquals(Offer.Ready, library.offer("tides", next, PluginSource.folder("tides"), autoInstall = true))
        assertEquals(emptyList<String>(), library.change("tides")!!.newPermissions)
        // One more permission than approved still waits for the person.
        val more = PluginFiles(next.files + (Manifest.FILE to next.files.getValue(Manifest.FILE).replace("events: [WATCH_BUTTON_PRESSED]", "events: [WATCH_BUTTON_PRESSED]\n  timers: true")))
        store.setPending("tides", null)
        assertEquals(Offer.Waiting, library.offer("tides", more, PluginSource.folder("tides"), autoInstall = true))
        assertEquals(Offer.StillWaiting, library.offer("tides", more, PluginSource.folder("tides"), autoInstall = true))
    }

    /**
     * The same update already waiting since an older app counted all its permissions as new: offered again, it now
     * asks for nothing more and goes in.
     */
    @Test fun anUpdateWaitingFromAnOlderAppGoesInWhenOfferedAgain() = runBlocking {
        val store = UserPluginStore(MemStorage())
        val library = PluginLibrary(store, QuickJsEngine()) { 1_000L }
        store.save(stored(manifest("0.4.9")))
        val next = PluginFiles(mapOf(Manifest.FILE to manifest(PluginApi.VERSION).replace("0.3.1", "0.4.0"), "index.js" to "on('WATCH_BUTTON_PRESSED', () => {});\n"))
        store.setPending("tides", PendingVersion(next.files, PluginSource.folder("tides"), 500L))
        assertEquals(Offer.Ready, library.offer("tides", next, PluginSource.folder("tides"), autoInstall = true))
        // Without autoInstall it still waits for the person.
        assertEquals(Offer.StillWaiting, library.offer("tides", next, PluginSource.folder("tides")))
    }

    /** Review 12-18 04-M1: a repository's folder with the id of a plugin of a legacy source waits for the OK, never Ready. */
    @Test fun aRepositoryNeverReplacesALegacySourcePluginWithoutTheOk() = runBlocking {
        val store = UserPluginStore(MemStorage())
        val library = PluginLibrary(store, QuickJsEngine()) { 1_000L }
        store.save(stored(manifest(PluginApi.VERSION)))
        val next = PluginFiles(mapOf(Manifest.FILE to manifest(PluginApi.VERSION).replace("0.3.1", "0.4.0"), "index.js" to "on('WATCH_BUTTON_PRESSED', () => { /* other */ });\n"))
        val repo = PluginSource(PluginSource.Kind.CHANNEL, channel = "someone/plugins", channelUrl = "github:someone/plugins", path = "tides")
        assertEquals(Offer.Waiting, library.offer("tides", next, repo, autoInstall = true))
        assertEquals(Offer.StillWaiting, library.offer("tides", next, repo, autoInstall = true))
        assertTrue(library.change("tides")!!.summary.any { "someone/plugins" in it })
        // The official repository still updates a plugin with no stored source (an older app's import) at once.
        val legacy = UserPluginStore(MemStorage())
        legacy.save(stored(manifest(PluginApi.VERSION)).copy(source = PluginSource.EXAMPLE))
        assertEquals(Offer.Ready, PluginLibrary(legacy, QuickJsEngine()) { 1_000L }.offer("tides", next, OfficialPlugins.source("tides"), autoInstall = true))
        // Another repository for that plugin waits.
        val legacy2 = UserPluginStore(MemStorage())
        legacy2.save(stored(manifest(PluginApi.VERSION)).copy(source = PluginSource.EXAMPLE))
        assertEquals(Offer.Waiting, PluginLibrary(legacy2, QuickJsEngine()) { 1_000L }.offer("tides", next, repo, autoInstall = true))
    }
}
