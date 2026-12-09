package io.github.excusemi.pulsesquared.history

import androidx.room.Room
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Until a watch paired again is known to be the earlier one, what is read goes to a history file of its new id. On the
 * join that file joins the watch's own history (it was left behind before) and is deleted.
 */
@RunWith(RobolectricTestRunner::class)
class HistoryJoinTest {
    private class Mem : KeyValueStore {
        val m = LinkedHashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val app = RuntimeEnvironment.getApplication()

    private fun write(file: String, block: (HistoryDao) -> Unit) {
        val db = Room.databaseBuilder(app, HistoryDb::class.java, file).addMigrations(*HistoryDb.MIGRATIONS).allowMainThreadQueries().build()
        try { block(db.dao()) } finally { db.close() }
    }

    /** Off the main thread, as the app joins (Room refuses the main thread). */
    private fun <T> off(block: () -> T): T {
        var out: Result<T>? = null
        Thread { out = runCatching(block) }.apply { start(); join() }
        return out!!.getOrThrow()
    }

    @Test fun theTemporaryHistoryJoinsTheWatchsHistoryAndIsDeleted() {
        val store = WatchStore(Mem())
        val old = "gshock-aa0000000001"
        val temp = WatchKeys.of("D1:22:33:44:55:66")
        val oldFile = HistoryDb.fileFor(store, old)
        val tempFile = HistoryDb.fileFor(store, temp)
        write(oldFile) { it.putDay(DayRow("2026-12-01", steps = 5000)); it.putDay(DayRow("2026-12-03", steps = 100)) }
        write(tempFile) { it.putDay(DayRow("2026-12-03", steps = 7200)); it.putDay(DayRow("2026-12-04", steps = 900)) }
        assertEquals(2, off { HistoryDb.join(app, store, temp, old) })
        assertFalse(tempFile in app.databaseList())
        assertNull(store.get(temp, "history.db"))
        // A read that started under the temporary id and stores after the join writes to the watch's own history.
        assertEquals(old, HistoryDb.joinedInto(temp))
        assertEquals("other watches are themselves", "gshock-bb", HistoryDb.joinedInto("gshock-bb"))
        store.mergeInto(temp, old)
        assertEquals(oldFile, HistoryDb.fileFor(store, old))
        write(oldFile) { dao ->
            assertEquals(listOf("2026-12-01" to 5000, "2026-12-03" to 7200, "2026-12-04" to 900), dao.allDays().map { it.date to it.steps })
        }
        // Once: nothing is left to join.
        assertNull(off { HistoryDb.join(app, store, temp, old) })
    }
}
