package io.github.excusemi.pulsesquared.update

import io.github.excusemi.pulsesquared.update.StableState.Why
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** "Switch to stable": what it offers, what it refuses, and that it keeps apart from the testing build's own update (all made up). */
class StableSwitchTest {
    @get:Rule val tmp = TemporaryFolder()

    private val base = "https://github.com/ExcuseMi/pulse-squared/releases/download"
    private val apk = "a made-up stable build".toByteArray()
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val key = setOf("aa11")
    private val me = ApkIdentity("com.example.app", 500, key)

    private fun release(code: Int, foss: Boolean = true, standard: Boolean = true): String {
        val names = listOfNotNull("pulse-squared-0.1.$code-foss.apk".takeIf { foss }, "pulse-squared-0.1.$code-foss.apk.sha256".takeIf { foss },
            "pulse-squared-0.1.$code.apk".takeIf { standard }, "pulse-squared-0.1.$code.apk.sha256".takeIf { standard })
        return """{"tag_name": "v0.1.$code", "draft": false, "prerelease": false, "body": "Notes", "assets": [${
            names.joinToString(",") { """{"name": "$it", "browser_download_url": "$base/v0.1.$code/$it"}""" }}]}"""
    }

    private val lines = mutableListOf<String>()
    private val fetched = mutableListOf<String>()
    private val downloaded = mutableListOf<String>()
    private val installs = mutableListOf<Pair<File, UpdateInfo>>()
    private var metered = false
    private var installRuns = false
    private val dir: File get() = File(tmp.root, "updates/chosen")

    private fun switch(answer: String?, installed: Int = 500, sha: String = apkSha, identity: (File) -> ApkIdentity? = { me.copy(versionCode = UpdateCheck.codeOf(it.name)!!.toLong()) },
        localBuild: Boolean = false, onDownload: (StableSwitch) -> Unit = {}): StableSwitch {
        lateinit var s: StableSwitch
        s = StableSwitch(installed, dir,
            fetchText = { url -> fetched += url; if (url.endsWith(".sha256")) sha else answer },
            download = { url, to, percent ->
                downloaded += url
                onDownload(s)
                percent(50).also { if (it) to.writeBytes(apk) }
            },
            identity = identity, thisApp = { me }, metered = { metered }, installRuns = { installRuns },
            install = { f, i -> if (installRuns) false else installs.add(f to i) }, log = { lines += it }, localBuild = localBuild)
        return s
    }

    private fun offer(s: StableSwitch) = s.run { look(); state.value as StableState.Offer }

    @Test fun aNewerStableIsOfferedDownloadedCheckedAndInstalledOnlyAfterTheTap() {
        val s = switch(release(510))
        val o = offer(s)
        assertEquals("the public releases, as the github build", "https://api.github.com/repos/ExcuseMi/pulse-squared/releases/latest", fetched.first())
        assertEquals("0.1.510", o.info.versionName)
        assertFalse(o.mobileData)
        assertTrue("nothing before the tap", downloaded.isEmpty() && installs.isEmpty())
        s.take(o)
        assertEquals(StableState.Installing("0.1.510"), s.state.value)
        assertEquals(510, installs.single().second.versionCode)
        assertTrue(installs.single().first.readBytes().contentEquals(apk))
        assertEquals(listOf(
            "Switch to stable: 0.1.510 can be installed over this build (500), offered",
            "Switch to stable: 0.1.510 downloaded and checked, its install starts"), lines)
    }

    /** Android installs the same versionCode over itself; as an ordinary update it is never offered. */
    @Test fun theSameVersionCodeGoesHereAndIsNoUpdate() {
        val s = switch(release(500))
        s.take(offer(s))
        assertEquals(500, installs.single().second.versionCode)
        assertEquals(CheckResult.UpToDate, UpdateCheck(File(tmp.root, "ordinary"), 500, { if (it.endsWith(".sha256")) apkSha else release(500) }, { _, _ -> error("no download") }).run(GitHubReleaseSource()))
        assertFalse(UpdateManifest.isUpdate(installs.single().second, 500))
    }

    @Test fun anOlderStableIsNamedAndNotDownloaded() {
        val s = switch(release(480))
        s.look()
        assertEquals(StableState.Older("0.1.480"), s.state.value)
        assertTrue(downloaded.isEmpty())
        assertEquals(listOf("Switch to stable: the newest stable 0.1.480 is older than this build (500), nothing downloaded"), lines)
    }

    @Test fun noAnswerAndNoReleaseSaySo() {
        for (answer in listOf(null, "", """{"message": "Not Found"}""")) {
            lines.clear()
            val s = switch(answer)
            s.look()
            assertEquals(StableState.NoRelease, s.state.value)
            assertTrue(lines.toString(), lines.single().startsWith("Switch to stable: no stable release to install ("))
        }
        assertTrue(downloaded.isEmpty())
    }

    @Test fun aLocalBuildAsksNothing() {
        val s = switch(release(510), localBuild = true)
        s.look()
        assertEquals(StableState.LocalBuild, s.state.value)
        assertTrue(fetched.isEmpty())
    }

    @Test fun theFossApkIsNeverTaken() {
        val s = switch(release(510))
        s.take(offer(s))
        assertEquals("$base/v0.1.510/pulse-squared-0.1.510.apk", downloaded.single())
        // Only the foss one in the release: nothing to install.
        val only = switch(release(510, standard = false))
        only.look()
        assertEquals(StableState.NoRelease, only.state.value)
        assertEquals(1, downloaded.size)
    }

