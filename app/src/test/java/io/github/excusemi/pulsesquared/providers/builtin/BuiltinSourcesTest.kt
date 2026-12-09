package io.github.excusemi.pulsesquared.providers.builtin

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.FreeKind
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignalKind
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySupplier
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.SourceEnv
import io.github.excusemi.pulsesquared.providers.core.SourceMessage
import io.github.excusemi.pulsesquared.providers.core.SourcePipeline
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.SubmitResult
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ntfy and the health signals as built-in sources: registered next to the others, the health defaults (resting heart
 * rate off), a ntfy message's mapping (key, 6 h deadline, tags as skip text), and an urgent message (priority 5) that
 * skips the rule and the wait only while the source's urgent switch is on.
 */
class BuiltinSourcesTest {
    private val zone = ZoneId.of("Europe/Brussels")

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys() = m.keys.toSet()
    }

    private inner class Env : SourceEnv {
        val now = LocalDateTime.of(2026, 12, 2, 23, 30).atZone(zone).toInstant().toEpochMilli()
        val sent = mutableListOf<SourceMessage>()
        override fun now() = now
        override fun zone(): ZoneId = zone
        // Asleep: the default rule (not asleep or driving) does not hold.
        override fun snapshot(watch: String) = ConditionsSnapshot(LocalDateTime.of(2026, 12, 2, 23, 30), FreeKind.WORK, true, false, setOf("home"), worn = true)
        override fun showsNotifications(watch: String) = true
        override fun connected(watch: String) = true
        override suspend fun sendWatch(watch: String, source: SourceRef, msg: SourceMessage, pattern: String): String? { sent += msg; return null }
        override fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage): String? = null
        override fun log(line: String) {}
    }

    private val sub = NtfySubscription("s1", "pulse-squared", "https://ntfy.example.org", token = "tk_secret")
    private val registry = ProviderRegistry().apply {
        register(NtfySupplier({ null }, { listOf(sub) }))
        register(HealthSupplier { null })
    }

    @Test fun bothAreRegisteredAsBuiltInSources() {
        val keys = registry.sources().map { it.key }
        assertEquals(listOf("app:health/rhr_high", "app:health/still", "app:health/step_goal", "app:health/battery_low", "app:ntfy/s1"), keys)
        assertTrue(registry.all.value.all { it.id.builtIn })
        val ntfy = registry.source(NtfySupplier.key("s1"))!!.spec
        assertEquals("pulse-squared", ntfy.name)
        assertEquals("ntfy.example.org", ntfy.description)
        assertFalse("a source per subscription is not urgent as a whole", ntfy.urgent)
        assertEquals("true", ntfy.fields.single { it.id == NtfySupplier.URGENT }.default)
        assertFalse(ntfy.fields.any { it.id.contains("token") || it.default.orEmpty().contains("tk_") })
    }

    @Test fun healthSignalsAllStartOff() {
        val on = HealthSupplier.specs(null).associate { it.id to SourceSetup.defaults(it, true).on }
        assertEquals(mapOf("rhr_high" to false, "still" to false, "step_goal" to false, "battery_low" to false), on)
        assertEquals("app:health/battery_low", HealthSupplier.key(HealthSignalKind.BATTERY_LOW))
    }

    @Test fun ntfyMessageMapping() {
        val b = BuiltinMessage("Disk", "91% full", "m1", "ntfy", "Home", reason = "ntfy priority 5", urgent = true, words = listOf("skull"))
        val m = BuiltinSources.message(b, urgentOn = true, now = 1_000L, defaultDeadlineMs = 6 * 3_600_000L)
        assertEquals("m1", m.key)
        assertEquals(1_000L + 6 * 3_600_000L, m.deadline)
        assertTrue(m.urgent)
        assertTrue(m.skipText!!.contains("skull"))
        assertFalse("the summary is never the title", m.summary!!.contains("Disk"))
        assertFalse(BuiltinSources.message(b, urgentOn = false, now = 0, defaultDeadlineMs = null).urgent)
        assertNull(BuiltinSources.message(b, false, 0, null).deadline)
    }

    @Test fun targetsAreTheWatchesItIsOnFor() {
        assertEquals(listOf("W2"), BuiltinSources.targets(listOf("W1", "W2", SourceStore.ALL), { it == "W2" }, null))
        assertEquals("off everywhere: the first, its off kept once", listOf("W1"), BuiltinSources.targets(listOf("W1", "W2"), { false }, null))
        assertEquals(listOf("W9"), BuiltinSources.targets(listOf("W1"), { true }, "W9"))
    }

    @Test fun urgentSkipsTheRuleAndTheWaitOnlyWithTheSwitchOn() = runBlocking {
        val kv = Mem()
        val store = SourceStore(WatchStore(kv))
        val env = Env()
        val p = SourcePipeline(store, WhenStore(WatchStore(kv)), registry::source, env)
        val key = NtfySupplier.key("s1")
        val b = BuiltinMessage("Server down", "", "u1", "ntfy", "ntfy", reason = "ntfy priority 5", urgent = true)
        // Switch on (the default): out at once while asleep.
        assertEquals(SubmitResult.Delivered(watch = true, phone = false), p.submit(key, "W1", BuiltinSources.message(b, true, env.now, null)))
        // Switch off: an ordinary message, it waits for the rule.
        val r = p.submit(key, "W1", BuiltinSources.message(b.copy(key = "u2"), false, env.now, null))
        assertTrue(r.toString(), r is SubmitResult.Held && r.layer == Layer.WAITING)
        assertEquals(1, env.sent.size)
    }
}
