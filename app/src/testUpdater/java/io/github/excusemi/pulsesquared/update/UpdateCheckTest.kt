package io.github.excusemi.pulsesquared.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The updater's guards: never a downgrade or the same build, a wrong checksum is refused and deleted, failures retry. */
class UpdateCheckTest {
    @get:Rule val tmp = TemporaryFolder()

    private val apk = "a new build".toByteArray()
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private fun json(code: Int, sha: String = apkSha, url: String = "https://cloud.example/pulsesquared.apk") =
        """{"versionCode": $code, "versionName": "0.1.$code", "url": "$url", "sha256": "$sha", "notes": "Tide page"}"""

    private var downloads = 0
    private fun check(installed: Int, answer: () -> String?, bytes: ByteArray = apk, dir: File = File(tmp.root, "updates")) =
        UpdateCheck(dir, installed, { answer() }, { _, to -> downloads++; to.writeBytes(bytes); true })

    @Test fun aNewerBuildIsDownloadedVerifiedAndReady() {
        val r = check(20, { json(21) }).run("https://cloud.example/update.json")
        assertTrue(r.toString(), r is CheckResult.Ready)
        r as CheckResult.Ready
        assertEquals(21, r.info.versionCode)
        assertTrue(r.file.readBytes().contentEquals(apk))
        assertEquals("pulsesquared-21.apk", r.file.name)
    }

    @Test fun theSameBuildIsNoUpdate() {
        assertEquals(CheckResult.UpToDate, check(21, { json(21) }).run("https://c/update.json"))
        assertEquals(0, downloads)
    }

    @Test fun anOlderBuildIsNoUpdate() {
        assertEquals(CheckResult.UpToDate, check(22, { json(21) }).run("https://c/update.json"))
        assertEquals(0, downloads)
    }

    @Test fun aChecksumMismatchIsRefusedAndTheFileDeleted() {
        val dir = File(tmp.root, "updates")
        val r = check(20, { json(21) }, bytes = "something else".toByteArray(), dir = dir).run("https://c/update.json")
        assertTrue(r.toString(), r is CheckResult.Refused)
        assertEquals("nothing is left of the download", 0, dir.listFiles()?.size ?: 0)
    }

    @Test fun noNetworkIsAQuietRetry() {
        val c = UpdateCheck(File(tmp.root, "u"), 20, { throw IOException("no network") }, { _, _ -> true })
        assertTrue(c.run("https://c/update.json") is CheckResult.Retry)
        assertTrue(check(20, { null }).run("https://c/update.json") is CheckResult.Retry)
    }

    @Test fun aFailedDownloadIsAQuietRetryAndLeavesNoFile() {
        val dir = File(tmp.root, "updates")
        val c = UpdateCheck(dir, 20, { json(21) }, { _, to -> to.writeBytes(byteArrayOf(1)); throw IOException("reset") })
        assertTrue(c.run("https://c/update.json") is CheckResult.Retry)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun badJsonIsAQuietRetry() {
        listOf("", "not json", "[1,2]", "{}", """{"versionCode": "x"}""", json(21, sha = "abc"), json(21, url = "http://plain.example/a.apk"),
            json(0), """{"versionCode": 21, "url": "https://c/a.apk"}""").forEach { bad ->
            val r = check(20, { bad }).run("https://c/update.json")
            assertTrue("$bad -> $r", r is CheckResult.Retry)
        }
        assertEquals(0, downloads)
    }

    @Test fun noChannelChecksNothing() {
        assertEquals(CheckResult.NoChannel, check(20, { error("not called") }).run(""))
    }

    @Test fun aVerifiedDownloadIsNotFetchedTwice() {
        check(20, { json(21) }).run("https://c/update.json")
        val second = check(20, { json(21) }).run("https://c/update.json")
        assertTrue(second is CheckResult.Ready)
        assertEquals(1, downloads)
    }

    @Test fun afterTheInstallTheDownloadIsRemoved() {
        val dir = File(tmp.root, "updates")
        check(20, { json(21) }, dir = dir).run("https://c/update.json")
        val installed = check(21, { null }, dir = dir)
        assertTrue("the newer download waits", check(20, { null }, dir = dir).readyFile() != null)
        installed.removeInstalled()
        assertNull(installed.readyFile())
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun manifestReadsTheFields() {
        val info = UpdateManifest.parse(json(21))!!
        assertEquals(UpdateInfo(21, "0.1.21", "https://cloud.example/pulsesquared.apk", apkSha, "Tide page"), info)
        assertTrue(UpdateManifest.isUpdate(info, 20))
        assertFalse(UpdateManifest.isUpdate(info, 21))
        assertFalse(UpdateManifest.isUpdate(info, 22))
    }

    @Test fun twoChecksAtOnceBothEndReadyWithoutAChecksumFailure() {
        val dir = File(tmp.root, "updates")
        val started = java.util.concurrent.CountDownLatch(1)
        val slow = UpdateCheck(dir, 20, { json(21) }, { _, to ->
            to.writeBytes(apk.copyOfRange(0, 4))
            started.countDown()
            Thread.sleep(400)
            to.appendBytes(apk.copyOfRange(4, apk.size))
            true
        })
        var first: CheckResult? = null
        val t = Thread { first = slow.run("https://c/update.json") }
        t.start()
        assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val second = check(20, { json(21) }, dir = dir).run("https://c/update.json")
        t.join(5_000)
        assertTrue(first.toString(), first is CheckResult.Ready)
        assertTrue(second.toString(), second is CheckResult.Ready)
        assertEquals("the second check reuses the verified download", 0, downloads)
    }
}
