package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.tide.FixedPorts
import io.github.excusemi.pulsesquared.tide.TideMode
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import org.avmedia.gshockapi.io.RawSettingIO
import org.avmedia.gshockapi.io.SettingLink
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideUserPointCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Fixed ports on a fake watch: the order of the writes, the slot shown, the daily refresh that leaves the person's own point alone. */
@RunWith(RobolectricTestRunner::class)
class FixedPortsWriterTest {
    private class FakeWatch(val log: MutableList<String>) : SettingLink {
        val frames = mutableMapOf(2 to byteArrayOf(0x2E, 2, 0, 17, 0, 0, 0, 0)).apply {
            for (n in 1..3) put(TideUserPointCodec.unit(n), byteArrayOf(0x2E, TideUserPointCodec.unit(n).toByte()) + TideUserPointCodec.encode(TideUserPointCodec.FACTORY)!!)
        }
        val reads = mutableListOf<Int>()
        override fun sendRequest(bytes: ByteArray) {
            if (bytes.size == 2 && bytes[0] == 0x2E.toByte()) reads += bytes[1].toInt()
            if (bytes.size == 2 && bytes[0] == 0x2E.toByte()) frames[bytes[1].toInt()]?.let { f -> TestWatchLink.link.rawSettings.offer(f.joinToString(" ", "0x") { "%02X".format(it) }) }
        }
        override fun sendPacket(packet: IntArray) = Unit
        override suspend fun sendChecked(bytes: ByteArray): Boolean {
            if (bytes.size > 2 && bytes[0] == 0x2E.toByte()) {
                frames[bytes[1].toInt()] = bytes.copyOf()
                log += "2E %02X".format(bytes[1])
            }
            return true
        }
    }

    private val log = mutableListOf<String>()
    private val watch = FakeWatch(log)
    private val access = WatchSettingsAccess().apply { busyCheck = { false } }
    private val key = "gshock-" + java.util.UUID.randomUUID()
    private val sender = TidePortSender(access, ApplicationProvider.getApplicationContext()).apply { watchKey = { key }; transfer = { log += "record"; null } }
    private val brussels = ZoneId.of("Europe/Brussels")
    private var clock = ZonedDateTime.of(2026, 11, 29, 9, 0, 0, 0, brussels).toInstant()
    private var night = false
    private val writer = FixedPortsWriter(access, sender, ApplicationProvider.getApplicationContext()).apply { now = { clock }; zone = { brussels }; quietNight = { night } }
    // The app's own list (the asset and the person's stations), as the screen and the refresh use it.
    private val stations = sender.stations().filter(io.github.excusemi.pulsesquared.tide.TideHarmonics::canPredict)
    private val oostende = stations.firstOrNull { it.name.startsWith("Oostende") } ?: stations[0]
    private val a = stations.first { it != oostende }
    private val b = stations.last()

    @Before fun install() {
        TestWatchLink.install().rawSettings.link = watch
        TestWatchLink.link.rawSettings.settleMs = 0
        Events.clear()
    }

    @After fun release() {
        TestWatchLink.release()
    }

    private fun setting() = TideSettingCodec.parse(watch.frames[2]!!)!!

    @Test fun port1IsTheRecordThenTheOwnPointsThenTheShownSlot() = runBlocking {
        val line = writer.apply(listOf(oostende, a, b, null), active = 2, setting = setting())
        assertEquals("Fixed ports written to the watch.", line)
        // The record and its id (the shown slot untouched), own points 1 and 2, then the slot shown: own point 1.
        assertEquals(listOf("record", "2E 02", "2E 03", "2E 04", "2E 02"), log)
        assertEquals(1, setting().source)
        assertEquals(1, setting().appPort)
        val p = TideUserPointCodec.parse(watch.frames[3]!!, 1)!!
        assertEquals(a.zoneQuarterHours / 4f, p.utcOffsetHours)
        assertTrue(FixedPorts.matches(p, writer.written()[1]!!))
        // Port 1 already on the watch: no second record; the same points are no new write; only the slot shown changes.
        log.clear()
        writer.apply(listOf(oostende, a, b, null), active = 1, setting = setting())
        assertEquals(listOf("2E 02"), log)
        assertEquals(TideSettingCodec.SOURCE_APP_PORT, setting().source)
    }

    @Test fun showingASlotSetsTheSource() = runBlocking {
        writer.select(4)
        assertEquals(3, setting().source)
        assertEquals(4, writer.active())
    }

