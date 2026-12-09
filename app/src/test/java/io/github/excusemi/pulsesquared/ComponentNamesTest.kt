package io.github.excusemi.pulsesquared

import android.content.ComponentName
import io.github.excusemi.pulsesquared.services.NotificationMonitorService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The names Android keeps outside the app: the launcher entry is MainActivity itself, the notification listener is
 * declared under its own class, a grant of an older class name does not count, and a periodic job replaces its
 * stored worker class.
 */
@RunWith(RobolectricTestRunner::class)
class ComponentNamesTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private fun names(tag: String) = Regex("""<$tag\s[^>]*?android:name="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toList()
    private fun element(tag: String, name: String) =
        Regex("""<$tag\s[^>]*?android:name="${Regex.escape(name)}".*?</$tag>""", RegexOption.DOT_MATCHES_ALL).find(manifest)?.value.orEmpty()

    @Test fun theLauncherEntryIsMainActivity() {
        assertEquals("no alias: one icon, of the app's own class", emptyList<String>(), names("activity-alias"))
        val main = element("activity", ".MainActivity")
        assertTrue(main, "android.intent.action.MAIN" in main && "android.intent.category.LAUNCHER" in main)
    }

    @Test fun theNotificationListenerIsDeclaredUnderItsClass() {
        val listener = element("service", ".services.NotificationMonitorService")
        assertTrue("the listener is declared under its class", "NotificationListenerService" in listener)
        val src = File("src/main/java/io/github/excusemi/pulsesquared/services/NotificationMonitorService.kt").readText()
        assertTrue("the rebind asks for the declared name", "requestRebind(component(context))" in src)
    }

    @Test fun onlyAGrantOfTheListenerItselfCounts() {
        val me = ComponentName("io.github.excusemi.pulsesquared", NotificationMonitorService::class.java.name)
        val other = "com.other/com.other.Listener"
        // The grant of the class name before the rename: the package matches, the class is gone, so access is off.
        val before = "io.github.excusemi.pulsesquared/org.avmedia.gshock" + "GoogleSync.services.NotificationMonitorService"
        assertFalse(NotificationMonitorService.granted(null, me))
        assertFalse(NotificationMonitorService.granted("", me))
        assertFalse(NotificationMonitorService.granted("$other:$before", me))
        assertTrue(NotificationMonitorService.granted("$other:${me.flattenToString()}", me))
        assertTrue(NotificationMonitorService.granted(me.flattenToShortString(), me))
    }

    @Test fun periodicJobsReplaceTheirStoredWorker() {
        val keeps = listOf(File("src/main/java"), File("src/updater/java")).flatMap { it.walk() }.filter { it.extension == "kt" }
            .filter { "ExistingPeriodicWorkPolicy.KEEP" in it.readText() }.map { it.name }.toList()
        assertEquals("a KEEP periodic job keeps a moved worker's old class name forever", emptyList<String>(), keeps)
    }
}
