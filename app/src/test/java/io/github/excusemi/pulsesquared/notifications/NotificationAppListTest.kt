package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Test

/** The app list: apps that post notifications, the recently notifying ones first (latest first), then A to Z. */
class NotificationAppListTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 100 * day
    private val apps = listOf(
        AppEntry("com.calc", "Calculator", notifies = false), AppEntry("com.whatsapp", "WhatsApp"), AppEntry("com.gm", "Gmail"),
        AppEntry("com.bank", "bank"), AppEntry("com.signal", "Signal"), AppEntry("com.old", "Old chat"),
    )

    @Test fun recentFirstThenByName() {
        val last = mapOf("com.signal" to now - 3_000, "com.whatsapp" to now - 1_000, "com.old" to now - 30 * day)
        assertEquals(listOf("WhatsApp", "Signal", "bank", "Gmail", "Old chat"), InstalledApps.forPicker(apps, emptySet(), last, now).map { it.label })
    }

    @Test fun anAppThatCannotNotifyIsLeftOutUnlessChosen() {
        assertEquals(false, InstalledApps.forPicker(apps, emptySet(), emptyMap(), now).any { it.packageName == "com.calc" })
        assertEquals(true, InstalledApps.forPicker(apps, setOf("com.calc"), emptyMap(), now).any { it.packageName == "com.calc" })
    }

    @Test fun recencyIsKeptAndWrittenAtMostOncePerAppPerInterval() {
        val kv = object : KeyValueStore {
            val m = HashMap<String, String>()
            var writes = 0
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { writes++; m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        var t = 1_000L
        val r = NotificationRecency(kv, clock = { t }, writeEveryMs = 600_000L)
        repeat(5) { r.posted("com.chat"); t += 1_000 }
        assertEquals(1, kv.writes)
        assertEquals(5_000L, r.all()["com.chat"])
        t += 600_000L
        r.posted("com.chat")
        assertEquals(2, kv.writes)
        assertEquals(mapOf("com.chat" to t), NotificationRecency(kv).all())
    }
}
