package io.github.excusemi.pulsesquared.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * The testing build reads the rolling pre-release "testing" of the app's repository by its tag: the versionCode is in
 * the APK's name, the sha256 in its `.sha256` asset; only a newer build downloads, verified like the github build's.
 */
class TestingUpdateSourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tagUrl = "https://api.github.com/repos/ExcuseMi/pulse-squared/releases/tags/testing"
    private val base = "https://github.com/ExcuseMi/pulse-squared/releases/download/testing"
    private val apk = "a made-up beta build".toByteArray()
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    private fun asset(name: String, url: String = "$base/$name") =
        """{"name": "$name", "content_type": "application/octet-stream", "state": "uploaded", "size": 10, "browser_download_url": "$url"}"""

    /** An answer of GET /repos/ExcuseMi/pulse-squared/releases/tags/testing, shortened. */
    private fun release(
        tag: String = "testing",
        prerelease: Boolean = true,
        draft: Boolean = false,
        assets: List<String> = listOf(asset("pulse-squared-testing-470.apk"), asset("pulse-squared-testing-470.apk.sha256")),
        body: String = "Beta 470",
    ) = """
        {
          "url": "https://api.github.com/repos/ExcuseMi/pulse-squared/releases/1",
          "id": 1, "tag_name": "$tag", "target_commitish": "0123456789abcdef", "name": "Pulse Squared testing",
          "draft": $draft, "prerelease": $prerelease,
          "assets": [${assets.joinToString(",")}],
          "body": "$body"
        }
    """.trimIndent()

    private val fetched = mutableListOf<String>()
    private fun fetch(release: String, shaFile: String? = "$apkSha  pulse-squared-testing-470.apk\n"): (String) -> String? = { url ->
        fetched += url
        when {
            url == tagUrl -> release
            url.endsWith(".sha256") -> shaFile
            else -> null
        }
    }

    private var downloads = 0
    private fun check(installed: Int, fetchText: (String) -> String?, bytes: ByteArray = apk, dir: File = File(tmp.root, "updates")) =
        UpdateCheck(dir, installed, fetchText, { url, to -> downloads++; assertTrue(url, url.startsWith(base)); to.writeBytes(bytes); true })

    @Test fun theBuildReadsItsPreReleaseByTag() {
        assertFalse(UpdateSources.CHANNEL_SETTING)
        assertEquals(tagUrl, UpdateSources.defaultChannel)
        val source = UpdateSources.source("https://cloud.example/update.json")
        assertTrue(source is GitHubReleaseSource)
        assertEquals(tagUrl, (source as GitHubReleaseSource).url)
        assertEquals("pulse-squared-testing-470.apk", GitHubReleaseSource.testingApkName(470))
    }

    @Test fun thePreReleaseIsRead() {
        val r = GitHubReleaseSource.parseTagged(release(), "testing")!!
        assertEquals(470, r.versionCode)
        assertEquals("0.1.470", r.versionName)
        assertEquals("$base/pulse-squared-testing-470.apk", GitHubReleaseSource.pickTaggedApk(r, "testing")!!.url)
        // The latest-release reader never takes a pre-release.
        assertNull(GitHubReleaseSource.parse(release()))
        // Not marked as a pre-release: read the same.
        assertEquals(470, GitHubReleaseSource.parseTagged(release(prerelease = false), "testing")!!.versionCode)
    }

    @Test fun aNewerBuildIsDownloadedVerifiedAndReady() {
        val r = check(469, fetch(release())).run(UpdateSources.source(""))
        assertTrue(r.toString(), r is CheckResult.Ready)
        r as CheckResult.Ready
        assertEquals(470, r.info.versionCode)
        assertEquals("0.1.470", r.info.versionName)
        assertTrue(r.file.readBytes().contentEquals(apk))
        assertEquals(listOf(tagUrl, "$base/pulse-squared-testing-470.apk.sha256"), fetched)
    }

    @Test fun theSameOrAnOlderBuildIsNoUpdateAndReadsNothingMore() {
        assertEquals(CheckResult.UpToDate, check(470, fetch(release())).run(UpdateSources.source("")))
        assertEquals(CheckResult.UpToDate, check(471, fetch(release())).run(UpdateSources.source("")))
        assertEquals(0, downloads)
        assertEquals(setOf(tagUrl), fetched.toSet())
    }

    @Test fun otherApksAreNeverTaken() {
        val assets = listOf(asset("pulse-squared-0.1.470.apk"), asset("pulse-squared-0.1.470-foss.apk"), asset("app-beta-release.apk"))
        // No APK with the versionCode in its name: not readable, tried again later.
        assertNull(GitHubReleaseSource.parseTagged(release(assets = assets), "testing"))
        assertTrue(check(1, fetch(release(assets = assets))).run(UpdateSources.source("")) is CheckResult.Retry)
        // Next to the beta APK, the others are left.
        val r = GitHubReleaseSource.parseTagged(release(assets = assets + asset("pulse-squared-testing-470.apk")), "testing")!!
        assertEquals("pulse-squared-testing-470.apk", GitHubReleaseSource.pickTaggedApk(r, "testing")!!.name)
        assertEquals(0, downloads)
    }

    @Test fun aDraftOrAnotherTagIsNotRead() {
        assertNull(GitHubReleaseSource.parseTagged(release(draft = true), "testing"))
        assertNull(GitHubReleaseSource.parseTagged(release(tag = "v0.1.470"), "testing"))
        assertNull(GitHubReleaseSource.parseTagged("""{"message": "Not Found"}""", "testing"))
        assertTrue(check(1, fetch("""{"message": "Not Found"}""")).run(UpdateSources.source("")) is CheckResult.Retry)
        assertTrue(check(1, { null }).run(UpdateSources.source("")) is CheckResult.Retry)
    }

    @Test fun withoutChecksumOrWithAWrongOneNothingIsKept() {
        val noSha = release(assets = listOf(asset("pulse-squared-testing-470.apk")))
        assertTrue(check(469, fetch(noSha)).run(UpdateSources.source("")) is CheckResult.Refused)
        assertEquals(0, downloads)
        // A checksum line in the release text counts as well, the same rule as the stable build.
        val inNotes = release(assets = listOf(asset("pulse-squared-testing-470.apk")), body = "SHA-256 (pulse-squared-testing-470.apk): $apkSha")
        assertTrue(check(469, fetch(inNotes)).run(UpdateSources.source("")) is CheckResult.Ready)
        val dir = File(tmp.root, "wrong")
        val r = check(469, fetch(release()), bytes = "something else".toByteArray(), dir = dir).run(UpdateSources.source(""))
        assertTrue(r.toString(), r is CheckResult.Refused)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun anApkOutsideTheRepositorysReleasesIsRefused() {
        val outside = release(assets = listOf(asset("pulse-squared-testing-470.apk", "https://downloads.example/pulse-squared-testing-470.apk"),
            asset("pulse-squared-testing-470.apk.sha256")))
        assertTrue(check(469, fetch(outside)).run(UpdateSources.source("")) is CheckResult.Refused)
        assertEquals(0, downloads)
    }

    @Test fun theChannelSourceStillReadsUpdateJson() {
        val json = """{"versionCode": 21, "versionName": "0.1.21", "url": "https://cloud.example/a.apk", "sha256": "${"a".repeat(64)}"}"""
        assertEquals(SourceAnswer.NoChannel, ChannelSource("").latest({ json }, 20))
        assertEquals(21, (ChannelSource("https://c/update.json").latest({ json }, 20) as SourceAnswer.Newest).info.versionCode)
    }
}