    @Test fun theDailyRefreshWritesOnceADayAndLeavesThePersonsPointAlone() = runBlocking {
        writer.setMode(TideMode.FIXED)
        writer.setPicks(listOf(oostende, a, b, null))
        // Own point 1 holds a place the person entered.
        watch.frames[3] = byteArrayOf(0x2E, 3) + TideUserPointCodec.encode(TideUserPointCodec.Point(4, 20, 51.23, 2.93, 1f, false))!!
        val line = writer.refreshOnConnect()
        assertEquals("Today's high tides written; port 2 skipped, it holds a place you entered.", line)
        assertEquals(listOf("2E 04"), log)
        assertEquals(4, TideUserPointCodec.parse(watch.frames[3]!!, 1)!!.hour)
        // Own point 1 was skipped, so the refresh stays due; written today for port 3.
        assertTrue(writer.refreshDue(stations))
        watch.frames[3] = byteArrayOf(0x2E, 3) + TideUserPointCodec.encode(TideUserPointCodec.FACTORY)!!
        log.clear()
        writer.refreshOnConnect()
        assertEquals(listOf("2E 03"), log)
        // Nothing due until the next day.
        log.clear()
        assertNull(writer.refreshOnConnect())
        assertEquals(emptyList<String>(), log)
        clock = clock.plusSeconds(24 * 3600)
        writer.refreshOnConnect()
        assertEquals(listOf("2E 03", "2E 04"), log)
    }

    /** A link back at 00:40 in the quiet night: the day's own points wait for the morning, then go once. */
    @Test fun theDailyRefreshWaitsForTheEndOfTheQuietNight() = runBlocking {
        writer.setMode(TideMode.FIXED)
        writer.setPicks(listOf(oostende, a, b, null))
        night = true
        assertNull(writer.refreshOnConnect())
        assertNull(writer.refreshIfDue(stations))
        assertEquals(emptyList<String>(), log)
        assertTrue(writer.refreshDue(stations))
        night = false
        writer.refreshOnConnect()
        assertEquals(listOf("2E 03", "2E 04"), log)
    }

    private val nearOostende = io.github.excusemi.pulsesquared.tide.Place("", oostende.latitude, oostende.longitude)

    @Test fun automaticWithoutAnAutomaticPortWritesNothing() = runBlocking {
        writer.setPicks(listOf(oostende, a, b, null))
        writer.here = { nearOostende }
        assertNull("nothing sent yet", writer.refreshOnConnect())
        // A port chosen by hand: the person left automatic.
        sender.send(oostende, auto = false)
        log.clear()
        assertNull(writer.refreshOnConnect())
        assertEquals(emptyList<String>(), log)
    }

    @Test fun automaticReadsNothingAtNight() = runBlocking {
        writer.here = { nearOostende }
        sender.send(oostende, auto = true)
        log.clear(); watch.reads.clear()
        night = true
        assertNull(writer.refreshOnConnect())
        assertEquals("the tide setting (2E 02) is not read at night", emptyList<Int>(), watch.reads)
        assertEquals(emptyList<String>(), log)
        night = false
        assertTrue(writer.refreshOnConnect() != null)
        assertTrue("the morning's writes: $log", "2E 03" in log)
    }

    @Test fun automaticWritesTheNextThreeNearestIntoTheFreeOwnPoints() = runBlocking {
        writer.here = { nearOostende }
        val picks = writer.autoPicks(nearOostende, sender.stations())
        assertEquals(oostende, picks[0])
        assertTrue("three more stations near Oostende: $picks", picks.all { it != null })
        sender.send(oostende, auto = true)
        // Own point 2 holds a place the person entered: never replaced.
        val theirs = byteArrayOf(0x2E, 4) + TideUserPointCodec.encode(TideUserPointCodec.Point(4, 20, 51.23, 2.93, 1f, false))!!
        watch.frames[4] = theirs
        log.clear()
        assertEquals("Nearby ports written; port 3 skipped, it holds a place you entered.", writer.refreshOnConnect())
        assertEquals(listOf("2E 03", "2E 05"), log)
        assertEquals(theirs.toList(), watch.frames[4]!!.toList())
        // The watch still shows port 1, the nearest; each point read back is the one written for its port.
        assertEquals(TideSettingCodec.SOURCE_APP_PORT, setting().source)
        assertTrue(FixedPorts.matches(TideUserPointCodec.parse(watch.frames[3]!!, 1)!!, writer.written()[1]!!))
        assertEquals(io.github.excusemi.pulsesquared.tide.TidePorts.hash(picks[1]!!), writer.written()[1]!!.hash)
        assertEquals(io.github.excusemi.pulsesquared.tide.TidePorts.hash(picks[3]!!), writer.written()[3]!!.hash)
        // The same day again: nothing new is written.
        log.clear()
        writer.refreshOnConnect()
        assertEquals(emptyList<String>(), log)
        // The next day: today's high tides for the free slots.
        clock = clock.plusSeconds(24 * 3600)
        writer.refreshOnConnect()
        assertEquals(listOf("2E 03", "2E 05"), log)
    }
}
