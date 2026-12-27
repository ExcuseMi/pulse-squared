package io.github.excusemi.pulsesquared.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Home Assistant token and the MQTT password go to the file that Android's cloud backup leaves out (AndroidBackupRulesTest). */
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
}
