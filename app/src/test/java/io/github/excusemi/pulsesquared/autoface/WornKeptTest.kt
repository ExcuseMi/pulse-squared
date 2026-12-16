package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Taken off keeps the last worn time: the kept state still says when it was worn, after a restart too. */
class WornKeptTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 10, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun step(st: AutoFaceState, input: AutoFaceInput) = FaceFacts.step(st, input, zone, 120 to 105)

    private val mem = object : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun takenOffKeepsTheLastWornTimeAcrossARestart() {
        var st = AutoFaceState(tick = at(14, 0), hrMode = "always", steps = 1000, hr = 70)
        st = step(st, AutoFaceInput.Values(at(14, 30), 1100, 72))
        assertEquals(at(14, 30), st.wornAt)
        st = step(st, AutoFaceInput.Values(at(15, 30), 1100, 72, offWrist = true))
        assertEquals(false, FaceFacts.worn(st, at(15, 30)))
        // The app restarts: the state comes back from the store.
        AutoFaceStore(mem).state = st
        val back = AutoFaceStore(mem).state
        assertEquals(st, back)
        assertEquals(at(14, 30), back.wornAt)
        val line = FaceFacts.describe(back, WatchFace(), null, at(16, 19))
        assertTrue(line, "worn 109 min ago (taken off, seen 49 min ago)" in line)
        assertEquals(false, FaceFacts.worn(back, at(16, 19)))
        // An older heart rate does not put it back on; a newer change does.
        assertEquals(false, FaceFacts.worn(step(back, AutoFaceInput.Sleep(at(16, 20), false, hrAt = at(15, 0))), at(16, 20)))
        val on = step(back, AutoFaceInput.Values(at(16, 40), 1180, 75))
        assertEquals(true, FaceFacts.worn(on, at(16, 40)))
        assertTrue("worn 0 min ago," in FaceFacts.describe(on, WatchFace(), null, at(16, 40)))
    }
}
