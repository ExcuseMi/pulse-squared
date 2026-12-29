package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.services.PhoneFix
import io.github.excusemi.pulsesquared.ui.devices.LastSeenText
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** "Last seen": a drop stores a point; without the permission the time only; the oldest go beyond five. */
class LastSeenTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val store = LastSeenStore(WatchStore(Mem()))
    private var clock = 1_000_000L
    private var granted = true
    private var located = 0
    private val stored = mutableListOf<LastSeenPoint>()
    private val recorder = LastSeenRecorder(
        store, { granted }, { located++; PhoneFix(50.8467, 4.3525, 30f) }, { _, _ -> "Brussels" }, { clock },
        onStored = { _, p -> stored += p },
    )

    @Test fun aDropStoresWhereAndWhen() = runBlocking {
        recorder.record("gshock-a", dropped = true)
        val p = store.last("gshock-a")!!
        assertEquals(LastSeenPoint(1_000_000L, 50.8467, 4.3525, 30f, "Brussels", dropped = true), p)
        assertEquals(listOf(p), stored)
        assertNull("another watch has none", store.last("gshock-b"))
    }

    @Test fun withoutThePermissionOnlyTheTimeAndNoLocationIsRead() = runBlocking {
        granted = false
        recorder.record("gshock-a", dropped = true)
        assertEquals(LastSeenPoint(1_000_000L, dropped = true), store.last("gshock-a"))
        assertEquals(0, located)
        assertFalse(store.last("gshock-a")!!.hasPlace)
    }

    @Test fun onlyTheLastFiveAreKept() = runBlocking {
        repeat(8) { clock = 1_000L * (it + 1); recorder.record("gshock-a", dropped = it % 2 == 0) }
        val kept = store.points("gshock-a")
        assertEquals(LastSeenStore.KEEP, kept.size)
        assertEquals((4..8).map { it * 1_000L }, kept.map { it.atMs })
        assertEquals(8_000L, store.last("gshock-a")!!.atMs)
    }

    @Test fun aFailingFixStillStoresTheTime() = runBlocking {
        val r = LastSeenRecorder(store, { true }, { error("no fix") }, { _, _ -> "x" }, { clock })
        r.record("gshock-a", dropped = true)
        assertEquals(LastSeenPoint(1_000_000L, dropped = true), store.last("gshock-a"))
    }

    /** A screen reading as the link ends sees the end, not the connect before it, while the fix is still coming. */
    @Test fun theLinksEndIsStoredBeforeTheFixComes() = runBlocking {
        recorder.record("gshock-a", dropped = false)
        clock = 1_360_000L
        var seenDuringFix: LastSeenPoint? = null
        var writes = 0
        val r = LastSeenRecorder(store, { true }, { seenDuringFix = store.last("gshock-a"); PhoneFix(50.8467, 4.3525, 30f) }, { _, _ -> "Brussels" }, { clock },
            onWritten = { writes++ })
        r.record("gshock-a", dropped = true)
        assertEquals(LastSeenPoint(1_360_000L, dropped = true), seenDuringFix)
        assertEquals(LastSeenPoint(1_360_000L, 50.8467, 4.3525, 30f, "Brussels", dropped = true), store.last("gshock-a"))
        assertEquals("the time, then its position in its place", listOf(1_000_000L, 1_360_000L), store.points("gshock-a").map { it.atMs })
        assertEquals(2, writes)
    }

    /** A kept session: connect, the link drops (stored then), the session closes later: last seen stays the drop. */
    @Test fun aSessionClosingAfterItsLinkDroppedKeepsTheDropsTime() = runBlocking {
        recorder.record("gshock-a", dropped = false)
        clock = 1_098_000L
        recorder.record("gshock-a", dropped = true)
        clock = 1_900_000L
        assertNull("no second drop", recorder.record("gshock-a", dropped = true))
        assertEquals(1_098_000L, store.last("gshock-a")!!.atMs)
        // Back on the kept session, then a new drop is stored again.
        clock = 2_000_000L
        recorder.record("gshock-a", dropped = false)
        clock = 2_100_000L
        recorder.record("gshock-a", dropped = true)
        assertEquals(LastSeenPoint(2_100_000L, 50.8467, 4.3525, 30f, "Brussels", dropped = true), store.last("gshock-a"))
    }

    @Test fun theLineNamesThePlaceOrTheCoordinatesOrOnlyTheTime() {
        val day = LocalDate.of(2026, 11, 25)
        val at = day.atTime(14, 32).toInstant(ZoneOffset.UTC).toEpochMilli()
        val uk = java.util.Locale.UK
        assertEquals(LastSeenText.Line("Brussels", "14:32"), LastSeenText.line(LastSeenPoint(at, 50.8, 4.3, 30f, "Brussels"), day, ZoneOffset.UTC, uk))
        assertEquals(LastSeenText.Line("50.8467, 4.3525", "14:32"), LastSeenText.line(LastSeenPoint(at, 50.8467, 4.3525), day, ZoneOffset.UTC, uk))
        assertEquals(LastSeenText.Line(null, "14:32"), LastSeenText.line(LastSeenPoint(at), day, ZoneOffset.UTC, uk))
        assertEquals(LastSeenText.Line(null, "24 Nov 2026, 14:32"), LastSeenText.line(LastSeenPoint(at - 86_400_000L), day, ZoneOffset.UTC, uk))
        assertEquals("24 nov 2026, 14:32", LastSeenText.line(LastSeenPoint(at - 86_400_000L), day, ZoneOffset.UTC, java.util.Locale.forLanguageTag("nl-BE")).time)
        assertEquals("geo:50.846700,4.352500?q=50.846700,4.352500", LastSeenPoint(at, 50.8467, 4.3525).geoUri())
        assertNull(LastSeenPoint(at).geoUri())
    }
}
