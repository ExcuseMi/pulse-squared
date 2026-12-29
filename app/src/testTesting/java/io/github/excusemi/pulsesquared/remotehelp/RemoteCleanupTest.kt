package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.StaleDataCleanup
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import timber.log.Timber

/** Remote help's cleanup on the app's own stores and history files: a dry run changes nothing, apply merges first. Made-up watches. */
@RunWith(RobolectricTestRunner::class)
class RemoteCleanupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val lines = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { synchronized(lines) { lines += message } }
    }
    private val now = "D1:00:00:00:00:02"
    private val id = "gshock-d10000000001"
    private val oldId = "gshock-e10000000009"
    private val cur = "health_history-$id.db"
    private val old = "health_history-$oldId.db"

    @Before fun setUp() {
        Timber.plant(tree)
        StaleDataCleanup.associations = { listOf(now.lowercase()) }
        runBlocking {
            // Values of watches other test classes left in the shared store would count as old ones here.
            LocalDataStorage.deleteMatching(context) { true }
            LocalDataStorage.putAllAndWait(context, mapOf(
                "DeviceAddresses" to "$now,${now.lowercase()}",
                "LastDeviceAddress" to now,
                "watch.id.D10000000002" to id,
                "watch.removed.E10000000009" to "1\tGBX-H5600",
                "night.read@$id" to "keep",
                "night.read@$oldId" to "old",
                "while.list@$id" to "[]",
                "night_hours" to "22:00-09:00",
            ))
        }
        write(cur) { it.putDay(DayRow("2026-01-02", steps = 10)) }
        write(old) { it.putDay(DayRow("2026-01-01", steps = 5)); it.putDay(DayRow("2026-01-02", steps = 99)) }
    }

    @After fun tearDown() {
        Timber.uproot(tree)
        // The app keeps its history files open: closed here, the next test starts from files of its own.
        HistoryDb.delete(context, "", listOf(cur, old))
    }

    private fun write(file: String, block: (HistoryDao) -> Unit) {
        val db = Room.databaseBuilder(context, HistoryDb::class.java, file).addMigrations(*HistoryDb.MIGRATIONS).allowMainThreadQueries().build()
        try { block(db.dao()) } finally { db.close() }
    }

    private fun run(apply: Boolean) = runBlocking {
        val t = System.currentTimeMillis() / 1000
        RemoteRun.run(context, RemoteCommand("20261210t140000-cleanup${if (apply) "a" else "d"}", "abcd1234", t, t + 600, RemoteCleanup.KIND,
            JsonObject().apply { if (apply) addProperty("apply", true) }, "cleanup"))
    }

    @Test fun aDryRunListsAndChangesNothing() {
        val r = run(apply = false)
        assertTrue(r.output.toString(), r.ok)
        val cats = r.output.asJsonObject.getAsJsonObject("categories")
        assertEquals(1, cats.getAsJsonObject("old watch values").get("count").asInt)
        assertEquals(1, cats.getAsJsonObject("watch list entries").get("count").asInt)
        assertTrue(cats.getAsJsonObject("old history files").toString().contains("\"merge\":1"))
        assertFalse("no value in the answer", r.output.toString().contains("\"old\""))
        assertEquals("old", LocalDataStorage.get(context, "night.read@$oldId"))
        assertEquals("$now,${now.lowercase()}", LocalDataStorage.get(context, "DeviceAddresses"))
        assertTrue(old in context.databaseList())
    }

    @Test fun aRestoredWatchThatWaitsToBePairedStaysInTheList() {
        val waits = "D1:00:00:00:00:05"
        runBlocking { LocalDataStorage.putAllAndWait(context, mapOf("DeviceAddresses" to "$now,${now.lowercase()},$waits", "watch.restored.D10000000005" to "1")) }
        val r = run(apply = true)
        assertTrue(r.output.toString(), r.ok)
        // The doubled entry went, so the list was written again.
        assertEquals("$now,$waits", LocalDataStorage.get(context, "DeviceAddresses"))
    }

    @Test fun applyMergesTheOldHistoryThenRemovesItAndKeepsCurrentData() {
        val r = run(apply = true)
        assertTrue(r.output.toString(), r.ok)
        assertFalse(old in context.databaseList())
        // Off the main thread, as the app reads (Room refuses the main thread).
        val days = runBlocking(kotlinx.coroutines.Dispatchers.IO) { HistoryDb.snapshotOf(context, cur) }!!.days.map { it.date to it.steps }
        assertEquals("the old day joined, the watch's own day stays", listOf("2026-01-01" to 5, "2026-01-02" to 10), days)
        assertNull(LocalDataStorage.get(context, "night.read@$oldId"))
        assertNull(LocalDataStorage.get(context, "watch.removed.E10000000009"))
        assertEquals("keep", LocalDataStorage.get(context, "night.read@$id"))
        assertEquals("[]", LocalDataStorage.get(context, "while.list@$id"))
        assertEquals("22:00-09:00", LocalDataStorage.get(context, "night_hours"))
        assertEquals(id, LocalDataStorage.get(context, "watch.id.D10000000002"))
        assertEquals(now, LocalDataStorage.get(context, "DeviceAddresses"))
        assertEquals(listOf(now), LocalDataStorage.getDeviceAddresses(context))
        val line = synchronized(lines) { lines.toList() }.singleOrNull { it.startsWith("Remote help: cleanup_stale:") }
        assertNotNull(line)
        assertTrue(line, line!!.contains("1 old history files") && line.contains("1 history rows merged") && line.contains("1 watch list entries"))
        // Nothing stale is left.
        val again = run(apply = false).output.asJsonObject.getAsJsonObject("categories")
        assertFalse(again.toString(), again.has("old watch values") || again.has("old history files") || again.has("watch list entries"))
    }
}
