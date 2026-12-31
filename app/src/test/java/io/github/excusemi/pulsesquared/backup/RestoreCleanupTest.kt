package io.github.excusemi.pulsesquared.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.watch.AppStores
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A phone restored from Android's cloud backup drops the secrets and the other phone's ids at its first start; after a direct copy only the ids. */
@RunWith(RobolectricTestRunner::class)
class RestoreCleanupTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val kv get() = AppStores.LocalKeyValueStore(context)
    private val marker get() = File(context.noBackupFilesDir, RestoreCleanup.MARKER)
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJhYmMifQ.c2lnbmF0dXJlLXNpZ25hdHVyZQ"

    private fun restored() {
        kv.put("plugin.home_assistant_mqtt.ha.token", jwt)
        kv.put("plugin.home_assistant_mqtt.mqtt.password", "hunter2")
        kv.put("plugin.jsruntime.calendar.ics.fam", "https://calendar.example.org/private/abc123/basic.ics")
        kv.put("log_upload_device", "ab12cd34")
        kv.put("remote_help_seen", "x,y")
        kv.put("DeviceAddresses", "AA:BB:CC:DD:EE:FF")
        kv.put("log_upload_token", "abcdef0123456789abcdef0123456789")
        kv.put("plugin.home_assistant_mqtt.client_id", "pulsesquared-0a1b2c3d")
        marker.delete()
        transferMarker.delete()
    }

    private val transferMarker get() = File(context.filesDir, RestoreCleanup.TRANSFER_MARKER)
    private val secrets = listOf("plugin.home_assistant_mqtt.ha.token", "plugin.home_assistant_mqtt.mqtt.password", "plugin.jsruntime.calendar.ics.fam")
    private val phones = listOf("log_upload_device", "log_upload_token", "remote_help_seen", "plugin.home_assistant_mqtt.client_id")
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val accounts = listOf("ntfy_secrets", "email_secrets", "message_secrets")

    /** As Android's device transfer leaves it: the transfer marker and the accounts' files came along. */
    private fun copied() {
        restored()
        transferMarker.writeText("1")
        // The test's own app start wrote it; a real copy never brings it.
        prefs(RestoreCleanup.NEVER_MOVES).edit().clear().commit()
        accounts.forEach { prefs(it).edit().putString("k", "made-up").commit() }
    }

    @Test fun aDirectCopyKeepsTheSecretsAndDropsThePhonesIds() {
        copied()
        prefs(RestoreCleanup.REMOTE_HELP_SECRETS).edit().putString("wake_topic", "ps-made-up").commit()
        val line = RestoreCleanup.runAtStart(context, updated = false)
        assertTrue(line!!, line.startsWith("Copied straight from another phone"))
        for (k in secrets) assertNotNull(k, kv.get(k))
        for (k in phones) assertNull(k, kv.get(k))
        for (a in accounts) assertEquals(a, "made-up", prefs(a).getString("k", null))
        assertTrue(prefs(RestoreCleanup.REMOTE_HELP_SECRETS).all.isEmpty())
        assertTrue("the first pairing joins the watch", io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(kv, "AA:BB:CC:DD:EE:FF"))
        assertTrue(marker.exists() && transferMarker.exists())
        // Once only.
        kv.put("log_upload_device", "00ff00ff")
        assertNull(RestoreCleanup.runAtStart(context, updated = false))
        assertEquals("00ff00ff", kv.get("log_upload_device"))
    }

    /** What was asked of the watch between the backup and now is not in it. */
    @Test fun theDaysSinceTheBackupAreMarkedNotRecorded() {
        val store = io.github.excusemi.pulsesquared.battery.DayUseStore(AppStores.watchStore(context))
        for (arrive in listOf(::restored, ::copied)) {
            arrive()
            store.save("w", io.github.excusemi.pulsesquared.battery.DayUse(sinceMs = 1_000L, lastMs = 1_795_000_000_000L))
            assertNotNull(RestoreCleanup.runAtStart(context, updated = false))
            assertEquals(listOf(1_795_000_000_000L to true), store.load("w").gaps.map { it.fromMs to it.open })
        }
    }

    /** The other phone's home screen widgets have other ids here: their choices wait, and no new widget gets one by its number. */
    @Test fun theWidgetsChoicesWaitForTheirNewIds() {
        for (arrive in listOf(::restored, ::copied)) {
            arrive()
            kv.put("home_widget_values.5", "steps,nothing,nothing,nothing")
            assertNotNull(RestoreCleanup.runAtStart(context, updated = false))
            assertNull(kv.get("home_widget_values.5"))
            assertEquals("steps,nothing,nothing,nothing", kv.get("home_widget_restored.5"))
            kv.delete("home_widget_restored.5")
        }
    }

    /** The app updated between the copy and its first start: still a copy, its ids go. */
    @Test fun aDirectCopyUpdatedBeforeItsFirstStartIsStillACopy() {
        copied()
        RestoreCleanup.runAtStart(context, updated = true)
        for (k in phones) assertNull(k, kv.get(k))
        for (k in secrets) assertNotNull(k, kv.get(k))
    }

    /** A file that no rules carry is there: a tool copied without the rules, where from is not known. */
    @Test fun aCopyWithoutTheRulesCountsAsCloud() {
        copied()
        prefs(RestoreCleanup.NEVER_MOVES).edit().putString("version", "0.1.1").commit()
        assertTrue(RestoreCleanup.runAtStart(context, updated = false)!!.contains("enter the secrets again"))
        for (k in secrets + phones) assertNull(k, kv.get(k))
        for (a in accounts) assertTrue(a, prefs(a).all.isEmpty())
    }

    /** Secrets files without the marker (the other phone never started this version): not known, so dropped. */
    @Test fun withoutTheMarkerTheSecretFilesGoToo() {
        copied()
        transferMarker.delete()
        RestoreCleanup.runAtStart(context, updated = false)
        for (k in secrets) assertNull(k, kv.get(k))
        for (a in accounts) assertTrue(a, prefs(a).all.isEmpty())
    }

    /** Sharing the log or the watch's data, and remote help: on only on the phone where the person said yes to the dialog. */
    @Test fun whatThePhoneSharedIsOffOnTheNextPhoneAndStaysAfterAnUpdate() {
        val switches = listOf("share_log_on", "share_data_on", "remote_help_enabled", "log_upload_on", "watch_data_on")
        fun on() = switches.forEach { kv.put(it, "true") }
        copied(); on()
        assertTrue(RestoreCleanup.runAtStart(context, updated = false)!!.startsWith("Copied straight"))
        for (k in switches) assertNull("copied: $k", kv.get(k))
        restored(); on()
        assertTrue(RestoreCleanup.runAtStart(context, updated = false)!!.startsWith("Restored from a backup"))
        for (k in switches) assertNull("from the cloud: $k", kv.get(k))
        on()
        RestoreCleanup.runAtStart(context, updated = true)
        for (k in switches) assertEquals("updated: $k", "true", kv.get(k))
        // An update of a version that had no marker yet.
        marker.delete(); transferMarker.delete()
        RestoreCleanup.runAtStart(context, updated = true)
        for (k in switches) assertEquals("first marked by an update: $k", "true", kv.get(k))
    }

    @Test fun anInstallMarksItselfForItsNextPhone() {
        // A new install, and one of an older version that has its own marker already.
        marker.delete(); transferMarker.delete()
        RestoreCleanup.runAtStart(context, updated = false)
        assertTrue(marker.exists() && transferMarker.exists())
        transferMarker.delete()
        assertNull(RestoreCleanup.runAtStart(context, updated = true))
        assertTrue(transferMarker.exists())
    }

    /** A clean-up whose own marker could not be written leaves no transfer marker: the next try would keep the cloud's secrets. */
    @Test fun aFailedCleanUpDoesNotPassForADirectCopy() {
        restored()
        // A file in place of the no_backup folder: the marker cannot be written there.
        val noFolder = File(context.cacheDir, "not-a-folder").apply { writeText("x") }
        val failing = object : android.content.ContextWrapper(context) { override fun getNoBackupFilesDir() = noFolder }
        assertNull(RestoreCleanup.runAtStart(failing, updated = false))
        assertFalse(transferMarker.exists())
        kv.put("plugin.home_assistant_mqtt.ha.token", jwt)
        assertTrue(RestoreCleanup.runAtStart(context, updated = false)!!.contains("enter the secrets again"))
        assertNull(kv.get("plugin.home_assistant_mqtt.ha.token"))
    }

    @Test fun aClientIdThePersonTypedStays() {
        copied()
        kv.put("plugin.home_assistant_mqtt.client_id", "phone-of-ann")
        RestoreCleanup.runAtStart(context, updated = false)
        assertEquals("phone-of-ann", kv.get("plugin.home_assistant_mqtt.client_id"))
    }

    @Test fun theDecisionForADirectCopy() {
        fun d(marked: Boolean = false, updated: Boolean = false, unruled: Boolean = false) =
            RestoreCleanup.decide(marked, hasData = true, updated = updated, transferred = true, unruled = unruled)
        assertEquals(RestoreCleanup.Action.TRANSFER, d())
        assertEquals(RestoreCleanup.Action.TRANSFER, d(updated = true))
        assertEquals(RestoreCleanup.Action.CLEAN, d(unruled = true))
        assertEquals("this phone's own install", RestoreCleanup.Action.NONE, d(marked = true, unruled = true))
    }

    @Test fun theDecision() {
        assertEquals(RestoreCleanup.Action.NONE, RestoreCleanup.decide(marked = true, hasData = true, updated = false))
        assertEquals(RestoreCleanup.Action.MARK, RestoreCleanup.decide(marked = false, hasData = false, updated = false))
        assertEquals("an update of this phone's own install", RestoreCleanup.Action.MARK, RestoreCleanup.decide(marked = false, hasData = true, updated = true))
        assertEquals(RestoreCleanup.Action.CLEAN, RestoreCleanup.decide(marked = false, hasData = true, updated = false))
    }

    @Test fun aRestoredAppDropsSecretsAndIdsOnce() {
        restored()
        val line = RestoreCleanup.runAtStart(context, updated = false)
        assertTrue(line!!, line.contains("home_assistant_mqtt: ha.token"))
        for (k in listOf("plugin.home_assistant_mqtt.ha.token", "plugin.home_assistant_mqtt.mqtt.password", "plugin.jsruntime.calendar.ics.fam", "log_upload_device", "remote_help_seen")) {
            assertNull(k, kv.get(k))
        }
        assertEquals("AA:BB:CC:DD:EE:FF", kv.get("DeviceAddresses"))
        assertTrue(marker.exists())
        // Once only: secrets entered again stay.
        kv.put("plugin.home_assistant_mqtt.ha.token", jwt)
        assertNull(RestoreCleanup.runAtStart(context, updated = false))
        assertEquals(jwt, kv.get("plugin.home_assistant_mqtt.ha.token"))
    }

    @Test fun anUpdatedInstallKeepsItsSecrets() {
        restored()
        assertNull(RestoreCleanup.runAtStart(context, updated = true))
        assertEquals(jwt, kv.get("plugin.home_assistant_mqtt.ha.token"))
        assertTrue(marker.exists())
    }
}
