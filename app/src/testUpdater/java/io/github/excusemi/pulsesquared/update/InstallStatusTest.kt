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
        assertTrue("the watch link: presence observed again", "application.init()" in updated)
        assertTrue("one Recent line", "R.string.update_updated_to" in updated)
        assertTrue(File(src, "wakeup/WakeUpReceiver.kt").readText().contains("Intent.ACTION_MY_PACKAGE_REPLACED"))
        assertTrue(File(src, "plugins/ExactAlarm.kt").readText().contains("Intent.ACTION_MY_PACKAGE_REPLACED"))
        // The Application starts the plugins, Keep connected and the updater (it looks for a waiting download again).
        val app = File(src, "GShockApplication.kt").readText()
        for (step in listOf("pluginHub.start()", "KeepConnected.load(", "Flavor.updates.start(", "LinkKeeper.install(")) assertTrue(step, step in app)
        assertTrue(File("src/updater/java/io/github/excusemi/pulsesquared/update/SelfUpdates.kt").readText().contains("Updater.start("))
    }
}
