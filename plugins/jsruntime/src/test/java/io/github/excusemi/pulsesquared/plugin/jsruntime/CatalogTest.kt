package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The Pulse Squared plugins: the repository (a fixture of it in test resources) is listed, not installed; Get
 * installs off; offline the list keeps what it had and says so; an update of one taken from it comes by itself.
 */
class CatalogTest {
    private val fixture = File(javaClass.getResource("/official-plugins")!!.toURI())

    /** The repository as GitHub zips it: one top folder with the commit, then the files. [extra] adds files. */
    private fun zip(sha: String, extra: Map<String, String> = emptyMap()): ByteArray {
        val top = "ExcuseMi-pulse-squared-official-plugins-${sha.take(7)}/"
        val files = fixture.walkTopDown().filter { it.isFile }.associate { it.relativeTo(fixture).invariantSeparatorsPath to it.readText() } + extra
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(top + n)); z.write(t.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    private inner class FakeRepo(var sha: String = "a".repeat(40), var extra: Map<String, String> = emptyMap(), var offline: Boolean = false) : GitHubFetch {
        val asked = mutableListOf<String>()
        override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>? {
            if (offline) return null
            asked += url.substringAfter("/repos/")
            return when {
                url == "https://api.github.com/repos/ExcuseMi/pulse-squared-official-plugins/commits/main" -> 200 to sha.toByteArray()
                url == "https://api.github.com/repos/ExcuseMi/pulse-squared-official-plugins/zipball/$sha" -> 200 to zip(sha, extra)
                else -> 404 to null
            }
        }
    }

    private val triggers = mapOf(
        "doorbell/manifest.yaml" to """
            id: doorbell
            name: Doorbell
            version: 0.1.0
            spi: ${PluginApi.VERSION}
            description: Buzzes when someone rings. Second sentence.
            permissions:
              events: [WATCH_CONNECTION_CHANGED]
            provides:
              triggers:
                - id: rang
                  name: rang_name
              conditions:
                - id: home
                  name: Someone at the door
            strings:
              en:
                rang_name: The doorbell rang
              nl:
                plugin.name: Deurbel
                rang_name: De deurbel ging
        """.trimIndent(),
        "doorbell/index.js" to "on('WATCH_CONNECTION_CHANGED', () => {});\n",
    )

    @Test fun theRepositoryParsesIntoItsPlugins() {
        val tree = PluginCatalog.entries(ZipTree.read(zip("b".repeat(40), triggers)).let { (it as ZipTree.Result.Ok).tree })
        assertEquals(listOf("doorbell", "github_notifications"), tree.map { it.id })
        val gh = tree.single { it.id == "github_notifications" }
        val en = gh.texts("en")
        assertEquals("GitHub notifications", en.name)
        assertEquals("New GitHub notifications on the watch, at most 3 at a time of each kind.", en.line)
        assertEquals(listOf("GitHub token"), en.needs)
        assertEquals(listOf("Reviews and mentions", "Comments and updates", "CI"), en.sources)
        val nl = gh.texts("nl")
        assertEquals("GitHub-meldingen", nl.name)
        assertEquals("Nieuwe GitHub-meldingen op het horloge, hooguit 3 tegelijk van elke soort.", nl.line)
        assertEquals(listOf("GitHub-token"), nl.needs)
        assertEquals(listOf("Reviews en vermeldingen", "Reacties en updates", "CI"), nl.sources)
        val door = tree.single { it.id == "doorbell" }.texts("nl")
        assertEquals(listOf("De deurbel ging"), door.triggers)
        assertEquals(listOf("Someone at the door"), door.conditions)
        assertEquals("Deurbel", door.name)
        assertTrue(door.needs.isEmpty())
    }

    /** The repository's weather plugin (a copy in test resources): what its row offers, and Get installs it off. */
    private val weather: Map<String, String> = File(javaClass.getResource("/weather-plugin/official-plugins")!!.toURI()).let { dir ->
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }
    }

    @Test fun theWeatherPluginIsListedAndGetInstallsItOff() = runBlocking {
        val entry = PluginCatalog.entries(ZipTree.read(zip("d".repeat(40), weather)).let { (it as ZipTree.Result.Ok).tree }).single { it.id == "weather" }
        assertTrue(PluginCheck.check(entry.files, QuickJsEngine()).let { it.ok && it.undeclared.isEmpty() })
        val nl = entry.texts("nl")
        assertEquals("Weer", nl.name)
        assertEquals(listOf("Regen op komst", "Pollen en luchtkwaliteit"), nl.sources)
        assertEquals(listOf("Binnen 15 min begint het te regenen"), nl.triggers)
        assertEquals(15, nl.conditions.size)
        assertTrue(nl.needs.isEmpty())
        val (rt, host) = runtime(FakeRepo(extra = weather))
        rt.refreshCatalogIfStale(force = true)
        assertTrue("weather" in JsRuntimePlugin.catalog.value.available.map { it.id })
        assertTrue(rt.getFromCatalog("weather"))
        assertFalse("Get installs off", UserPluginStore(host.storage()).load("weather")!!.on)
        rt.deactivate()
    }

