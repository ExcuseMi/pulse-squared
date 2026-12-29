package io.github.excusemi.pulsesquared.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A write is seen by the next read at once, and quick writes reach the disk in the order they were made. */
@RunWith(RobolectricTestRunner::class)
class LocalDataStorageOrderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun aReadRightAfterAFireAndForgetWriteSeesIt() {
        for (i in 1..200) {
            LocalDataStorage.put(context, "order.k", "v$i")
            assertEquals("v$i", LocalDataStorage.get(context, "order.k"))
        }
        LocalDataStorage.delete(context, "order.gone")
        LocalDataStorage.put(context, "order.gone", "x")
        LocalDataStorage.delete(context, "order.gone")
        assertEquals(null, LocalDataStorage.get(context, "order.gone"))
        // Waiting for one later write waits for all before it: the disk holds the last of each.
        runBlocking { LocalDataStorage.putAndWait(context, "order.end", "1") }
        LocalDataStorage.forgetCopy()
        assertEquals("v200", LocalDataStorage.get(context, "order.k"))
        assertEquals(null, LocalDataStorage.get(context, "order.gone"))
    }

    @Test fun concurrentWritersLoseNothing() = runBlocking {
        (1..64).map { i -> async(Dispatchers.Default) { if (i % 2 == 0) LocalDataStorage.put(context, "par.$i", "$i") else LocalDataStorage.putAndWait(context, "par.$i", "$i") } }
            .awaitAll()
        for (i in 1..64) assertEquals("$i", LocalDataStorage.get(context, "par.$i"))
        LocalDataStorage.putAndWait(context, "par.end", "1")
        LocalDataStorage.forgetCopy()
        for (i in 1..64) assertEquals("$i", LocalDataStorage.get(context, "par.$i"))
    }

    /** Review 12-18 06-M4b: adding or removing a watch took the copy from its own disk edit, dropping queued puts. */
    @Test fun watchListChangesKeepQueuedWrites() = runBlocking {
        for (i in 1..50) {
            LocalDataStorage.put(context, "addr.name", "n$i")
            LocalDataStorage.addDeviceAddress(context, "AA:BB:CC:DD:EE:%02X".format(i))
            assertEquals("n$i", LocalDataStorage.get(context, "addr.name"))
            LocalDataStorage.put(context, "addr.name", "r$i")
            LocalDataStorage.removeDeviceAddress(context, "AA:BB:CC:DD:EE:%02X".format(i))
            assertEquals("r$i", LocalDataStorage.get(context, "addr.name"))
        }
        LocalDataStorage.addDeviceAddress(context, "AA:BB:CC:DD:EE:FF")
        LocalDataStorage.forgetCopy()
        assertEquals(listOf("AA:BB:CC:DD:EE:FF"), LocalDataStorage.getDeviceAddresses(context).filter { it.startsWith("AA:BB:CC:DD:EE") })
        assertEquals("r50", LocalDataStorage.get(context, "addr.name"))
    }

    /** The writes that reach the store while [block] runs, counted after a write that waits for all before it. */
    private fun edits(block: suspend () -> Unit): Int = runBlocking {
        LocalDataStorage.putAndWait(context, "same.mark", "${System.nanoTime()}")
        val before = LocalDataStorage.edits.get()
        block()
        LocalDataStorage.putAndWait(context, "same.mark", "${System.nanoTime()}")
        LocalDataStorage.edits.get() - before - 1
    }

    @Test fun theSameValueAgainIsNoWrite() {
        runBlocking {
            LocalDataStorage.putAndWait(context, "same.k", "v")
            LocalDataStorage.deleteAsync(context, "same.gone")
            LocalDataStorage.addDeviceAddress(context, "AA:BB:CC:DD:EE:01")
        }
        assertEquals(0, edits {
            LocalDataStorage.put(context, "same.k", "v")
            LocalDataStorage.putAndWait(context, "same.k", "v")
            LocalDataStorage.putAllAndWait(context, mapOf("same.k" to "v", "same.gone" to null))
            LocalDataStorage.delete(context, "same.gone")
            LocalDataStorage.deleteAsync(context, "same.gone")
            LocalDataStorage.addDeviceAddress(context, "aa:bb:cc:dd:ee:01")
        })
        assertEquals("v", LocalDataStorage.get(context, "same.k"))
        LocalDataStorage.forgetCopy()
        assertEquals("v", LocalDataStorage.get(context, "same.k"))
        runBlocking { LocalDataStorage.removeDeviceAddress(context, "AA:BB:CC:DD:EE:01") }
    }

    @Test fun aValueChangedAndChangedBackIsWrittenBothTimes() {
        runBlocking { LocalDataStorage.putAndWait(context, "back.k", "a") }
        assertEquals("only what is stored now counts, in order", 2, edits {
            LocalDataStorage.put(context, "back.k", "b")
            LocalDataStorage.put(context, "back.k", "b")
            LocalDataStorage.put(context, "back.k", "a")
        })
        LocalDataStorage.forgetCopy()
        assertEquals("a", LocalDataStorage.get(context, "back.k"))
    }

    @Test fun waitingForTheSameValueWaitsForTheWriteThatStoresIt() = runBlocking {
        for (i in 1..50) {
            LocalDataStorage.put(context, "wait.k", "v$i")
            LocalDataStorage.putAndWait(context, "wait.k", "v$i")
            LocalDataStorage.forgetCopy()
            assertEquals("v$i", LocalDataStorage.get(context, "wait.k"))
        }
    }

    /** The copy then says what the disk does not: "the same again" is no reason to leave the write out. */
    @Test fun afterAFailedWriteTheSameChangeGoesToTheDisk() = runBlocking {
        LocalDataStorage.putAndWait(context, "fail.k", "a")
        // The change works on the copy and fails in the store.
        var runs = 0
        val failed = runCatching {
            LocalDataStorage.deleteMatching(context) { name -> name == "fail.k" && (++runs == 1 || error("made-up disk error")) }
        }
        assertEquals("the write failed", true, failed.isFailure)
        assertEquals("gone from the copy", null, LocalDataStorage.get(context, "fail.k"))
        LocalDataStorage.deleteAsync(context, "fail.k")
        LocalDataStorage.forgetCopy()
        assertEquals("gone from the disk too", null, LocalDataStorage.get(context, "fail.k"))
    }

    @Test fun severalValuesAreOneWriteReadAtOnce() {
        runBlocking { LocalDataStorage.putAndWait(context, "all.gone", "x") }
        assertEquals(1, edits {
            LocalDataStorage.putAll(context, mapOf("all.a" to "1", "all.b" to "2", "all.gone" to null))
            assertEquals("2", LocalDataStorage.get(context, "all.b"))
            assertEquals(null, LocalDataStorage.get(context, "all.gone"))
        })
        LocalDataStorage.forgetCopy()
        assertEquals("1", LocalDataStorage.get(context, "all.a"))
        assertEquals(null, LocalDataStorage.get(context, "all.gone"))
    }

    /** The step goal is not in every read: one without it keeps the last. */
    @Test fun aReadWithoutAStepGoalKeepsTheGoalBefore() {
        val store = io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)
        store.put("w", "health.last_read.goal", "8000")
        assertEquals(1, edits { io.github.excusemi.pulsesquared.history.LastReadStore.save(context, org.avmedia.gshockapi.model.StepCounterData(hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = null), "w") })
        assertEquals(8000, io.github.excusemi.pulsesquared.history.LastReadStore.stepGoal(context, "w"))
        assertEquals(true, io.github.excusemi.pulsesquared.history.LastReadStore.readAt(context, "w") != null)
    }

    @Test fun writesAreCountedByWhatTheyAreAbout() {
        val before = LocalDataStorage.editsOf["watch face"] ?: 0
        edits {
            LocalDataStorage.put(context, "gshock-aabbccddeeff/auto_face.state", "1")
            LocalDataStorage.put(context, "gshock-aabbccddeeff/auto_face.state", "1")
            LocalDataStorage.put(context, "gshock-aabbccddeeff/auto_face.state", "2")
        }
        assertEquals(before + 2, LocalDataStorage.editsOf["watch face"])
    }

    @Test fun aLabelNeverHoldsAKeysOwnWords() {
        for ((key, label) in mapOf(
            "auto_face.state@gshock-aabbccddeeff" to "watch face", "while.state@anna" to "setting routines", "plugin.annas_plugin.token" to "plugins",
            "plugin.jsruntime.calendar.link.anna.meta" to "calendar links", "plugin.jsruntime.annas-timer.timers" to "JS plugins", "email.state.anna" to "email",
            "DeviceName_AA:BB:CC:DD:EE:01" to SettingLabels.OTHER, "Anna" to SettingLabels.OTHER, "x/anna" to SettingLabels.OTHER, "" to SettingLabels.OTHER,
        )) assertEquals(key, label, SettingLabels.of(key))
    }
}
