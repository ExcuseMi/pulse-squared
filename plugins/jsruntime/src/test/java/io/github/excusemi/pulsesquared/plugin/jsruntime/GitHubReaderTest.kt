package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber

/** git's refs list as github.com serves it (`info/refs`), with [branches] (name to commit). */
internal fun refsList(vararg branches: Pair<String, String>): ByteArray {
    fun pkt(s: String) = "%04x".format(s.length + 4) + s
    val head = branches.firstOrNull()?.second ?: "0".repeat(40)
    val lines = listOf(pkt("$head HEAD\u0000multi_ack thin-pack side-band symref=HEAD:refs/heads/main agent=git/github\n")) +
        branches.map { (b, sha) -> pkt("$sha refs/heads/$b\n") } + pkt("${"9".repeat(40)} refs/tags/v1\n")
    return (pkt("# service=git-upload-pack\n") + "0000" + lines.joinToString("") + "0000").toByteArray(Charsets.ISO_8859_1)
}

/**
 * Reading a public repository without GitHub's API: the refs list for a branch's commit, codeload for the zip, the
 * API only when those did not answer, and not again before the end of its limit.
 */
class GitHubReaderTest {
    private val main = "a".repeat(40)
    private val testing = "b".repeat(40)
    private val repo = "someone/my-plugins"
    private var now = 1_000_000L
    private val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logs += message }
    }

    @Before fun plant() = Timber.plant(tree)
    @After fun uproot() = Timber.uproot(tree)

    /** Answers by url ([answers]; others 404), counting [asked] by kind: "refs", "codeload", "api". */
    private class Fake(val answers: MutableMap<String, GitHubAnswer?>) : GitHubFetch {
        val asked = mutableListOf<String>()
        override fun get(url: String, accept: String, maxBytes: Int) = answer(url, accept, maxBytes)?.let { it.code to it.body }
        override fun answer(url: String, accept: String, maxBytes: Int): GitHubAnswer? {
            asked += when {
                url.startsWith("https://github.com/") -> "refs"
                url.startsWith("https://codeload.github.com/") -> "codeload"
                else -> "api " + url.substringAfter("/repos/someone/my-plugins/")
            }
            return if (url in answers) answers[url] else GitHubAnswer(404, null)
        }
    }

    @Test fun theRefsListGivesEachBranchsCommit() {
        val body = refsList("main" to main, "testing" to testing)
        assertEquals(GitRefs.Branch.Found(main), GitRefs.branch(body, "main"))
        assertEquals(GitRefs.Branch.Found(testing), GitRefs.branch(body, "testing"))
        assertEquals(GitRefs.Branch.Missing, GitRefs.branch(body, "other"))
        // Not "refs/heads/main" inside a longer name.
        assertEquals(GitRefs.Branch.Missing, GitRefs.branch(refsList("main2" to main), "main"))
        // Cut short, or not a refs list: not taken as "no such branch".
        assertEquals(GitRefs.Branch.Bad, GitRefs.branch(body.copyOf(body.size - 30), "other"))
        assertEquals(GitRefs.Branch.Bad, GitRefs.branch("<html>rate limited</html>".toByteArray(), "main"))
        assertEquals(GitRefs.Branch.Bad, GitRefs.branch(ByteArray(0), "main"))
    }

    @Test fun theRealAnswerOfGitHubParses() {
        // As github.com answered for the official plugins repository (capabilities shortened).
        val sha = "79ce6fcccf5bf89cbb2a2cecbdb30d84253e20a8"
        val caps = "multi_ack thin-pack side-band side-band-64k ofs-delta shallow no-progress include-tag symref=HEAD:refs/heads/main agent=git/github-0744e3399ef1-Linux"
        val first = "$sha HEAD\u0000$caps\n"
        val text = "001e# service=git-upload-pack\n0000" + "%04x".format(first.length + 4) + first +
            "003d$sha refs/heads/main\n" + "0040962d3f0663ac10ba8d921b6ac7a625774f564d56 refs/heads/testing\n" + "0000"
        assertEquals(GitRefs.Branch.Found(sha), GitRefs.branch(text.toByteArray(), "main"))
        assertEquals(GitRefs.Branch.Found("962d3f0663ac10ba8d921b6ac7a625774f564d56"), GitRefs.branch(text.toByteArray(), "testing"))
    }

    @Test fun theRefsListAndCodeloadComeFirstTheApiOnlyAsFallback() {
        val zip = "zip".toByteArray()
        val f = Fake(mutableMapOf(
            GitHubReader.refsUrl(repo) to GitHubAnswer(200, refsList("main" to main)),
            GitHubReader.zipUrl(repo, main) to GitHubAnswer(200, zip),
        ))
        val r = GitHubReader(f, GitHubLimit { now })
        assertEquals(GitHubReader.Head.Found(main), r.head(repo, "main"))
        assertTrue((r.zip(repo, main) as GitHubReader.Zip.Ok).bytes.contentEquals(zip))
        assertEquals(listOf("refs", "codeload"), f.asked)

        // A branch the list does not have: not there, the API not asked.
        f.asked.clear()
        assertEquals(GitHubReader.Head.NotPublic, r.head(repo, "other"))
        assertEquals(listOf("refs"), f.asked)

        // A private or missing repository asks to sign in: not public, the API not asked.
        f.answers[GitHubReader.refsUrl(repo)] = GitHubAnswer(401, null)
        f.asked.clear()
        assertEquals(GitHubReader.Head.NotPublic, r.head(repo, "main"))
        assertEquals(listOf("refs"), f.asked)

        // github.com and codeload not answering: the API.
        f.answers[GitHubReader.refsUrl(repo)] = GitHubAnswer(503, null)
        f.answers[GitHubReader.zipUrl(repo, main)] = null
        f.answers["${GitHubSync.API}/repos/$repo/commits/main"] = GitHubAnswer(200, main.toByteArray())
        f.answers["${GitHubSync.API}/repos/$repo/zipball/$main"] = GitHubAnswer(200, zip)
        f.asked.clear()
        assertEquals(GitHubReader.Head.Found(main), r.head(repo, "main"))
        assertTrue(r.zip(repo, main) is GitHubReader.Zip.Ok)
        assertEquals(listOf("refs", "api commits/main", "codeload", "api zipball/$main"), f.asked)
    }

    @Test fun atTheLimitTheApiIsNotAskedBeforeItsResetAndItIsLoggedOnce() {
        val reset = now + 40 * 60_000L
        val f = Fake(mutableMapOf(
            GitHubReader.refsUrl(repo) to null,
            "${GitHubSync.API}/repos/$repo/commits/main" to GitHubAnswer(403, null, reset),
        ))
        val limit = GitHubLimit { now }
        val r = GitHubReader(f, limit)
        assertEquals(GitHubReader.Head.Limited, r.head(repo, "main"))
        assertEquals(reset, limit.until)
        assertTrue(limit.active)
        // Three tries in a minute: only the refs list (not counted), the API not again.
        repeat(3) { now += 20_000L; assertEquals(GitHubReader.Head.Limited, r.head(repo, "main")) }
        assertEquals(listOf("refs", "api commits/main", "refs", "refs", "refs"), f.asked)
        // The zip waits too.
        assertEquals(GitHubReader.Zip.Limited, r.zip(repo, main))
        assertEquals(1, logs.count { it.startsWith("GitHub limit reached until ") })
        // After the reset the API is asked again.
        now = reset
        assertFalse(limit.active)
        f.answers["${GitHubSync.API}/repos/$repo/commits/main"] = GitHubAnswer(200, main.toByteArray())
        f.asked.clear()
        assertEquals(GitHubReader.Head.Found(main), r.head(repo, "main"))
        assertEquals(listOf("refs", "api commits/main"), f.asked)
    }

    @Test fun aRefusalWithoutAResetWaitsAnHour() {
        val limit = GitHubLimit { now }
        limit.hit(null)
        assertEquals(now + 3_600_000L, limit.until)
        assertEquals(5_000_000L, GitHubHttp.resetAt("5000", null, now))
        assertEquals(now + 60_000L, GitHubHttp.resetAt(null, "60", now))
        assertEquals(null, GitHubHttp.resetAt(null, null, now))
    }

    @Test fun aResetFarAwayIsCappedAtAnHour() {
        // A phone clock behind, or a bad header: the repositories wait an hour at most.
        val limit = GitHubLimit { now }
        limit.hit(now + 5 * 3_600_000L)
        assertEquals(now + 3_600_000L, limit.until)
    }

    @Test fun aZipOverTheLimitIsTooBigAndNotAskedTwice() {
        // codeload answered 200 but the body was over the limit (dropped while read): the API's zip is as big.
        val f = Fake(mutableMapOf(GitHubReader.zipUrl(repo, main) to GitHubAnswer(200, null)))
        assertEquals(GitHubReader.Zip.TooBig, GitHubReader(f, GitHubLimit { now }).zip(repo, main))
        assertEquals(listOf("codeload"), f.asked)
        assertEquals(24 * 3_600_000L, GitHubSources.backoffMs(GitHubFailure.TOO_BIG))
    }
}
