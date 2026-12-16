package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Plugins from a public GitHub repository: no token, a new plugin waits, an update installs, the same commit is not taken twice (the test host speaks Dutch). */
class GitHubSyncTest {
    private val repo = GitHubRepo("someone/my-plugins")

    /** A GitHub with one public repository ([private]: GitHub answers 404): its head [sha] and a zip of a pack with one plugin of [version] and [actions]. */
    private inner class FakeGitHub(var sha: String, var version: String = "0.1.0", var actions: String = "[watch.setSetting:note]", var other: Boolean = false, var private: Boolean = false) : GitHubFetch {
        val asked = mutableListOf<String>()
        /** The folder of the pack in the repository. */
        var dir = "mine"
        /** More files of the repository, by path in it. */
        var extra: Map<String, String> = emptyMap()
        /** github.com's refs list and codeload's zip ([asked] "refs", "zip/<sha>"); the API is not needed and answers 404. */
        override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?> {
            val r = "someone/my-plugins"
            asked += if (url == GitHubReader.refsUrl(r)) "refs" else url.substringAfter("https://codeload.github.com/$r/").substringAfter("/repos/$r/")
            // A private repository asks to sign in.
            if (private) return (if (url == GitHubReader.refsUrl(r)) 401 else 404) to null
            return when (url) {
                GitHubReader.refsUrl(r) -> 200 to refsList("main" to sha)
                GitHubReader.zipUrl(r, sha) -> 200 to zip()
                else -> 404 to null
            }
        }

        fun zip(): ByteArray {
            val top = "someone-my-plugins-${sha.take(7)}/"
            val files = mapOf(
                "README.md" to "my plugins",
                "$dir/pack.yaml" to "id: mine\nname: Mine\nversion: 0.1.0\n",
                "$dir/note/manifest.yaml" to "id: note\nname: Note\nversion: $version\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  actions: $actions\n",
                "$dir/note/index.js" to "on('WATCH_BUTTON_PRESSED', () => watch.setSetting('note', '$version'));\n",
            ) + extra + if (!other) emptyMap() else mapOf(
                "$dir/other/manifest.yaml" to "id: other\nname: Other\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  actions: [watch.setSetting:note]\n",
                "$dir/other/index.js" to "on('WATCH_BUTTON_PRESSED', () => watch.setSetting('note', '1'));\n",
            )
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(top + n)); z.write(t.toByteArray()); z.closeEntry() } }
            return out.toByteArray()
        }
    }

    private fun sha(c: Char) = c.toString().repeat(40)

    private fun runtime(gh: FakeGitHub, trusted: Boolean = false, owned: GitHubRepo = repo, before: (FakeHost) -> Unit = {}): Pair<JsRuntimePlugin, FakeHost> = runBlocking {
        val host = FakeHost()
        GitHubSources.setRepos(host.storage(), listOf(owned.copy(trusted = trusted)))
        before(host)
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        rt.githubFetch = gh
        rt.activate(host)
        rt to host
    }

    @Test fun aPrivateRepositoryIsNotReachableAndCanBeRemoved() = runBlocking {
        val gh = FakeGitHub(sha('a'), private = true)
        val (rt, host) = runtime(gh)
        val r = rt.checkGitHub()
        assertEquals(listOf("someone/my-plugins: niet bereikbaar (repository's moeten openbaar zijn), of er is geen branch main"), r.errors)
        assertEquals(listOf("refs"), gh.asked)
        rt.removeGitHub(repo.repo)
        assertTrue(GitHubSources.repos(host.storage()).isEmpty())
    }

    @Test fun newWaitsUpdateInstallsSameCommitIsNotTakenAgainMorePermissionsWait() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh)
        // New: waits for the OK, from "GitHub someone/my-plugins".
        val first = rt.checkGitHub()
        assertTrue(first.lines.toString(), first.lines.any { "Note 0.1.0" in it })
        val change = rt.folderView.changes.single()
        assertEquals("mine__note", change.id)
        rt.approveChange("mine__note")
        assertEquals("From GitHub someone/my-plugins", rt.views["mine__note"]!!.stored.source.label)
        // The list names the source once, as a heading over its plugins: the row says only whether it is on.
        assertEquals(mapOf("mine__note" to "GitHub someone/my-plugins"), rt.listExtras().groups)
        assertTrue(rt.ui!!.userPlugins().single { it.id == "mine__note" }.status.let { "GitHub" !in it && "From" !in it })
        // The same commit: only the head is asked.
        gh.asked.clear()
        rt.checkGitHub()
        assertEquals(listOf("refs"), gh.asked)
        // A new commit with the same permissions: installed at once.
        gh.sha = sha('b'); gh.version = "0.2.0"
        rt.checkGitHub()
        assertEquals("0.2.0", rt.views["mine__note"]!!.manifest!!.version)
        assertTrue(rt.folderView.changes.isEmpty())
        // One that asks more: waits.
        gh.sha = sha('c'); gh.version = "0.3.0"; gh.actions = "[watch.setSetting:note, watch.setSetting:step_goal]"
        rt.checkGitHub()
        assertEquals("0.2.0", rt.views["mine__note"]!!.manifest!!.version)
        assertEquals(listOf("watch.setSetting:step_goal"), rt.folderView.changes.single().newPermissions)
    }

    @Test fun trustedNewPluginInstallsAtOnceAndSaysSo() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh, trusted = true)
        val r = rt.checkGitHub()
        assertEquals("mine__note", rt.views.keys.single())
        assertTrue(rt.folderView.changes.isEmpty())
        assertTrue(r.lines.toString(), r.lines.any { "Note 0.1.0" in it && "vertrouwde" in it })
        // Installed, but nothing new runs by itself: it waits off for the person.
        assertFalse(rt.views["mine__note"]!!.stored.on)
    }

    @Test fun trustedPermissionIncreaseInstallsAndNamesTheNewPermission() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh, trusted = true)
        rt.checkGitHub()
        gh.sha = sha('b'); gh.version = "0.2.0"; gh.actions = "[watch.setSetting:note, watch.setSetting:step_goal]"
        val r = rt.checkGitHub()
        assertEquals("0.2.0", rt.views["mine__note"]!!.manifest!!.version)
        assertTrue(rt.folderView.changes.isEmpty())
        assertTrue(r.lines.toString(), r.lines.any { "watch.setSetting:step_goal" in it })
    }

    @Test fun untrustedNewPluginWaits() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh, trusted = false)
        rt.checkGitHub()
        assertTrue(rt.views.isEmpty())
        assertEquals("mine__note", rt.folderView.changes.single().id)
    }

    @Test fun aFolderRemovedFromATrustedRepositoryIsUninstalled() = runBlocking {
        val gh = FakeGitHub(sha('a'), other = true)
        val (rt, _) = runtime(gh, trusted = true)
        rt.checkGitHub()
        assertEquals(setOf("mine__note", "mine__other"), rt.views.keys.toSet())
        gh.sha = sha('b'); gh.other = false
        val r = rt.checkGitHub()
        assertEquals(setOf("mine__note"), rt.views.keys.toSet())
        assertTrue(rt.folderView.changes.isEmpty())
        assertTrue(r.lines.toString(), r.lines.any { "Other" in it && "verwijderd" in it })
    }

    @Test fun aFolderRenamedInATrustedRepositoryKeepsItsPluginsAndARemovalAfterItStillWorks() = runBlocking {
        val gh = FakeGitHub(sha('a'), other = true)
        val (rt, _) = runtime(gh, trusted = true)
        rt.checkGitHub()
        assertEquals(setOf("mine__note", "mine__other"), rt.views.keys.toSet())
        // The pack's folder gets another name, its files stay as they are: nothing is removed, nothing waits.
        gh.sha = sha('b'); gh.dir = "packs/mine"
        val moved = rt.checkGitHub()
        assertEquals(setOf("mine__note", "mine__other"), rt.views.keys.toSet())
        assertTrue(rt.folderView.changes.isEmpty())
        assertTrue(moved.lines.toString(), moved.lines.none { "verwijderd" in it })
        assertTrue(rt.views["mine__note"]!!.stored.source.path.orEmpty().endsWith("packs/mine/note"))
        // A plugin taken out of the renamed folder goes, the other stays.
        gh.sha = sha('c'); gh.other = false
        val r = rt.checkGitHub()
        assertEquals(setOf("mine__note"), rt.views.keys.toSet())
        assertTrue(r.lines.toString(), r.lines.any { "Other" in it && "verwijderd" in it })
    }

    @Test fun aFolderRemovedFromAnUntrustedRepositoryStays() = runBlocking {
        val gh = FakeGitHub(sha('a'), other = true)
        val (rt, _) = runtime(gh, trusted = false)
        rt.checkGitHub()
        rt.approveChange("mine__note"); rt.approveChange("mine__other")
        gh.sha = sha('b'); gh.other = false
        rt.checkGitHub()
        assertEquals(setOf("mine__note", "mine__other"), rt.views.keys.toSet())
        assertTrue(rt.folderView.changes.isEmpty())
    }

    @Test fun aDeclinedPluginIsNotReinstalledByATrustedRepository() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh, trusted = false)
        rt.checkGitHub()
        rt.declineChange("mine__note")
        // Now trusted: the same files come again, and stay declined.
        rt.setGitHubTrusted(repo.repo, true)
        gh.sha = sha('b')
        rt.checkGitHub()
        assertTrue(rt.views.isEmpty())
    }

    @Test fun anyRepositoryCanBeTrustedByThePerson() = runBlocking {
        val (rt, host) = runtime(FakeGitHub(sha('a')), owned = GitHubRepo("friend/plugins"))
        rt.setGitHubTrusted("friend/plugins", true)
        assertTrue(GitHubSources.repos(host.storage()).single().trusted)
        // An old stored list without the field reads as not trusted.
        host.storage().put(GitHubSources.REPOS_KEY, """[{"repo":"someone/my-plugins","branch":"main"}]""")
        assertFalse(GitHubSources.repos(host.storage()).single().trusted)
    }

    @Test fun aRepositoryFromItsNameOrLink() {
        assertEquals("someone/my-plugins", GitHubRepo.repoOf("https://github.com/someone/my-plugins.git"))
        assertEquals("someone/my-plugins", GitHubRepo.repoOf(" someone/my-plugins/ "))
        assertNull(GitHubRepo.repoOf("someone"))
        assertNull(GitHubRepo.repoOf("someone/../x"))
        assertEquals("main", GitHubRepo.branchOf(""))
        assertNull(GitHubRepo.branchOf("a b"))
    }

    @Test fun redirectsAreFollowed() {
        val sent = mutableListOf<String>()
        val r = GitHubHttp.follow("https://api.github.com/repos/someone/old-plugins/zipball/abc") { u ->
            sent += u
            when {
                u.contains("/repos/") -> GitHubHop(301, "https://api.github.com/repositories/42/zipball/abc", null)
                u.contains("/repositories/") -> GitHubHop(302, "https://codeload.github.com/someone/new-plugins/legacy.zip/abc", null)
                else -> GitHubHop(200, null, "zip".toByteArray())
            }
        }
        assertEquals(200, r.first)
        assertEquals("zip", r.second!!.decodeToString())
        assertEquals("codeload.github.com", java.net.URL(sent.last()).host)
        // More than five redirects, or one off HTTPS: given up.
        var hops = 0
        assertEquals(0 to null, GitHubHttp.follow("https://api.github.com/a") { hops++; GitHubHop(302, "https://api.github.com/a", null) })
        assertEquals(GitHubHttp.MAX_REDIRECTS + 1, hops)
        assertEquals(0 to null, GitHubHttp.follow("https://api.github.com/a") { GitHubHop(301, "http://api.github.com/b", null) })
    }

    /** [gh]'s repository, followed as [OLD]; GitHub names it [now] and numbers it [number]. */
    private class Renamed(val gh: GitHubFetch, var now: String = OLD, var number: Long = 42) : GitHubFetch {
        override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>? {
            // github.com and codeload answer for the old name too (they follow a rename).
            val mine = "someone/my-plugins"
            for (n in listOf(OLD, now)) {
                if (url == GitHubReader.refsUrl(n)) return gh.get(GitHubReader.refsUrl(mine), accept, maxBytes)
                if (url.startsWith("https://codeload.github.com/$n/")) return gh.get(GitHubReader.zipUrl(mine, url.substringAfterLast('/')), accept, maxBytes)
            }
            val path = url.removePrefix("${GitHubSync.API}/repos/")
            val name = listOf(OLD, now).firstOrNull { path == it || path.startsWith("$it/") } ?: return 404 to null
            if (path == name) return 200 to """{"id":$number,"full_name":"$now"}""".toByteArray()
            return gh.get("${GitHubSync.API}/repos/someone/my-plugins" + path.removePrefix(name), accept, maxBytes)
        }
    }

    private fun renamedRuntime(f: Renamed, followed: List<GitHubRepo> = listOf(GitHubRepo(OLD))): Pair<JsRuntimePlugin, FakeHost> = runBlocking {
        val host = FakeHost()
        GitHubSources.setRepos(host.storage(), followed)
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1_000L }
        rt.githubFetch = f
        rt.activate(host)
        rt to host
    }

    @Test fun aRenamedRepositoryMovesWithItsPluginsAndCommitAndUpdates() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val f = Renamed(gh)
        val (rt, host) = renamedRuntime(f)
        rt.checkGitHub(); rt.approveChange("mine__note")
        assertEquals("github:$OLD", rt.views["mine__note"]!!.stored.source.channelUrl)
        f.now = NEW; gh.sha = sha('b'); gh.version = "0.2.0"
        val r = rt.checkGitHub()
        val st = host.storage()
        assertEquals(listOf(GitHubRepo(NEW)), GitHubSources.repos(st))
        assertEquals("0.2.0", rt.views["mine__note"]!!.manifest!!.version)
        assertEquals("github:$NEW", rt.views["mine__note"]!!.stored.source.channelUrl)
        assertEquals("GitHub $NEW", rt.views["mine__note"]!!.stored.source.channel)
        assertEquals(sha('b'), GitHubSources.sha(st, GitHubRepo(NEW)))
        assertNull(GitHubSources.sha(st, GitHubRepo(OLD)))
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertTrue(r.lines.toString(), r.lines.any { OLD in it && NEW in it })
    }

    @Test fun bothNamesFollowedMergeIntoTheNewOneAndTheUpdateArrives() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val f = Renamed(gh)
        val (rt, host) = renamedRuntime(f)
        rt.checkGitHub(); rt.approveChange("mine__note")
        // Renamed with a new commit; the person followed the new name too, whose check refused the plugin and kept its commit.
        f.now = NEW; gh.sha = sha('b'); gh.version = "0.2.0"
        val st = host.storage()
        GitHubSources.setRepos(st, listOf(GitHubRepo(NEW, trusted = false), GitHubRepo(OLD, trusted = false)))
        GitHubSources.setSha(st, GitHubRepo(NEW), sha('b'))
        val r = rt.checkGitHub()
        assertEquals(listOf(GitHubRepo(NEW)), GitHubSources.repos(st))
        assertEquals("0.2.0", rt.views["mine__note"]!!.manifest!!.version)
        assertEquals("github:$NEW", rt.views["mine__note"]!!.stored.source.channelUrl)
        assertTrue(r.errors.toString(), r.errors.isEmpty())
    }

    @Test fun anotherRepositoryUnderTheNameTakesNothing() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val f = Renamed(gh)
        val (rt, _) = renamedRuntime(f)
        rt.checkGitHub(); rt.approveChange("mine__note")
        // The name now answers with another number: a new repository that took the old name.
        f.number = 7; gh.sha = sha('b'); gh.version = "0.2.0"
        val r = rt.checkGitHub()
        assertEquals("0.1.0", rt.views["mine__note"]!!.manifest!!.version)
        assertTrue(r.errors.toString(), r.errors.single().startsWith("$OLD: "))
        assertEquals("github:$OLD", rt.views["mine__note"]!!.stored.source.channelUrl)
    }

    @Test fun aMergeIntoANameFollowedForAnotherRepositoryIsRefused() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val f = Renamed(gh)
        val (rt, host) = renamedRuntime(f)
        rt.checkGitHub(); rt.approveChange("mine__note")
        val st = host.storage()
        // The new name is followed already, known with another number than the renamed repository's.
        GitHubSources.setRepos(st, listOf(GitHubRepo(OLD), GitHubRepo(NEW)))
        GitHubSources.setRepoId(st, GitHubRepo(NEW), 7)
        f.now = NEW; gh.sha = sha('b'); gh.version = "0.2.0"
        rt.checkGitHub()
        assertEquals(listOf(GitHubRepo(OLD), GitHubRepo(NEW)), GitHubSources.repos(st))
        assertEquals("github:$OLD", rt.views["mine__note"]!!.stored.source.channelUrl)
        assertEquals("0.1.0", rt.views["mine__note"]!!.manifest!!.version)
    }

    @Test fun aRemovedPluginGoesToTheRemovedListAndComesBackOnlyWithTheOk() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh, trusted = true)
        rt.checkGitHub()
        assertEquals("mine__note", rt.views.keys.single())
        rt.removePlugin("mine__note")
        assertTrue(rt.views.isEmpty())
        assertEquals("mine__note", rt.folderView.removed.single().id)
        // The trusted repository still has it, changed: it waits for the OK as a new plugin, it is not installed.
        gh.sha = sha('b'); gh.version = "0.2.0"
        rt.checkGitHub()
        assertTrue(rt.views.isEmpty())
        val c = rt.folderView.changes.single()
        assertEquals("mine__note", c.id)
        assertTrue(c.isNew)
        // Restored from the removed list: back as it was.
        rt.restore("mine__note")
        assertEquals("0.1.0", rt.views["mine__note"]!!.manifest!!.version)
    }

    @Test fun trustingARepositoryTakesWhatAlreadyWaits() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val (rt, _) = runtime(gh, trusted = false)
        rt.checkGitHub()
        assertEquals(listOf("mine__note"), rt.folderView.changes.map { it.id })
        rt.setGitHubTrusted(repo.repo, true)
        rt.checkGitHub()
        assertTrue(rt.folderView.changes.toString(), rt.folderView.changes.isEmpty())
        val v = rt.views["mine__note"]!!
        assertFalse("a new plugin stays off", v.stored.on)
    }

    @Test fun aKnownRepositoryTakesNothingWhileGitHubDoesNotSayWhichItIs() = runBlocking {
        val gh = FakeGitHub(sha('a'))
        val f = Renamed(gh)
        val (rt, host) = renamedRuntime(f)
        rt.checkGitHub(); rt.approveChange("mine__note")
        assertEquals(42L, GitHubSources.repoId(host.storage(), GitHubRepo(OLD)))
        // A new commit while GitHub's API does not answer (limited, or down): nothing taken, the commit not kept.
        val down = GitHubFetch { url, accept, max -> if (url.startsWith(GitHubSync.API)) null else f.get(url, accept, max) }
        rt.githubFetch = down
        gh.sha = sha('b'); gh.version = "0.2.0"
        rt.checkGitHub()
        assertEquals("0.1.0", rt.views["mine__note"]!!.manifest!!.version)
        assertEquals(sha('a'), GitHubSources.sha(host.storage(), GitHubRepo(OLD)))
        // The API answers again: taken.
        rt.githubFetch = f
        rt.checkGitHub()
        assertEquals("0.2.0", rt.views["mine__note"]!!.manifest!!.version)
    }

    @Test fun aFolderOverTheLimitIsNamedAndTheOthersAreTaken() = runBlocking {
        val gh = FakeGitHub(sha('a'), other = true)
        gh.extra = mapOf(
            "mine/huge/manifest.yaml" to "id: huge\nname: Huge\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n",
            "mine/huge/index.js" to "// " + "x".repeat(PluginTree.MAX_PLUGIN_BYTES) + "\n",
        )
        val (rt, _) = runtime(gh, trusted = true)
        val r = rt.checkGitHub()
        assertTrue(r.errors.toString(), r.errors.any { "huge" in it && "too big" in it })
        assertEquals(setOf("mine__note", "mine__other"), rt.views.keys)
    }

    @Test fun eachCheckIsOneLogLine() {
        val r = GitHubRepo("someone/my-plugins")
        assertEquals("GitHub someone/my-plugins aaaaaaa: 1 installed, 2 updated, 0 waiting, 3 refused",
            GitHubCheck(r, sha('a'), SyncReport(0), counts = GitHubCounts(1, 2, 0, 3)).logLine())
        assertEquals("GitHub someone/my-plugins: oops", GitHubCheck(r, null, SyncReport(0), error = "oops").logLine())
        assertEquals("GitHub someone/my-plugins: renamed to someone/other", GitHubCheck(r, null, SyncReport(0), identity = GitHubIdentity("someone/other", 1)).logLine())
    }

    companion object {
        const val TOKEN = "github_pat_test_0123456789"
        const val OLD = "someone/old-plugins"
        const val NEW = "someone/new-plugins"
    }
}
