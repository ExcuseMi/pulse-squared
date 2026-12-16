package io.github.excusemi.pulsesquared.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * The github build's source: the latest release of the repository as the releases API gives it, its APK asset and the
 * sha256 from the `.sha256` asset or the release text; then the same check, download and verify as the testing build.
 */
class GitHubReleaseSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val apk = "the github build".toByteArray()
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val base = "https://github.com/ExcuseMi/pulse-squared/releases/download/v0.1.380"

    /** An answer of GET /repos/ExcuseMi/pulse-squared/releases/latest, shortened only in the user objects. */
    private fun release(
        tag: String = "v0.1.380",
        body: String = "Workouts to Strava\\r\\n\\r\\nThe tide page reads faster.",
        assets: String = apkAsset() + "," + shaAsset(),
    ) = """
        {
          "url": "https://api.github.com/repos/ExcuseMi/pulse-squared/releases/190000001",
          "html_url": "https://github.com/ExcuseMi/pulse-squared/releases/tag/$tag",
          "id": 190000001,
          "author": {"login": "example-user", "id": 1, "type": "User", "site_admin": false},
          "node_id": "RE_kwDOExample",
          "tag_name": "$tag",
          "target_commitish": "main",
          "name": "Pulse Squared ${tag.removePrefix("v")}",
          "draft": false,
          "immutable": false,
          "prerelease": false,
          "created_at": "2026-12-05T18:02:11Z",
          "published_at": "2026-12-05T18:04:40Z",
          "assets": [$assets],
          "tarball_url": "https://api.github.com/repos/ExcuseMi/pulse-squared/tarball/$tag",
          "zipball_url": "https://api.github.com/repos/ExcuseMi/pulse-squared/zipball/$tag",
          "body": "$body",
          "mentions_count": 0
        }
    """.trimIndent()

    private fun asset(name: String, type: String, size: Int, url: String = "$base/$name") = """
        {
          "url": "https://api.github.com/repos/ExcuseMi/pulse-squared/releases/assets/${name.length}",
          "id": ${name.length}, "node_id": "RA_kwDOExample", "name": "$name", "label": "",
          "uploader": {"login": "example-user", "id": 1, "type": "User"},
          "content_type": "$type", "state": "uploaded", "size": $size, "digest": null, "download_count": 3,
          "created_at": "2026-12-05T18:03:00Z", "updated_at": "2026-12-05T18:03:20Z",
          "browser_download_url": "$url"
        }
    """.trimIndent()

    private fun apkAsset(name: String = "pulse-squared-0.1.380.apk", url: String = "$base/$name") =
        asset(name, "application/vnd.android.package-archive", 31_457_280, url)
    private fun shaAsset(name: String = "pulse-squared-0.1.380.apk.sha256") = asset(name, "text/plain", 92)

    private val fetched = mutableListOf<String>()
    private fun fetch(release: String, shaFile: String? = "$apkSha  pulse-squared-0.1.380.apk\n"): (String) -> String? = { url ->
        fetched += url
        when {
            url == GitHubReleaseSource.LATEST_URL -> release
            url.endsWith(".sha256") -> shaFile
            else -> null
        }
    }

    private var downloads = 0
    private fun check(installed: Int, fetchText: (String) -> String?, bytes: ByteArray = apk, dir: File = File(tmp.root, "updates")) =
        UpdateCheck(dir, installed, fetchText, { url, to -> downloads++; assertTrue(url, url.startsWith(base)); to.writeBytes(bytes); true })

    @Test fun theReleaseIsRead() {
        val r = GitHubReleaseSource.parse(release())!!
        assertEquals("v0.1.380", r.tag)
        assertEquals(380, r.versionCode)
        assertEquals("0.1.380", r.versionName)
        assertEquals(listOf("pulse-squared-0.1.380.apk", "pulse-squared-0.1.380.apk.sha256"), r.assets.map { it.name })
        assertEquals("$base/pulse-squared-0.1.380.apk", GitHubReleaseSource.pickApk(r)!!.url)
    }

    @Test fun aNewerReleaseIsDownloadedVerifiedAndReady() {
        val r = check(379, fetch(release())).run(GitHubReleaseSource())
        assertTrue(r.toString(), r is CheckResult.Ready)
        r as CheckResult.Ready
        assertEquals(380, r.info.versionCode)
        assertEquals("0.1.380", r.info.versionName)
        assertEquals("pulsesquared-380.apk", r.file.name)
        assertTrue(r.file.readBytes().contentEquals(apk))
        assertEquals(listOf(GitHubReleaseSource.LATEST_URL, "$base/pulse-squared-0.1.380.apk.sha256"), fetched)
    }

    @Test fun theSameOrAnOlderReleaseIsNoUpdateAndReadsNothingMore() {
        assertEquals(CheckResult.UpToDate, check(380, fetch(release())).run(GitHubReleaseSource()))
        assertEquals(CheckResult.UpToDate, check(381, fetch(release())).run(GitHubReleaseSource()))
        assertEquals(0, downloads)
        assertEquals("only the release, never its checksum file", setOf(GitHubReleaseSource.LATEST_URL), fetched.toSet())
    }

    @Test fun theApkIsPickedByItsName() {
        val other = asset("pulse-squared-0.1.380-debug.apk", "application/vnd.android.package-archive", 40_000_000)
        val r = GitHubReleaseSource.parse(release(assets = listOf(other, apkAsset(), shaAsset()).joinToString(",")))!!
        assertEquals("pulse-squared-0.1.380.apk", GitHubReleaseSource.pickApk(r)!!.name)
        // Another name: the release's only APK.
        val single = GitHubReleaseSource.parse(release(assets = apkAsset("app-github-release.apk")))!!
        assertEquals("app-github-release.apk", GitHubReleaseSource.pickApk(single)!!.name)
        // Two other APKs: none is taken.
        val two = GitHubReleaseSource.parse(release(assets = listOf(apkAsset("a.apk"), apkAsset("b.apk")).joinToString(",")))!!
        assertNull(GitHubReleaseSource.pickApk(two))
    }

    /**
     * A release holds the github APK and the foss APK (`pulse-squared-<v>-foss.apk`, no updater): the updater takes the
     * github one whatever the order, and a release with only the foss APK is refused, never installed over the github build.
     */
    @Test fun theFossApkIsNeverPicked() {
        val foss = apkAsset("pulse-squared-0.1.380-foss.apk")
        val fossSha = shaAsset("pulse-squared-0.1.380-foss.apk.sha256")
        for (order in listOf(listOf(foss, fossSha, apkAsset(), shaAsset()), listOf(apkAsset(), shaAsset(), foss, fossSha))) {
            val r = GitHubReleaseSource.parse(release(assets = order.joinToString(",")))!!
            assertEquals("pulse-squared-0.1.380.apk", GitHubReleaseSource.pickApk(r)!!.name)
        }
        val onlyFoss = GitHubReleaseSource.parse(release(assets = listOf(foss, fossSha).joinToString(",")))!!
        assertNull(GitHubReleaseSource.pickApk(onlyFoss))
        val r = check(379, fetch(release(assets = listOf(foss, fossSha).joinToString(",")))).run(GitHubReleaseSource())
        assertTrue(r.toString(), r is CheckResult.Refused)
        assertEquals(0, downloads)
        // Another name next to the foss APK: the other one is the release's only updater APK.
        val renamed = GitHubReleaseSource.parse(release(assets = listOf(foss, apkAsset("app-github-release.apk")).joinToString(",")))!!
        assertEquals("app-github-release.apk", GitHubReleaseSource.pickApk(renamed)!!.name)
        // The checksum in the release text: the foss line, first or not, never stands in for the github APK's.
        val other = "0".repeat(64)
        val body = "SHA-256 (pulse-squared-0.1.380-foss.apk): $other\nSHA-256 (pulse-squared-0.1.380.apk): $apkSha"
        assertEquals(apkSha, GitHubReleaseSource.fromBody(body, "pulse-squared-0.1.380.apk"))
        assertNull(GitHubReleaseSource.fromBody("SHA-256 (pulse-squared-0.1.380-foss.apk): $other", "pulse-squared-0.1.380.apk"))
    }

    @Test fun theChecksumMayBeInTheReleaseText() {
        val notes = "Workouts to Strava\\r\\n\\r\\nSHA-256 (pulse-squared-0.1.380.apk): $apkSha"
        val r = check(379, fetch(release(body = notes, assets = apkAsset()), shaFile = null)).run(GitHubReleaseSource())
        assertTrue(r.toString(), r is CheckResult.Ready)
        assertEquals(apkSha, GitHubReleaseSource.fromBody("$apkSha  pulse-squared-0.1.380.apk", "pulse-squared-0.1.380.apk"))
        assertNull("a hex value on a line about something else", GitHubReleaseSource.fromBody("commit $apkSha", "pulse-squared-0.1.380.apk"))
    }

    @Test fun aReleaseWithoutChecksumIsRefusedAndNothingDownloads() {
        val r = check(379, fetch(release(assets = apkAsset()))).run(GitHubReleaseSource())
        assertTrue(r.toString(), r is CheckResult.Refused)
        assertEquals(0, downloads)
    }

    @Test fun aWrongChecksumIsRefusedAndTheFileDeleted() {
        val dir = File(tmp.root, "updates")
        val r = check(379, fetch(release()), bytes = "something else".toByteArray(), dir = dir).run(GitHubReleaseSource())
        assertTrue(r.toString(), r is CheckResult.Refused)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun anApkOutsideTheRepositorysReleasesIsRefused() {
        val r = check(379, fetch(release(assets = apkAsset(url = "https://example.com/pulse-squared-0.1.380.apk") + "," + shaAsset())))
            .run(GitHubReleaseSource())
        assertTrue(r.toString(), r is CheckResult.Refused)
        assertEquals(0, downloads)
    }

    @Test fun noAnswerOrAnUnreadableOneIsTriedAgain() {
        assertTrue(check(379, { null }).run(GitHubReleaseSource()) is CheckResult.Retry)
        assertTrue(check(379, { throw java.io.IOException("no network") }).run(GitHubReleaseSource()) is CheckResult.Retry)
        assertTrue(check(379, fetch("""{"message": "API rate limit exceeded"}""")).run(GitHubReleaseSource()) is CheckResult.Retry)
        assertTrue(check(379, fetch(release(tag = "nightly"))).run(GitHubReleaseSource()) is CheckResult.Retry)
        assertNull(GitHubReleaseSource.parse(release().replace("\"prerelease\": false", "\"prerelease\": true")))
        assertEquals(0, downloads)
    }

    @Test fun theBuildReadsTheRepositorysLatestRelease() {
        assertEquals("https://api.github.com/repos/ExcuseMi/pulse-squared/releases/latest", UpdateSources.defaultChannel)
        assertTrue(UpdateSources.source("") is GitHubReleaseSource)
        assertEquals(false, UpdateSources.CHANNEL_SETTING)
    }
}
