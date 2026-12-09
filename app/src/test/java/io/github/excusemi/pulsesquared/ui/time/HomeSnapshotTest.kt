package io.github.excusemi.pulsesquared.ui.time

import java.io.File
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.scratchpad.TimeSettingsStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home screen draws its first frame from the stored values, marked as updating, without any watch request. */
class HomeSnapshotTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun theFirstStateIsTheStoredOneMarkedAsUpdating() {
        val store = HomeSnapshotStore(Mem(), clock = { 1_000L })
        val shown = TimeState(timer = 90, homeTime = "Tokyo", batteryLevel = 50, temperature = 21, watchName = "GBX-H5600",
            timeZoneOption = TimeSettingsStorage.TimeZoneOption.LOCAL_MEAN_TIME)
        store.save("AA:BB", HomeSnapshotStore.of(shown))
        val first = HomeSnapshotStore.firstState(store.load("AA:BB"))
        assertEquals(shown.copy(updating = true, fromStore = true, storedAtMs = 1_000L), first)
    }

    /** A stored value without a fresh answer stays marked; it never passes for fresh. */
    @Test fun storedValuesStayMarkedWhenTheWatchDoesNotAnswer() {
        val hour = 3_600_000L
        val store = HomeSnapshotStore(Mem(), clock = { 10 * hour })
        store.save("AA:BB", HomeSnapshot(batteryLevel = 80))
        val first = HomeSnapshotStore.firstState(store.load("AA:BB"))
        assertEquals("updating", HomeSnapshotStore.mark(first, 12 * hour))
        val noAnswer = HomeSnapshotStore.afterFailedRead(first)
        assertEquals("stored, 2 h ago", HomeSnapshotStore.mark(noAnswer, 12 * hour))
        assertEquals(80, noAnswer.batteryLevel)
        // Confirmed by the watch: no mark.
        assertEquals(null, HomeSnapshotStore.mark(noAnswer.copy(fromStore = false), 12 * hour))
    }

    /** A read that got no answer (a DST or world city read that timed out) shows as failed, and a read that works clears it. */
    @Test fun aFailedReadShowsTheReadFailedStateUntilAReadWorks() {
        val first = HomeSnapshotStore.firstState(null)
        assertEquals(io.github.excusemi.pulsesquared.ui.design.Load.Ready, HomeSnapshotStore.load(first, connected = true))
        val failed = HomeSnapshotStore.afterFailedRead(first)
        assertTrue(failed.readFailed && !failed.updating)
        assertEquals(io.github.excusemi.pulsesquared.ui.design.Load.Failed, HomeSnapshotStore.load(failed, connected = true))
        // Not connected is the page's own line, not a failed read.
        assertEquals(io.github.excusemi.pulsesquared.ui.design.Load.Ready, HomeSnapshotStore.load(failed, connected = false))
        assertEquals(io.github.excusemi.pulsesquared.ui.design.Load.Ready, HomeSnapshotStore.load(failed.copy(readFailed = false), connected = true))
        // The view model clears it when the next read starts and when one worked.
        val src = File("src/main/java/io/github/excusemi/pulsesquared/ui/time/TimeViewModel.kt").readText()
        assertTrue("it.copy(updating = true, readFailed = false)" in src)
        assertTrue("HomeSnapshotStore.afterFailedRead(s)" in src)
    }

    @Test fun noStoredValuesGiveTheDefaultsMarkedAsUpdating() {
        val store = HomeSnapshotStore(Mem())
        assertEquals(TimeState(updating = true), HomeSnapshotStore.firstState(store.load("AA:BB")))
        assertEquals(TimeState(updating = true), HomeSnapshotStore.firstState(store.load("")))
        store.save("AA:BB", HomeSnapshot(batteryLevel = 40))
        assertEquals(TimeState(updating = true), HomeSnapshotStore.firstState(store.load("CC:DD")))
    }

    @Test fun aBrokenStoredValueIsIgnored() {
        val mem = Mem().apply { m["home.snapshot.AA:BB"] = "not json" }
        assertEquals(TimeState(updating = true), HomeSnapshotStore.firstState(HomeSnapshotStore(mem).load("AA:BB")))
    }

    /** The view model's first state is built from the store only: no api call before the first frame. */
    @Test fun theViewModelsFirstStateMakesNoWatchRequest() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/ui/time/TimeViewModel.kt").readText()
        val first = src.substringAfter("private val _state = MutableStateFlow(").substringBefore("val state = _state")
        assertTrue(first, "HomeSnapshotStore.firstState(" in first)
        assertTrue(first, !Regex("""\bapi\.""").containsMatchIn(first) && "timeSettingsStorage" !in first)
    }
}
