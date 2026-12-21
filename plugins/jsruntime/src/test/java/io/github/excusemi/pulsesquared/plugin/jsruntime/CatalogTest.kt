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

    /**
     * The repository as GitHub zips it: one top folder with the commit, then the files. [extra] adds files. [codeload]:
     * as codeload.github.com has it ("<name>-<full sha>/" and a folder entry first), else as the API's zipball.
     */
    private fun zip(sha: String, extra: Map<String, String> = emptyMap(), codeload: Boolean = false): ByteArray {
        val top = if (codeload) "pulse-squared-official-plugins-$sha/" else "ExcuseMi-pulse-squared-official-plugins-${sha.take(7)}/"
        val files = fixture.walkTopDown().filter { it.isFile }.associate { it.relativeTo(fixture).invariantSeparatorsPath to it.readText() } + extra
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            if (codeload) { z.putNextEntry(ZipEntry(top)); z.closeEntry() }
            files.forEach { (n, t) -> z.putNextEntry(ZipEntry(top + n)); z.write(t.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    /**
     * github.com with the official repository: its refs list and codeload's zips (the API is not needed and answers 404).
     * [testingSha]: the testing branch's newest commit (null: the branch is not there). [asked]: "refs", "zip/<sha>".
     */
    private inner class FakeRepo(var sha: String = "a".repeat(40), var extra: Map<String, String> = emptyMap(), var offline: Boolean = false, var testingSha: String? = null) : GitHubFetch {
        val asked = mutableListOf<String>()
        /** github.com's refs list does not answer (503): the API is asked. */
        var refsDown = false
        /** The API refuses (403) with this reset time; null: it answers 404. */
        var apiLimitedUntil: Long? = null

        override fun answer(url: String, accept: String, maxBytes: Int): GitHubAnswer? =
            get(url, accept, maxBytes)?.let { GitHubAnswer(it.first, it.second, if (it.first == 403) apiLimitedUntil else null) }

        override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>? {
            if (offline) return null
            val repo = OfficialPlugins.REPO.repo
            val testing = testingSha
            if (url == GitHubReader.refsUrl(repo)) {
                asked += "refs"
                if (refsDown) return 503 to null
                return 200 to refsList(*listOfNotNull("main" to sha, testing?.let { "testing" to it }).toTypedArray())
            }
            asked += url.substringAfter("https://codeload.github.com/$repo/").substringAfter("/repos/")
            if (url.startsWith(GitHubSync.API) && apiLimitedUntil != null) return 403 to null
            return when (url) {
                GitHubReader.zipUrl(repo, sha) -> 200 to zip(sha, extra, codeload = true)
                testing?.let { GitHubReader.zipUrl(repo, it) } -> 200 to zip(testing, triggers, codeload = true)
                else -> 404 to null
            }
        }
    }

    /** codeload's layout reads as the API's did: the same plugins and folders under the top folder. */
    @Test fun codeloadsZipReadsLikeTheApis() {
        val sha = "b".repeat(40)
        fun read(codeload: Boolean) = PluginCatalog.entries((ZipTree.read(zip(sha, triggers, codeload)) as ZipTree.Result.Ok).tree)
        val api = read(false)
        val cl = read(true)
        assertEquals(api.map { it.id }, cl.map { it.id })
        assertEquals(api.map { it.folder.substringAfter('/') }, cl.map { it.folder.substringAfter('/') })
        assertEquals("pulse-squared-official-plugins-$sha/doorbell", cl.first().folder)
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
              facts:
                - {id: home}
              triggers:
                - {id: rang, name: rang_name}
              conditions:
                - {id: home, fact: home, name: Someone at the door}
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
        assertEquals("New GitHub notifications for your routines, at most 3 at a time of each kind.", en.line)
        assertEquals(listOf("GitHub token"), en.needs)
        assertEquals(listOf("Reviews and mentions", "Comments and updates", "CI"), en.triggers)
        val nl = gh.texts("nl")
        assertEquals("GitHub-meldingen", nl.name)
        assertEquals("Nieuwe GitHub-meldingen voor je routines, hooguit 3 tegelijk van elke soort.", nl.line)
        assertEquals(listOf("GitHub-token"), nl.needs)
        assertEquals(listOf("Reviews en vermeldingen", "Reacties en updates", "CI"), nl.triggers)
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
        assertTrue(nl.triggers.toString(), nl.triggers.containsAll(listOf("Regen vandaag", "Veel pollen vandaag", "Slechte luchtkwaliteit vandaag")))
        assertEquals("Het regent", nl.conditions.first())
        assertEquals(12, nl.conditions.size)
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
        assertEquals("refs", repo.asked.first())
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
        assertEquals(listOf("refs"), repo.asked)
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

    @Test(timeout = 60_000) fun aListOverTheSettingLimitIsKeptInItsOwnFileAndReadAgainOnlyForANewCommit() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("catalog").toFile()
        try {
            // Three plugins of about 30 KB each: together over a setting's 64K characters.
            val big = "// " + "x".repeat(30_000) + "\n"
            val bigs = (1..3).flatMap { i ->
                listOf("big$i/manifest.yaml" to "id: big$i\nname: Big $i\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\ndescription: Big.\n", "big$i/index.js" to big)
            }.toMap()
            val repo = FakeRepo(extra = bigs)
            val files = PluginStoreFiles(File(dir, PluginStoreFiles.EXPORT_DIR))
            val host = FakeHost()
            val rt = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
            rt.storeFiles = files
            rt.catalogFetch = repo
            rt.githubFetch = GitHubFetch { _, _, _ -> null }
            rt.activate(host)
            rt.refreshCatalogIfStale(force = true)
            rt.deactivate()
            assertTrue(files.catalogFile().length() > 65_536)
            assertEquals(null, host.storage().get(PluginCatalog.CACHE_KEY))

            // After a restart: the list from the file, the same commit not downloaded again.
            repo.asked.clear()
            val again = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
            again.storeFiles = files
            again.catalogFetch = repo
            again.githubFetch = GitHubFetch { _, _, _ -> null }
            again.activate(host)
            assertEquals(listOf("big1", "big2", "big3", "github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
            assertEquals(big, JsRuntimePlugin.catalog.value.entries.single { it.id == "big2" }.files.files["index.js"])
            again.refreshCatalogIfStale(force = true)
            assertEquals(listOf("refs"), repo.asked)

            // A new commit: downloaded and kept.
            repo.asked.clear()
            repo.sha = "e".repeat(40)
            repo.extra = emptyMap()
            again.refreshCatalogIfStale(force = true)
            assertEquals(2, repo.asked.size)
            assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
            assertEquals("e".repeat(40), PluginCatalog.cachedSha(DiskStoreFile(files.catalogFile()), "main"))
            again.deactivate()
        } finally { dir.deleteRecursively() }
    }

    @Test fun anUpdateOfOneTakenFromItComesOthersStayListed() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("github_notifications"))
        val manifest = File(fixture, "github_notifications/manifest.yaml").readText().replace("version: 0.3.0", "version: 0.3.1")
        repo.sha = "c".repeat(40)
        repo.extra = triggers + ("github_notifications/manifest.yaml" to manifest)
        rt.refreshCatalogIfStale(force = true)
        val p = UserPluginStore(host.storage()).load("github_notifications")!!
        assertTrue(p.files.manifestText!!.contains("version: 0.3.1"))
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

    /**
     * The testing build reads the "testing" branch, the public one "main"; the cached list is of one branch, so a
     * switch reads the other again (also its same-looking commit) and does not show the old branch's list meanwhile.
     */
    @Test fun eachBranchIsReadAndCachedOnItsOwn() = runBlocking {
        val repo = FakeRepo(testingSha = "f".repeat(40))
        val host = FakeHost()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        rt.catalogFetch = repo
        rt.catalogBranch = OfficialPlugins.TESTING_BRANCH
        rt.githubFetch = GitHubFetch { _, _, _ -> null }
        rt.activate(host)
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listOf("refs", "zip/" + "f".repeat(40)), repo.asked)
        assertEquals(listOf("doorbell", "github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
        rt.deactivate()

        // The same storage in a build on "main": the testing list is not shown, and main is read in full.
        repo.asked.clear()
        repo.offline = true
        val main = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        main.catalogFetch = repo
        main.githubFetch = GitHubFetch { _, _, _ -> null }
        main.activate(host)
        assertEquals(emptyList<String>(), JsRuntimePlugin.catalog.value.entries.map { it.id })
        repo.offline = false
        main.refreshCatalogIfStale(force = true)
        assertEquals(listOf("refs", "zip/" + "a".repeat(40)), repo.asked)
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
        main.deactivate()

        // Same commit on both branches: a switch still reads it again.
        val file = KvStoreFile(host.storage(), PluginCatalog.CACHE_KEY)
        assertEquals("a".repeat(40), PluginCatalog.cachedSha(file, "main"))
        assertEquals(null, PluginCatalog.cachedSha(file, "testing"))
        assertTrue(PluginCatalog.load(file, "testing").isEmpty())
    }

    /**
     * GitHub's API limit reached while the refs list does not answer: the cached list stays, the API is not asked
     * again before the limit's end (only the refs list, which is not counted), and is asked after it.
     */
    @Test fun atTheApiLimitTheCachedListStaysAndTheApiWaitsForTheReset() = runBlocking {
        var now = 20 * 60_000L
        val repo = FakeRepo()
        val host = FakeHost()
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.catalogFetch = repo
        rt.githubFetch = GitHubFetch { _, _, _ -> null }
        rt.activate(host)
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })

        repo.refsDown = true
        repo.apiLimitedUntil = now + 30 * 60_000L
        repo.asked.clear()
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listOf("refs", "ExcuseMi/pulse-squared-official-plugins/commits/main"), repo.asked)
        assertTrue(JsRuntimePlugin.catalog.value.unreachable)
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })
        assertEquals(now + 30 * 60_000L, rt.githubLimit.until)

        // Twice more within the minute: the API is not asked, the list stays.
        repo.asked.clear()
        repeat(2) { now += 20_000L; rt.refreshCatalogIfStale(force = true) }
        assertEquals(listOf("refs", "refs"), repo.asked)
        assertEquals(listOf("github_notifications"), JsRuntimePlugin.catalog.value.entries.map { it.id })

        // After the reset: asked again; the refs list back, the API not needed.
        now += 30 * 60_000L
        repo.apiLimitedUntil = null
        repo.asked.clear()
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listOf("refs", "ExcuseMi/pulse-squared-official-plugins/commits/main"), repo.asked)
        repo.refsDown = false
        repo.asked.clear()
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listOf("refs"), repo.asked)
        assertFalse(JsRuntimePlugin.catalog.value.unreachable)
        rt.deactivate()
    }

    private fun clocked(repo: FakeRepo, clock: () -> Long): Pair<JsRuntimePlugin, FakeHost> = runBlocking {
        val host = FakeHost()
        val rt = JsRuntimePlugin(QuickJsEngine(), clock)
        rt.catalogFetch = repo
        rt.githubFetch = GitHubFetch { _, _, _ -> null }
        rt.activate(host)
        rt to host
    }

    @Test fun aPluginOverTheLimitIsNamedNotDroppedSilently() {
        val huge = mapOf(
            "huge/manifest.yaml" to "id: huge\nname: Huge\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\n",
            "huge/index.js" to "// " + "x".repeat(PluginTree.MAX_PLUGIN_BYTES) + "\n",
        )
        val read = PluginCatalog(FakeRepo(extra = huge), limit = GitHubLimit { 0L }).read(null) as CatalogRead.Fresh
        assertEquals(listOf("github_notifications"), read.entries.map { it.id })
        assertTrue(read.errors.toString(), read.errors.single().contains("huge/manifest.yaml") && read.errors.single().contains("too big"))
    }

    @Test fun aFailedLookIsTriedAgainSoonNotTheNextDay() = runBlocking {
        var now = 1_800_000_000_000L
        val repo = FakeRepo(offline = true)
        val (rt, _) = clocked(repo) { now }
        rt.sync()
        assertTrue(JsRuntimePlugin.catalog.value.unreachable)
        repo.offline = false
        repo.asked.clear()
        now += JsRuntimePlugin.CATALOG_RETRY_MS + 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), "refs" in repo.asked)
        assertFalse(JsRuntimePlugin.catalog.value.unreachable)
        // A look that worked: the next one a day later, as before.
        repo.asked.clear()
        now += JsRuntimePlugin.CATALOG_RETRY_MS + 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), repo.asked.isEmpty())
        rt.deactivate()
    }

    /**
     * An app update to a new plugin interface: the installed plugins may need their versions for it, so the repository
     * is looked at the next sync, not a day after the last look. The look after it waits a day again.
     */
    @Test fun aNewPluginInterfaceMakesALookDueAtOnce() = runBlocking {
        var now = 1_800_000_000_000L
        val repo = FakeRepo()
        val (rt, host) = clocked(repo) { now }
        rt.sync()
        assertEquals(PluginApi.VERSION, host.storage().get(PluginCatalog.SPI_KEY))
        // The last look was by an app with an older interface, a minute ago.
        host.storage().put(PluginCatalog.SPI_KEY, "0.4.9")
        repo.asked.clear()
        now += 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), "refs" in repo.asked)
        assertEquals(PluginApi.VERSION, host.storage().get(PluginCatalog.SPI_KEY))
        repo.asked.clear()
        now += 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), repo.asked.isEmpty())
        rt.deactivate()
    }

    /** A plugin made for another plugin interface is not listed but counted: the list can say none fits this app. */
    @Test fun aPluginForAnotherInterfaceIsCountedNotListed() = runBlocking {
        val repo = FakeRepo(extra = mapOf("old/manifest.yaml" to "id: old\nname: Old\nversion: 0.1.3\nspi: 0.4.9\ndescription: Old.\n", "old/index.js" to ""))
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        val state = JsRuntimePlugin.catalog.value
        assertEquals(listOf("github_notifications"), state.entries.map { it.id })
        assertEquals(1, state.leftOut)
        assertFalse(state.unreachable)
        assertEquals("1", host.storage().get(PluginCatalog.LEFT_OUT_KEY))
        rt.deactivate()
    }

    /** The cached list holds only what the app of its look could run: an app with another interface reads the same commit again. */
    @Test fun anotherInterfaceReadsTheSameCommitAgain() = runBlocking {
        var now = 1_800_000_000_000L
        val repo = FakeRepo()
        val (rt, host) = clocked(repo) { now }
        rt.sync()
        host.storage().put(PluginCatalog.SPI_KEY, "0.4.9")
        repo.asked.clear()
        now += 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), repo.asked.any { it != "refs" })
        rt.deactivate()
    }

    /** Any app update makes the repository due at the next sync, once: the look after it waits a day again. */
    @Test fun aNewAppVersionMakesALookDueOnce() = runBlocking {
        var now = 1_800_000_000_000L
        val repo = FakeRepo()
        val (rt, host) = clocked(repo) { now }
        rt.sync()
        assertEquals("test", host.storage().get(PluginCatalog.APP_KEY))
        // The last look was by the version before, a minute ago.
        host.storage().put(PluginCatalog.APP_KEY, "0.1.1")
        repo.asked.clear()
        now += 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), "refs" in repo.asked)
        assertEquals("test", host.storage().get(PluginCatalog.APP_KEY))
        repo.asked.clear()
        now += 60_000L
        rt.sync()
        assertTrue(repo.asked.toString(), repo.asked.isEmpty())
        rt.deactivate()
    }

    /**
     * A plugin of the repository that is on but made for an older interface: the repository is looked at again an hour
     * after the last look, not a day after it, and not sooner.
     */
    @Test fun aPluginWaitingForItsUpdateMakesALookDueAfterAnHour() = runBlocking {
        var now = 1_800_000_000_000L
        val repo = FakeRepo()
        val (first, host) = clocked(repo) { now }
        first.refreshCatalogIfStale(force = true)
        assertTrue(first.getFromCatalog("github_notifications"))
        first.deactivate()
        val store = UserPluginStore(host.storage())
        val listed = store.load("github_notifications")!!
        val old = listed.files.files.getValue(Manifest.FILE).replace(Regex("(?m)^spi: .*$"), "spi: 0.4.9")
        store.save(listed.copy(on = true, files = PluginFiles(listed.files.files + (Manifest.FILE to old))))
        now += 60_000L
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }.also {
            it.catalogFetch = repo
            it.githubFetch = GitHubFetch { _, _, _ -> null }
            it.activate(host)
        }
        assertFalse(JsRuntimePlugin.userPluginStates().single { it.id == "github_notifications" }.running)
        repo.asked.clear()
        rt.sync()
        assertTrue("not within the hour: ${repo.asked}", repo.asked.isEmpty())
        now += JsRuntimePlugin.STUCK_EVERY_MS
        rt.sync()
        assertTrue(repo.asked.toString(), "refs" in repo.asked)
        assertEquals("the look took the list's version", listed.files, store.load("github_notifications")!!.files)
        // Running again: no more hourly looks.
        repo.asked.clear()
        now += JsRuntimePlugin.STUCK_EVERY_MS
        rt.sync()
        assertTrue(repo.asked.toString(), repo.asked.isEmpty())
        rt.deactivate()
    }

    @Test fun aRestoredPluginGetsTheUpdateTheListHas() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("github_notifications"))
        val before = UserPluginStore(host.storage()).load("github_notifications")!!.files
        rt.removePlugin("github_notifications")
        // The list moves on while it is removed.
        val index = File(fixture, "github_notifications/index.js").readText()
        repo.sha = "c".repeat(40)
        repo.extra = mapOf("github_notifications/index.js" to index + "\n// next\n")
        rt.refreshCatalogIfStale(force = true)
        rt.restore("github_notifications")
        val now = UserPluginStore(host.storage()).load("github_notifications")!!.files
        assertTrue(now != before)
        assertEquals(index + "\n// next\n", now.files["index.js"])
        rt.deactivate()
    }

    @Test fun aPluginBehindTheCachedListIsUpdatedAtTheNextLook() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("github_notifications"))
        val store = UserPluginStore(host.storage())
        val listed = store.load("github_notifications")!!
        // The app ended between keeping the new list and updating the plugin: it still has the files of before.
        store.save(listed.copy(files = PluginFiles(listed.files.files + ("index.js" to listed.files.files.getValue("index.js") + "// old\n"))))
        rt.refreshCatalogIfStale(force = true)
        assertEquals(listed.files, store.load("github_notifications")!!.files)
        rt.deactivate()
    }

    /**
     * An app that could not read the installed version's permissions left the list's update waiting for the OK; the
     * next look of an app that counts what the person approved takes it, also when the commit is the same.
     */
    @Test fun anUpdateLeftWaitingByAnOlderAppGoesInAtTheNextLook() = runBlocking {
        val repo = FakeRepo()
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("github_notifications"))
        val store = UserPluginStore(host.storage())
        val listed = store.load("github_notifications")!!
        val manifest = listed.files.files.getValue(Manifest.FILE)
        val oldManifest = manifest.replace(Regex("(?m)^spi: .*$"), "spi: 0.4.9")
        assertTrue(oldManifest != manifest)
        // Installed: a version made for an older interface, its permissions approved; the list's version waits.
        store.save(listed.copy(files = PluginFiles(listed.files.files + (Manifest.FILE to oldManifest))))
        store.setPending("github_notifications", PendingVersion(listed.files.files, listed.source, 500L))
        rt.refreshCatalogIfStale(force = true)
        assertEquals(null, store.pending("github_notifications"))
        assertEquals(listed.files, store.load("github_notifications")!!.files)
        assertTrue(rt.folderView.changes.isEmpty())
        rt.deactivate()
    }

    // A backup restored: its plugins come back off and not approved, the backup's switch and approvals kept aside
    // (as Import data writes them: <id>.restored_on, <id>.restored_approved).

    private fun restoredFromBackup(host: FakeHost, id: String, on: Boolean, approved: Set<String>) {
        val st = UserPluginStore(host.storage())
        st.save(st.load(id)!!.copy(on = false, approved = emptySet()))
        host.storage().putAll(mapOf("$id.${UserPluginStore.RESTORED_ON}" to "yes".takeIf { on }, "$id.${UserPluginStore.RESTORED_APPROVED}" to approved.joinToString(" ")))
    }

    private fun startAgain(repo: FakeRepo, host: FakeHost): JsRuntimePlugin = runBlocking {
        JsRuntimePlugin(QuickJsEngine()) { 1_000L }.also {
            it.catalogFetch = repo
            it.githubFetch = GitHubFetch { _, _, _ -> null }
            it.activate(host)
        }
    }

    private fun weatherEntry() = JsRuntimePlugin.catalog.value.entries.single { it.id == "weather" }

    @Test fun anOfficialPluginRestoredComesBackOnApprovedAndRunning() = runBlocking {
        val repo = FakeRepo(extra = weather)
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("weather"))
        val asked = weatherEntry().manifest.permissions.toSet()
        rt.deactivate()
        restoredFromBackup(host, "weather", on = true, approved = asked)
        repo.offline = true
        val back = startAgain(repo, host)
        val p = UserPluginStore(host.storage()).load("weather")!!
        assertTrue(p.on)
        assertEquals(asked, p.approved)
        assertTrue(JsRuntimePlugin.userPluginStates().single { it.id == "weather" }.running)
        assertEquals(null, UserPluginStore(host.storage()).restored("weather"))
        back.deactivate()
    }

    @Test fun aPluginOfAnotherSourceRestoredStaysOffAndWaitsForApproval() = runBlocking {
        val repo = FakeRepo(extra = weather)
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        assertTrue(rt.getFromCatalog("weather"))
        val asked = weatherEntry().manifest.permissions.toSet()
        rt.deactivate()
        // The same code, but from a file or another repository: the backup's approvals are not taken.
        UserPluginStore(host.storage()).setSource("weather", PluginSource.IMPORT)
        restoredFromBackup(host, "weather", on = true, approved = asked)
        repo.offline = true
        val back = startAgain(repo, host)
        val p = UserPluginStore(host.storage()).load("weather")!!
        assertFalse(p.on)
        assertTrue(p.approved.isEmpty())
        assertFalse(JsRuntimePlugin.userPluginStates().single { it.id == "weather" }.seen)
        assertEquals(null, UserPluginStore(host.storage()).restored("weather"))
        back.deactivate()
    }

    @Test fun anOfficialPluginRestoredWhoseUpdateAsksForMoreRunsWithOnlyTheNewPermissionWaiting() = runBlocking {
        val repo = FakeRepo(extra = weather)
        val (rt, host) = runtime(repo)
        rt.refreshCatalogIfStale(force = true)
        val e = weatherEntry()
        rt.deactivate()
        // The backup has an older version that did not fetch air quality, approved in full.
        val extra = "fetch:air-quality-api.open-meteo.com"
        val olderManifest = e.files.files.getValue(Manifest.FILE)
            .replace("version: ${e.manifest.version}", "version: 0.0.9")
            .replace("fetch: [api.open-meteo.com, air-quality-api.open-meteo.com]", "fetch: [api.open-meteo.com]")
        val st = UserPluginStore(host.storage())
        st.save(StoredPlugin("weather", PluginFiles(e.files.files + (Manifest.FILE to olderManifest)), on = false, approved = emptySet(), source = OfficialPlugins.source(e.folder)))
        val asked = e.manifest.permissions.toSet()
        assertTrue(extra in asked)
        restoredFromBackup(host, "weather", on = true, approved = asked - extra)
        val back = startAgain(repo, host)
        back.refreshCatalogIfStale(force = true)
        val p = st.load("weather")!!
        assertEquals(e.files, p.files)
        assertTrue(p.on)
        assertEquals(asked - extra, p.approved)
        assertTrue(JsRuntimePlugin.userPluginStates().single { it.id == "weather" }.running)
        back.deactivate()
    }
}
