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

    /** A build the person chose lies in a folder of its own: a check neither offers, replaces nor removes it. */
    @Test fun aChosenBuildIsLeftAlone() {
        val dir = File(tmp.root, "updates")
        val chosen = File(dir, "chosen").apply { mkdirs() }.let { File(it, "pulsesquared-30.apk").apply { writeText("chosen") } }
        val c = check(20, { json(21) })
        assertEquals(null, c.readyFile())
        assertTrue(c.run("https://c/update.json") is CheckResult.Ready)
        assertTrue(check(20, { json(22) }).run("https://c/update.json") is CheckResult.Ready)
        assertEquals(CheckResult.UpToDate, check(22, { json(22) }).run("https://c/update.json"))
        check(22, { null }).removeInstalled()
        assertEquals("chosen", chosen.readText())
    }

    /** Testing to stable (or back): what the other build had waiting is not this one's update. */
    @Test fun anotherBuildInstalledOverThisOneIsSeen() {
        assertTrue(Updater.otherBuild("beta", "github"))
        assertFalse(Updater.otherBuild("beta", "beta"))
        assertFalse("not known yet", Updater.otherBuild(null, "github"))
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

    @Test fun theOlderBuildStaysOfferedUntilTheNewerOneIsVerifiedThenGoes() {
        val dir = File(tmp.root, "updates")
        check(473, { json(481) }, dir = dir).run("https://c/update.json")
        var duringDownload: String? = null
        val reasons = mutableListOf<String>()
        val c = UpdateCheck(dir, 473, { json(482) }, { _, to ->
            duringDownload = check(473, { null }, dir = dir).readyFile()?.name
            to.writeBytes(apk); true
        }, onDropped = { reasons += it })
        assertTrue(c.run("https://c/update.json") is CheckResult.Ready)
        assertEquals("the older build stays offered while the newer one downloads", "pulsesquared-481.apk", duringDownload)
        assertEquals(listOf("pulsesquared-482.apk"), dir.listFiles()!!.map { it.name })
        assertEquals(listOf("the waiting build 481 was replaced by the newer verified 482"), reasons)
    }

    @Test fun aFailingNewerDownloadKeepsTheOlderBuildOffered() {
        val dir = File(tmp.root, "updates")
        check(473, { json(481) }, dir = dir).run("https://c/update.json")
        assertTrue(UpdateCheck(dir, 473, { json(482) }, { _, _ -> false }).run("https://c/update.json") is CheckResult.Retry)
        assertTrue(check(473, { json(482) }, bytes = "bad".toByteArray(), dir = dir).run("https://c/update.json") is CheckResult.Refused)
        assertEquals("pulsesquared-481.apk", check(473, { null }, dir = dir).readyFile()?.name)
    }

    @Test fun theSourceGoingBackGivesItsReason() {
        val dir = File(tmp.root, "updates")
        check(473, { json(482) }, dir = dir).run("https://c/update.json")
        val reasons = mutableListOf<String>()
        UpdateCheck(dir, 473, { json(481) }, { _, to -> to.writeBytes(apk); true }, onDropped = { reasons += it }).run("https://c/update.json")
        assertEquals(listOf("the waiting build 482 was dropped: the update source went back to 481"), reasons)
        assertEquals("pulsesquared-481.apk", check(473, { null }, dir = dir).readyFile()?.name)
        reasons.clear()
        UpdateCheck(dir, 473, { json(473) }, { _, _ -> true }, onDropped = { reasons += it }).run("https://c/update.json")
        assertEquals(listOf("the waiting build 481 was dropped: the update source offers nothing newer than the installed 473"), reasons)
    }

    @Test fun aFileTheSystemInstallerReadsIsKeptForAWhile() {
        val dir = File(tmp.root, "updates")
        var now = 1_000L
        UpdateCheck.clock = { now }
        try {
            check(473, { json(481) }, dir = dir).run("https://c/update.json")
            val f481 = File(dir, "pulsesquared-481.apk")
            UpdateCheck.holdForInstall(f481)
            check(473, { json(482) }, dir = dir).run("https://c/update.json")
            assertTrue("kept while the installer reads it", f481.isFile)
            assertEquals("the newest is still the one offered", "pulsesquared-482.apk", check(473, { null }, dir = dir).readyFile()?.name)
            now += UpdateCheck.HOLD_MS
            check(473, { json(482) }, bytes = "x".toByteArray(), dir = dir).run("https://c/update.json")
            check(473, { json(483) }, dir = dir).run("https://c/update.json")
            assertEquals(listOf("pulsesquared-483.apk"), dir.listFiles()!!.map { it.name })
        } finally { UpdateCheck.clock = System::currentTimeMillis }
    }

    @Test fun aConfirmForAnOlderBuildIsStale() {
        assertTrue(SelfInstaller.staleConfirm(482, 483))
        assertFalse(SelfInstaller.staleConfirm(483, 483))
        assertFalse(SelfInstaller.staleConfirm(484, 483))
    }
}