    private fun runtime(repo: FakeRepo): Pair<JsRuntimePlugin, FakeHost> = runBlocking {
        val host = FakeHost()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        rt.catalogFetch = repo
        rt.githubFetch = GitHubFetch { _, _, _ -> null }
        rt.activate(host)
        rt to host
    }

    @Test fun listedIsNotInstalledAndGetInstallsOff() = runBlocking {
        val repo = FakeRepo(extra = triggers)
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        val state = JsRuntimePlugin.catalog.value
        assertEquals(setOf("doorbell", "github_notifications"), state.available.map { it.id }.toSet())
        assertFalse(state.unreachable)
        assertTrue(state.ready)
        // Nothing installed by listing it.
        assertTrue(UserPluginStore(host.storage()).ids().isEmpty())
        assertTrue(rt.folderView.changes.isEmpty())

        assertTrue(rt.getFromCatalog("github_notifications"))
        val p = UserPluginStore(host.storage()).load("github_notifications")!!
        assertFalse("Get installs off", p.on)
        assertTrue(OfficialPlugins.isFrom(p.source))
        assertEquals(listOf("doorbell"), JsRuntimePlugin.catalog.value.available.map { it.id })
        assertTrue(rt.folderView.changes.isEmpty())
        rt.deactivate()
    }

    @Test fun offTheOfficialRepositoryIsNotReadOrOfferedAndItsPluginKeepsRunning() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("github_notifications"))
        rt.setOfficialOn(false)
        assertFalse(rt.folderView.officialOn)
        assertTrue(JsRuntimePlugin.catalog.value.available.isEmpty())
        repo.asked.clear()
        repo.sha = "d".repeat(40)
        rt.refreshCatalogIfStale(force = true)
        rt.checkGitHub()
        assertTrue("not read while off", repo.asked.isEmpty())
        assertFalse(rt.getFromCatalog("doorbell"))
        assertTrue(UserPluginStore(host.storage()).load("github_notifications") != null)
        // On again: read at once.
        rt.setOfficialOn(true)
        assertEquals("ExcuseMi/pulse-squared-official-plugins/commits/main", repo.asked.first())
        rt.deactivate()
    }

    @Test fun offlineTheListKeepsWhatItHadAndSaysSoQuietly() = runBlocking {
        val repo = FakeRepo()
        val (rt, _) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
        repo.offline = true
        rt.refreshCatalogIfStale(force = true)
        val state = JsRuntimePlugin.catalog.value
        assertTrue(state.unreachable)
        assertEquals(listOf("github_notifications"), state.entries.map { it.id })
        assertTrue(rt.folderView.githubErrors.isEmpty())
        // Back online: the same commit is not downloaded again.
        repo.offline = false
        repo.asked.clear()
        rt.refreshCatalogIfStale(force = true)
        assertFalse(JsRuntimePlugin.catalog.value.unreachable)
        assertEquals(listOf("ExcuseMi/pulse-squared-official-plugins/commits/main"), repo.asked)
        rt.deactivate()
    }

    @Test fun aCachedListIsThereAfterARestartOffline() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        rt.deactivate()
        repo.offline = true
        val again = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        again.catalogFetch = repo
        again.activate(host)
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
        again.deactivate()
    }

    @Test fun anUpdateOfOneTakenFromItComesOthersStayListed() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("github_notifications"))
        val manifest = File(fixture, "github_notifications/manifest.yaml").readText().replace("version: 0.2.1", "version: 0.2.2")
        repo.sha = "c".repeat(40)
        repo.extra = triggers + ("github_notifications/manifest.yaml" to manifest)
        rt.refreshCatalogIfStale(force = true)
        val p = UserPluginStore(host.storage()).load("github_notifications")!!
        assertTrue(p.files.manifestText!!.contains("version: 0.2.2"))
        assertFalse(p.on)
        assertEquals(null, UserPluginStore(host.storage()).load("doorbell"))
        rt.deactivate()
    }

    /**
     * A list opening reads the repository when the last look is older than [OfficialPlugins.OPEN_MIN_MS]: a plugin
     * added there since shows without "Check now"; a fresh look asks nothing of the network.
     */
    @Test fun openingAListShowsANewPluginWithoutCheckNow() = runBlocking {
        var now = 20 * 60_000L
        val repo = FakeRepo()
        val host = FakeHost()
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.catalogFetch = repo
        rt.githubFetch = GitHubFetch { _, _, _ -> null }
        rt.activate(host)
        rt.refreshCatalogIfStale()
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.available.map { it.id })
        repo.sha = "e".repeat(40)
        repo.extra = weather
        repo.asked.clear()
        now += 5 * 60_000L
        rt.refreshCatalogIfStale()
        assertTrue("looked a moment ago: no network", repo.asked.isEmpty())
        now += OfficialPlugins.OPEN_MIN_MS
        rt.refreshCatalogIfStale()
        assertTrue("weather" in JsRuntimePlugin.catalog.value.available.map { it.id })
        assertFalse(JsRuntimePlugin.catalog.value.busy)
        rt.deactivate()
    }
}
