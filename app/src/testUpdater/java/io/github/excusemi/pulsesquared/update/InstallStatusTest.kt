package io.github.excusemi.pulsesquared.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Updates install only on a tap, what each install status leads to, and what brings the app back after it. */
class InstallStatusTest {
    /** Nothing installs without the person's tap: no install job, no switch for it, the session only from Install update. */
    @Test fun updatesInstallOnlyOnATap() {
        val dir = File("src/updater/java/io/github/excusemi/pulsesquared/update")
        assertFalse(File(dir, "UpdateInstallWorker.kt").exists())
        val code = dir.listFiles().orEmpty().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        for (gone in listOf("UpdateInstallWorker", "autoInstall", "setAutoInstall", "misc_auto_install", "update_ready_auto")) assertFalse(gone, gone in code)
        val callers = Regex("""SelfInstaller\.install\(""").findAll(code).count()
        assertEquals("one caller: Updater.install (the Install update row)", 1, callers)
    }

    @Test fun everyStatusHasItsNextStepAndALine() {
        assertEquals(InstallStatus.Next.DONE, InstallStatus.next(PackageInstaller.STATUS_SUCCESS))
        assertEquals(InstallStatus.Next.ASK, InstallStatus.next(PackageInstaller.STATUS_PENDING_USER_ACTION))
        val failures = listOf(PackageInstaller.STATUS_FAILURE, PackageInstaller.STATUS_FAILURE_ABORTED, PackageInstaller.STATUS_FAILURE_BLOCKED,
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_INVALID,
            PackageInstaller.STATUS_FAILURE_STORAGE, InstallStatus.STATUS_FAILURE_TIMEOUT, 99)
        for (s in failures) {
            assertEquals("status $s", InstallStatus.Next.ONE_TAP, InstallStatus.next(s))
            val line = InstallStatus.line(s, "0.1.50", "INSTALL_FAILED_X: details")
            assertTrue(line, line.startsWith("Update 0.1.50 not installed: "))
            assertTrue(line, line.endsWith("installs it with one tap"))
        }
        assertTrue(InstallStatus.line(PackageInstaller.STATUS_FAILURE_STORAGE, "0.1.50", null).contains("not enough storage"))
        assertEquals("Update 0.1.50 installed", InstallStatus.line(PackageInstaller.STATUS_SUCCESS, "0.1.50", "ok"))
        assertFalse(InstallStatus.line(PackageInstaller.STATUS_FAILURE, "0.1.50", "x".repeat(500)).contains("x".repeat(121)))
    }

