package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The official repository's real files: Weather and Stress installed from it in versions made for plugin interface
 * 0.4.x (this app cannot read them), its testing branch offering their versions for this interface.
 */
class OfficialUpdateTest {
    private val fixture = File(javaClass.getResource("/official-update")!!.toURI())
    private val lines = mutableListOf<Pair<String?, String>>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += tag to message }
    }

    @Before fun plant() = Timber.plant(tree)
    @After fun uproot() = Timber.uproot(tree)

    private fun files(dir: String) = PluginFiles(File(fixture, dir).walkTopDown().filter { it.isFile }.associate { it.relativeTo(File(fixture, dir)).invariantSeparatorsPath to it.readText() })

    private fun zip(sha: String): ByteArray {
        val top = "pulse-squared-official-plugins-$sha/"
        val root = File(fixture, "testing")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(top)); z.closeEntry()
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry(top + f.relativeTo(root).invariantSeparatorsPath)); z.write(f.readBytes()); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private inner class Testing(val sha: String = "e".repeat(40)) : GitHubFetch {
        override fun answer(url: String, accept: String, maxBytes: Int): GitHubAnswer? = get(url, accept, maxBytes)?.let { GitHubAnswer(it.first, it.second, null) }
        override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>? {
            val repo = OfficialPlugins.REPO.repo
            return when (url) {
                GitHubReader.refsUrl(repo) -> 200 to refsList("main" to "a".repeat(40), "testing" to sha)
                GitHubReader.zipUrl(repo, sha) -> 200 to zip(sha)
                else -> 404 to null
            }
        }
    }

    /** What the person approved for the old version, as an app of its interface listed them. */
    private val approved = mapOf(
        "weather" to setOf("event:WATCH_CONNECTION_CHANGED", "event:HOME_LEFT", "event:AREA_LEFT", "watch.notify", "fetch:api.open-meteo.com",
            "fetch:air-quality-api.open-meteo.com", "read:PHONE_LOCATION", JsTimers.PERMISSION, JsStorage.PERMISSION),
        "stress" to setOf("event:WATCH_HEALTH_READ_DONE", "watch.notify", "history:days", "history:hours", "history:heart_rate", "history:nights",
            "history:workouts", "read:PHONE_STATE", "read:BODY_PROFILE", JsTimers.PERMISSION, JsStorage.PERMISSION, JsUi.PERMISSION_TODAY),
    )

    /** Installed from the official repository. */
    private fun repoSource(id: String) = OfficialPlugins.source("pulse-squared-official-plugins-${"b".repeat(40)}/$id")

    /** Installed from the old official channel the repository replaced (kept so by a data import). */
    private fun oldChannel(id: String) = PluginSource(PluginSource.Kind.CHANNEL, channel = "Official", channelUrl = Channels.OFFICIAL_ID, path = id)

    private fun installOld(store: UserPluginStore, id: String, source: PluginSource = repoSource(id)) {
        val old = files("installed/$id")
        assertTrue(ManifestParser.parse(old.manifestText!!) !is ManifestResult.Ok)
        store.save(StoredPlugin(id, old, on = true, approved = approved.getValue(id), source = source))
    }

    private fun version(store: UserPluginStore, id: String) = (ManifestParser.parse(store.load(id)!!.files.manifestText!!) as ManifestResult.Ok).manifest.version

    private fun lookOfTesting(source: (String) -> PluginSource): Pair<FakeHost, JsRuntimePlugin> = runBlocking {
        val host = FakeHost()
        val store = UserPluginStore(host.storage())
        listOf("weather", "stress").forEach { installOld(store, it, source(it)) }
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        rt.catalogFetch = Testing()
        rt.catalogBranch = OfficialPlugins.TESTING_BRANCH
        rt.githubFetch = GitHubFetch { _, _, _ -> null }
        rt.activate(host)
        rt.refreshCatalogIfStale(force = true)
        host to rt
    }

    private fun lookLines() = lines.filter { it.first == "App" && "official look" in it.second }.map { it.second }

    @Test fun theTestingFilesPassTheCheck() = runBlocking {
        for (id in listOf("weather", "stress")) {
            val report = PluginCheck.check(files("testing/$id"), QuickJsEngine())
            assertTrue("$id: ${report.errors}", report.ok)
        }
        val entries = PluginCatalog.entries((ZipTree.read(zip("e".repeat(40))) as ZipTree.Result.Ok).tree)
        assertEquals(listOf("stress 0.2.0", "weather 0.2.2"), entries.map { it.id + " " + it.manifest.version })
    }

    @Test fun theLibraryTakesEachUpdateWithoutAsking() = runBlocking {
        val store = UserPluginStore(MemStorage())
        val library = PluginLibrary(store, QuickJsEngine()) { 1_000L }
        for (id in listOf("weather", "stress")) {
            installOld(store, id)
            val offer = library.offer(id, files("testing/$id"), OfficialPlugins.source(id), autoInstall = true)
            assertEquals("$id: ${library.change(id)?.newPermissions}", Offer.Ready, offer)
        }
    }

    @Test fun aLookOfTheTestingBranchInstallsBoth() = runBlocking {
        val (host, rt) = lookOfTesting(::repoSource)
        val store = UserPluginStore(host.storage())
        assertEquals("0.2.2", version(store, "weather"))
        assertEquals("0.2.0", version(store, "stress"))
        assertTrue(JsRuntimePlugin.userPluginStates().filter { it.id in setOf("weather", "stress") }.all { it.on && it.running })
        assertEquals(
            listOf(
                "Plugins: official look (testing): Stress 0.1.0 (stress): update Stress 0.2.0 installed",
                "Plugins: official look (testing): Weather 0.1.3 (weather): update Weather 0.2.2 installed",
            ),
            lookLines(),
        )
        rt.deactivate()
    }

    /**
     * Installed from the old official channel, as a data import from an older install brings them back: the look
     * updates them as the repository's own, and they follow the repository from then on.
     */
    @Test fun pluginsOfTheOldOfficialChannelGetTheRepositorysUpdates() = runBlocking {
        val (host, rt) = lookOfTesting(::oldChannel)
        val store = UserPluginStore(host.storage())
        assertEquals("0.2.2", version(store, "weather"))
        assertEquals("0.2.0", version(store, "stress"))
        assertTrue(OfficialPlugins.isFrom(store.load("weather")!!.source) && store.load("weather")!!.source.channelUrl == OfficialPlugins.REPO.id)
        assertTrue(JsRuntimePlugin.userPluginStates().filter { it.id in setOf("weather", "stress") }.all { it.on && it.running })
        assertTrue(rt.folderView.changes.isEmpty())
        rt.deactivate()
    }

    /** A store written before sources were kept loads as Example: such a plugin gets the repository's update too. */
    @Test fun pluginsWithNoStoredSourceGetTheRepositorysUpdates() = runBlocking {
        val (host, rt) = lookOfTesting { PluginSource.EXAMPLE }
        val store = UserPluginStore(host.storage())
        assertEquals("0.2.2", version(store, "weather"))
        assertEquals("0.2.0", version(store, "stress"))
        assertEquals(OfficialPlugins.REPO.id, store.load("weather")!!.source.channelUrl)
        assertTrue(JsRuntimePlugin.userPluginStates().filter { it.id in setOf("weather", "stress") }.all { it.on && it.running })
        assertTrue(rt.folderView.changes.isEmpty())
        rt.deactivate()
    }

    /** One that stays behind says why under the App tag: here a copy from a repository of the person's own. */
    @Test fun aPluginTheLookCannotUpdateSaysWhy() = runBlocking {
        val (host, rt) = lookOfTesting { PluginSource(PluginSource.Kind.CHANNEL, channel = "GitHub someone/plugins", channelUrl = GitHubRepo.PREFIX + "someone/plugins", path = it) }
        assertEquals("0.1.3", ManifestParser.header(UserPluginStore(host.storage()).load("weather")!!.files.manifestText!!)!!.version)
        assertEquals(
            listOf(
                "Plugins: official look (testing): Stress 0.1.0 (stress): the list has Stress 0.2.0, not offered, its source: From GitHub someone/plugins",
                "Plugins: official look (testing): Weather 0.1.3 (weather): the list has Weather 0.2.2, not offered, its source: From GitHub someone/plugins",
            ),
            lookLines(),
        )
        rt.deactivate()
    }
}
