package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber

/**
 * A repository that cannot be read waits before it is asked again (a day when not found or private, an hour after too
 * many requests), the log says so once per change, and the page shows its state (the test host speaks Dutch).
 */
class GitHubBackoffTest {
    private val repo = GitHubRepo("someone/my-plugins")
    private var now = 100 * 3_600_000L
    private val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += "${if (priority >= 5) "W" else "I"} $message" }
    }

    @Before fun plant() = Timber.plant(tree)
    @After fun uproot() = Timber.uproot(tree)

    /** GitHub answering [code] for every request, counting them. */
    private class Answer(var code: Int) : GitHubFetch {
        var asked = 0
        override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?> {
            asked++
            return if (code == 200 && url.endsWith("/commits/main")) 200 to "a".repeat(40).toByteArray() else code to null
        }
    }

    private fun runtime(gh: GitHubFetch, repos: List<GitHubRepo> = listOf(repo)): Pair<JsRuntimePlugin, FakeHost> = runBlocking {
        val host = FakeHost()
        GitHubSources.setRepos(host.storage(), repos)
        // Not due at the start: only the calls of the test ask GitHub.
        host.storage().put(JsRuntimePlugin.GITHUB_CHECK_KEY, now.toString())
        host.storage().put(PluginCatalog.CHECKED_KEY, now.toString())
        // Looked with this app's interface: without it the look counts as one of an older app, due at once.
        host.storage().put(PluginCatalog.SPI_KEY, PluginApi.VERSION)
        // And by this app version: another one makes a look due at once too.
        host.storage().put(PluginCatalog.APP_KEY, host.appVersion)
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.githubFetch = gh
        rt.activate(host)
        rt to host
    }

    private fun githubLines() = lines.filter { "GitHub someone/my-plugins" in it }

    @Test fun aPrivateRepositoryIsAskedAgainOnlyAfterADayAndLoggedOnce() = runBlocking {
        val gh = Answer(404)
        val (rt, host) = runtime(gh)
        rt.checkGitHub()
        assertEquals(1, gh.asked)
        assertEquals("Niet bereikbaar: privé of geen branch main. Eens per dag opnieuw geprobeerd; verwijder hem als dat zo blijft", rt.folderView.githubStates[repo.repo])
        // The syncs of the day do not ask it.
        repeat(4) { now += JsRuntimePlugin.GITHUB_EVERY_MS + 1; rt.sync() }
        assertEquals(1, gh.asked)
        now += 24 * 3_600_000L
        rt.sync()
        assertEquals(2, gh.asked)
        // One line for the failure, in English, not two and not one per check.
        assertEquals(listOf("W GitHub someone/my-plugins: not reachable (repositories must be public), or it has no branch main"), githubLines())
        // Back (the commit taken already): one line, the state is gone.
        gh.code = 200
        GitHubSources.setSha(host.storage(), repo, "a".repeat(40))
        rt.checkGitHub()
        assertNull(rt.folderView.githubStates[repo.repo])
        assertTrue(githubLines().toString(), githubLines().contains("I GitHub someone/my-plugins: reachable again"))
        assertNull(GitHubSources.state(host.storage(), repo))
    }

    @Test fun tooManyRequestsWaitsAnHour() = runBlocking {
        val gh = Answer(429)
        val (rt, _) = runtime(gh)
        rt.checkGitHub()
        // The refs list, then the API.
        assertEquals(2, gh.asked)
        now += JsRuntimePlugin.GITHUB_EVERY_MS + 1
        rt.sync()
        assertEquals(2, gh.asked)
        now += 3_600_000L
        rt.sync()
        assertEquals(4, gh.asked)
        assertEquals(1, githubLines().size)
        assertEquals(2, lines.count { "GitHub limit reached until" in it })
        assertEquals("GitHub weigert voorlopig (te veel verzoeken). Over een uur opnieuw", rt.folderView.githubStates[repo.repo])
    }

    @Test fun checkNowAndAChangedListAskAgainAtOnce() = runBlocking {
        val gh = Answer(404)
        val other = GitHubRepo("someone/other")
        val (rt, host) = runtime(gh, listOf(repo, other))
        rt.checkGitHub()
        assertEquals(2, gh.asked)
        // "Check now" asks every one.
        rt.checkGitHub()
        assertEquals(4, gh.asked)
        // The person removes one: the other is asked at the next sync.
        rt.removeGitHub(other.repo)
        assertNull(GitHubSources.state(host.storage(), repo))
        now += JsRuntimePlugin.GITHUB_EVERY_MS + 1
        rt.sync()
        assertEquals(5, gh.asked)
    }

    @Test fun theStatusLineReachesTheLogInEnglish() = runBlocking {
        val (rt, host) = runtime(Answer(200), emptyList())
        rt.sync()
        val s = host.statuses.filterIsInstance<PluginStatus.Ok>().last()
        assertEquals("Aan", s.text)
        assertEquals("On", s.logText)
    }
}