    @Test fun aWrongChecksumIsDeletedAndNotInstalled() {
        val s = switch(release(510), sha = "0".repeat(64))
        s.take(offer(s))
        assertEquals(StableState.Failed(Why.CHECKSUM), s.state.value)
        assertTrue(installs.isEmpty() && dir.listFiles().orEmpty().isEmpty())
        assertEquals("Switch to stable: 0.1.510 refused, the downloaded file does not match its checksum", lines.last())
    }

    @Test fun anotherCertificatePackageOrBuildIsDeletedAndNotInstalled() {
        val wrong = mapOf<ApkIdentity?, String>(
            me.copy(versionCode = 510, certificates = setOf("bb22")) to "the file is signed with another certificate",
            me.copy(versionCode = 510, packageName = "com.example.other") to "the file is another app",
            me.copy(versionCode = 509) to "the file is build 509, not 510",
            null to "the file is not a readable app")
        for ((id, why) in wrong) {
            val s = switch(release(510), identity = { id })
            s.take(offer(s))
            assertEquals(why, StableState.Failed(Why.OTHER_KEY), s.state.value)
            assertTrue(why, installs.isEmpty() && dir.listFiles().orEmpty().isEmpty())
            assertEquals("Switch to stable: 0.1.510 refused and deleted, $why", lines.last())
        }
        assertNull(StableSwitch.problem(me.copy(versionCode = 510), me, 510))
        assertEquals("this app's own signing certificate could not be read", StableSwitch.problem(me, null, 500))
    }

    /** Mobile data only after the dialog said so; Wi-Fi gone during the download stops it. */
    @Test fun aMeteredNetworkIsSaidBeforeTheDownload() {
        metered = true
        val s = switch(release(510))
        val o = offer(s)
        assertTrue(o.mobileData)
        s.take(o)
        assertEquals(1, installs.size)
        // On Wi-Fi when the dialog came, not at the tap: asked again.
        metered = false
        val t = switch(release(510))
        val before = offer(t)
        metered = true
        t.take(before)
        assertEquals(before.copy(mobileData = true), t.state.value)
        assertEquals("no second download", 1, downloaded.size)
        // Gone on the way.
        metered = false
        dir.deleteRecursively()
        val u = switch(release(510), onDownload = { metered = true })
        u.take(offer(u))
        assertEquals(StableState.Failed(Why.WIFI_GONE), u.state.value)
        assertEquals(1, installs.size)
    }

    @Test fun cancelStopsTheDownloadAndInstallsNothing() {
        val s = switch(release(510), onDownload = { it.cancel() })
        s.take(offer(s))
        assertEquals(StableState.Idle, s.state.value)
        assertTrue(installs.isEmpty())
        assertEquals("Switch to stable: 0.1.510 cancelled, nothing installed", lines.last())
    }

    @Test fun oneInstallAtATime() {
        installRuns = true
        val s = switch(release(510))
        s.take(offer(s))
        assertEquals(StableState.Busy, s.state.value)
        assertTrue(downloaded.isEmpty() && installs.isEmpty())
        // An update's install that started during the download goes first.
        installRuns = false
        val t = switch(release(510), onDownload = { installRuns = true })
        t.take(offer(t))
        assertEquals(StableState.Busy, t.state.value)
        assertTrue(installs.isEmpty())
    }

    /** A testing update that waits stays as it is, and its next check leaves the chosen file alone. */
    @Test fun aWaitingTestingUpdateAndTheChosenStableDoNotMix() {
        val updates = dir.parentFile!!.apply { mkdirs() }
        val waiting = File(updates, UpdateCheck.apkName(505)).apply { writeText("a waiting testing build") }
        val s = switch(release(510))
        s.take(offer(s))
        assertEquals("a waiting testing build", waiting.readText())
        val chosen = installs.single().first
        assertEquals(dir, chosen.parentFile)
        val ordinary = UpdateCheck(updates, 500, { null }, { _, _ -> false })
        assertEquals("the update that waits is still the testing one", waiting, ordinary.readyFile())
        // The testing channel went back: its download goes, the chosen one stays.
        assertEquals(CheckResult.UpToDate, ordinary.run(UpdateSource { _, _ -> SourceAnswer.NotNewer }))
        assertFalse(waiting.exists())
        assertTrue(chosen.readBytes().contentEquals(apk))
    }

    /** The updater's side of it: a check drops no confirm of a chosen build, and a chosen build is never swapped for a waiting one. */
    @Test fun theUpdaterKeepsTheChosenBuildApart() {
        val updater = File("src/updater/java/io/github/excusemi/pulsesquared/update/Updater.kt").readText()
        val check = updater.substringAfter("fun checkOnce(").substringBefore("\n    }\n")
        assertTrue("an update's confirm only", "SelfInstaller.dropStaleConfirm(context, result.info.versionCode)" in check)
        val newest = updater.substringAfter("private fun newest(").substringBefore("\n    }\n")
        assertTrue(newest.indexOf("tapped.chosen") in 0 until newest.indexOf("waiting(context)"))
        val chosen = updater.substringAfter("fun installChosen(").substringBefore("\n    }\n")
        assertTrue(chosen.indexOf("InstallGate.runs()") in 0 until chosen.indexOf("installBuild("))
    }
}
