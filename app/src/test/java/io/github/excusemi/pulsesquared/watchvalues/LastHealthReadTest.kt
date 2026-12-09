package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Last health read": the phone time of the last stored LifeLog read, a value of its own beside the last time sync. */
class LastHealthReadTest {
    private fun registry(read: String?) = WatchVariables.registry(WatchVariables.Env(
        api = io.mockk.mockk(relaxed = true), features = io.mockk.mockk(relaxed = true), raw = io.mockk.mockk(relaxed = true),
        isH5600 = { true }, phoneBattery = { null }, lastSync = { "2026-11-25T10:00:00+01:00" }, lastHealthRead = { read },
    ))

    private fun resolve(read: String?) = kotlinx.coroutines.runBlocking {
        registry(read).resolve(VariableContext("test", java.time.OffsetDateTime.now(), false), setOf(WatchVariables.LAST_HEALTH_READ, "app.last_sync"))
    }

    @Test fun theLastReadIsServedAsAHealthTimeWithOffsetApartFromTheTimeSync() {
        val v = resolve("2026-11-25T19:20:05+01:00")
        assertEquals("2026-11-25T19:20:05+01:00", v[WatchVariables.LAST_HEALTH_READ])
        assertEquals("2026-11-25T10:00:00+01:00", v["app.last_sync"])
        val meta = registry(null).variables.single { it.name == WatchVariables.LAST_HEALTH_READ }.meta!!
        assertEquals(DataUse.STEPS to ValueType.DATE_TIME, meta.use to meta.type)
        assertNull("no read yet: no value", resolve(null)[WatchVariables.LAST_HEALTH_READ])
    }

    @Test fun aReadTimeIsKeptToTheSecondWithItsOffset() {
        val t = java.time.OffsetDateTime.parse("2026-11-25T19:20:05.123456789+01:00")
        assertEquals("2026-11-25T19:20:05+01:00", LastReadStore.readAt(t))
    }
}
