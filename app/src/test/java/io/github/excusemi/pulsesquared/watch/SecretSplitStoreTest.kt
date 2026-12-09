package io.github.excusemi.pulsesquared.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The Home Assistant token and the MQTT password stay out of Android's backup. */
class SecretSplitStoreTest {
    private class Mem : KeyValueStore {
        val m = linkedMapOf<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val main = Mem()
    private val secrets = Mem()
    private val kv = SecretSplitStore(main, secrets)

    @Test fun tokensAndPasswordsGoToTheSecretsFile() {
        kv.put("plugin.home_assistant_mqtt.ha.token", "eyJ.a.b")
        kv.putAll(mapOf("plugin.home_assistant_mqtt.broker.password" to "hunter2", "plugin.home_assistant_mqtt.broker.host" to "ha.local",
            "plugin.jsruntime.mqtt.password_secret" to "pw"))
        assertEquals(setOf("plugin.home_assistant_mqtt.broker.host"), main.m.keys)
        assertEquals(3, secrets.m.size)
        assertEquals("hunter2", kv.get("plugin.home_assistant_mqtt.broker.password"))
        assertTrue("plugin.home_assistant_mqtt.ha.token" in kv.keys())
        kv.delete("plugin.home_assistant_mqtt.ha.token")
        assertNull(kv.get("plugin.home_assistant_mqtt.ha.token"))
    }

    @Test fun theAppsOwnKeysAndJsCodeStay() {
        kv.put("log_upload_token_override", "x")
        kv.put("plugin.jsruntime.token-tracker.files", "code")
        assertEquals(2, main.m.size)
        assertTrue(secrets.m.isEmpty())
    }

    @Test fun theSecretsFileIsLeftOutOfBackups() {
        for (f in listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml")) {
            val xml = File(f).readText()
            val want = if ("data_extraction" in f) 2 else 1
            assertEquals(f, want, Regex("""<exclude domain="sharedpref" path="${SecretSplitStore.FILE}.xml"/>""").findAll(xml).count())
        }
    }
}