    /** A verification failure may still install: no failure line and no installer, the next start logs the outcome once. */
    @Test fun aVerificationFailureWaitsForTheNextStart() {
        val msg = "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed for file:///data/app/vmdl1.tmp"
        assertEquals(InstallStatus.Next.VERIFYING, InstallStatus.next(PackageInstaller.STATUS_FAILURE_ABORTED, msg))
        assertEquals(InstallStatus.Next.VERIFYING, InstallStatus.next(PackageInstaller.STATUS_FAILURE, msg))
        assertEquals(InstallStatus.Next.ONE_TAP, InstallStatus.next(PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED"))
        assertEquals(InstallStatus.Next.DONE, InstallStatus.next(PackageInstaller.STATUS_SUCCESS, msg))
        val line = InstallStatus.line(PackageInstaller.STATUS_FAILURE_ABORTED, "0.1.50", msg)
        assertFalse(line, "not installed" in line || "cancelled" in line)
        assertEquals("Update 0.1.50 installed (after Android's verification answered INSTALL_FAILED_VERIFICATION_FAILURE)", InstallStatus.outcome(50, "0.1.50", 50))
        assertTrue(InstallStatus.outcome(50, "0.1.50", 49).startsWith("Update 0.1.50 not installed: Android's verification refused it"))
        val updater = File("src/updater/java/io/github/excusemi/pulsesquared/update/Updater.kt").readText()
        val start = updater.substringAfter("fun start(").substringBefore("removeInstalled()")
        assertTrue("the outcome is checked at the start", "verified(context)" in start)
        val verified = updater.substringAfter("private fun verified(").substringBefore("\n    }")
        assertTrue("logged once", verified.indexOf("delete(context, KEY_VERIFYING)") in 0 until verified.indexOf("AppLog.log"))
    }

    /**
     * Still the old process [InstallStatus.VERIFY_WAIT_MS] after a verification failure: the install did not land. Decided
     * then, once (the next start finds nothing kept), within the watch link hold, which it then ends.
     */
    @Test fun aVerificationFailureStillHereAfterTheWaitIsNotInstalled() {
        assertTrue(InstallStatus.VERIFY_WAIT_MS in 60_000L until io.github.excusemi.pulsesquared.session.LinksBeforeInstall.HOLD_MS)
        assertTrue(InstallStatus.verifyDecisionDue("50:0.1.50", "50:0.1.50", latest = true, installRuns = false))
        assertFalse("decided already (or by the next start)", InstallStatus.verifyDecisionDue(null, "50:0.1.50", latest = true, installRuns = false))
        assertFalse("a newer build's install kept", InstallStatus.verifyDecisionDue("51:0.1.51", "50:0.1.50", latest = true, installRuns = false))
        assertFalse("a later answer waits on its own", InstallStatus.verifyDecisionDue("50:0.1.50", "50:0.1.50", latest = false, installRuns = false))
        assertFalse("a new install runs", InstallStatus.verifyDecisionDue("50:0.1.50", "50:0.1.50", latest = true, installRuns = true))
        val updater = File("src/updater/java/io/github/excusemi/pulsesquared/update/Updater.kt").readText()
        val verifying = updater.substringAfter("fun verifying(context: Context, version: String) {").substringBefore("\n    }\n")
        assertTrue(verifying, "delay(InstallStatus.VERIFY_WAIT_MS)" in verifying && "notLanded(app, armed, mine)" in verifying)
        val notLanded = updater.substringAfter("private fun notLanded(").substringBefore("\n    }\n")
        val log = notLanded.indexOf("AppLog.log")
        assertTrue("logged once", notLanded.indexOf("delete(context, KEY_VERIFYING)") in 0 until log)
        assertTrue("the outcome line", "InstallStatus.outcome(" in notLanded)
        assertTrue("shown on the update row, in the app's language", "setInstallStatus(context, context.getString(R.string.update_not_landed," in notLanded)
        for (values in listOf("values", "values-nl", "values-de")) {
            val row = File("src/updater/res/$values/strings_update.xml").readText().substringAfter("name=\"update_not_landed\">", "").substringBefore("</string>")
            assertTrue("$values: $row", "%1\$s" in row)
        }
        assertTrue("the hold ends", notLanded.indexOf("LinksBeforeInstall.release()") > notLanded.indexOf("LinksBeforeInstall.holds()"))
        assertFalse("the one-tap install stays", "_ready.value = false" in notLanded || "delete()" in notLanded)
    }

    /** A build the person chose: its own way to try again, never the waiting update's install. */
    @Test fun aChosenBuildNeverFallsBackToTheWaitingUpdate() {
        val line = InstallStatus.line(PackageInstaller.STATUS_FAILURE_ABORTED, "0.1.50", null, InstallStatus.CHOOSE_AGAIN)
        assertEquals("Update 0.1.50 not installed: the install was cancelled; it can be chosen again in Settings > About", line)
        val onStatus = File("src/updater/java/io/github/excusemi/pulsesquared/update/SelfInstaller.kt").readText().substringAfter("fun onStatus(").substringBefore("\n    }\n")
        for (way in listOf("Updater.installFallback(app)", "Updater.verifying(app, version)")) {
            for (l in onStatus.lines().filter { way in it }) assertTrue(l, "if (chosen)" in l.substringBefore(way))
        }
    }

    /** An abandoned session's "aborted" opened the system installer without a tap, or let go of a newer install's gate. */
    @Test fun onlyTheCurrentSessionsStatusCounts() {
        val s = InstallSessions()
        assertTrue("after a process restart: a genuine install's", s.counts(11))
        s.abandoned(11)
        assertFalse("dropped, no newer one yet", s.counts(11))
        s.started(12)
        assertTrue(s.counts(12))
        assertFalse(s.counts(11))
        assertFalse("another old one, answering late", s.counts(10))
        s.abandoned(12)
        assertFalse("its confirm was dropped for a newer build", s.counts(12))
        assertTrue("Android named no session", s.counts(-1))
    }

    /** A status of a dropped session changes nothing: the gate a newer install holds stays, no installer opens. */
    @Test fun aDroppedSessionsStatusIsIgnoredBeforeAnythingElse() {
        val installer = File("src/updater/java/io/github/excusemi/pulsesquared/update/SelfInstaller.kt").readText()
        val onStatus = installer.substringAfter("fun onStatus(").substringBefore("\n    }\n")
        assertTrue(onStatus.indexOf("sessions.counts(") in 0 until onStatus.indexOf("InstallGate.release()"))
        assertEquals("each session given up is noted first", 1, Regex("""installer\.abandonSession\(""").findAll(installer).count())
        assertTrue(installer.indexOf("sessions.abandoned(s.sessionId)") in 0 until installer.indexOf("installer.abandonSession("))
    }

    /** A session refused because another install of the same update was pending is no conflict and no failure. */
    @Test fun aDuplicatePendingInstallIsNoFailure() {
        val msg = "INSTALL_FAILED_DUPLICATE_PACKAGE: Scanning Failed.: Duplicate package io.example.app in pending install"
        for (s in listOf(PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE)) {
            assertEquals(InstallStatus.Next.DUPLICATE, InstallStatus.next(s, msg))
            val line = InstallStatus.line(s, "0.1.50", msg)
            assertEquals("Update 0.1.50: a second install of it was dropped, as another install of the same update was already pending; that one goes on", line)
        }
        assertEquals(InstallStatus.Next.DUPLICATE, InstallStatus.next(PackageInstaller.STATUS_FAILURE_CONFLICT, "Duplicate package io.example.app in pending install"))
        assertEquals("a real conflict stays one", InstallStatus.Next.ONE_TAP,
            InstallStatus.next(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match"))
        assertTrue(InstallStatus.line(PackageInstaller.STATUS_FAILURE_CONFLICT, "0.1.50", "INSTALL_FAILED_UPDATE_INCOMPATIBLE").contains("another signing key"))
        assertEquals(InstallStatus.Next.DONE, InstallStatus.next(PackageInstaller.STATUS_SUCCESS, msg))
    }

    /** After an update nothing waits for the app to be opened: each part that plans alarms hears MY_PACKAGE_REPLACED. */
    @Test fun theManifestBringsEverythingBackAfterAnUpdate() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (receiver in listOf(".update.UpdatedReceiver", ".wakeup.WakeUpReceiver", ".plugins.PluginAlarmReceiver")) {
            val block = manifest.substringAfter("android:name=\"$receiver\"").substringBefore("</receiver>")
            assertTrue("$receiver hears MY_PACKAGE_REPLACED", "android.intent.action.MY_PACKAGE_REPLACED" in block)
            assertTrue("$receiver is not exported", "android:exported=\"false\"" in block)
        }
        // The updater's permissions and receiver: in the manifests of the two builds that have it.
        for (flavor in listOf("testing", "github")) {
            val own = File("src/$flavor/AndroidManifest.xml").readText()
            assertTrue(flavor, "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" in own)
            assertTrue(flavor, "android.permission.REQUEST_INSTALL_PACKAGES" in own)
            assertTrue(flavor, ".update.InstallStatusReceiver\" android:exported=\"false\"" in own)
        }
        val src = File("src/main/java/io/github/excusemi/pulsesquared")
        val updated = File(src, "update/UpdatedReceiver.kt").readText()
        assertTrue("the watch link: asked for once", "companionDeviceCoordinator.connectNow(" in updated)
        assertTrue("one Recent line", "R.string.update_updated_to" in updated)
        assertTrue(File(src, "wakeup/WakeUpReceiver.kt").readText().contains("Intent.ACTION_MY_PACKAGE_REPLACED"))
        assertTrue(File(src, "plugins/ExactAlarm.kt").readText().contains("Intent.ACTION_MY_PACKAGE_REPLACED"))
        // The Application starts the plugins, Keep connected and the updater (it looks for a waiting download again), and
        // sets up presence, the scan and the redial of the watches.
        val app = File(src, "GShockApplication.kt").readText()
        for (step in listOf("pluginHub.start()", "KeepConnected.load(", "Flavor.updates.start(", "LinkKeeper.install(",
            "companionDeviceCoordinator.onProcessStart()")) assertTrue(step, step in app)
        assertTrue(File("src/updater/java/io/github/excusemi/pulsesquared/update/SelfUpdates.kt").readText().contains("Updater.start("))
    }
}
