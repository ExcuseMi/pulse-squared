package io.github.excusemi.pulsesquared.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.watch.AppStores
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A phone restored from Android's backup or transfer drops the secrets and this phone's ids at its first start. */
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
        marker.delete()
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

    @Test fun theRulesLeaveOutTheSecretFiles() {
        for (f in listOf("src/main/res/xml/data_extraction_rules.xml", "src/main/res/xml/backup_rules.xml")) {
            val xml = File(f).readText()
            assertTrue(f, "ntfy_secrets.xml" in xml && "email_secrets.xml" in xml)
        }
    }
}
