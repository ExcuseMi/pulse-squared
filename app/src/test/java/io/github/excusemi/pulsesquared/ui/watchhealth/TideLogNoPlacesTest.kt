package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.SettingLink
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideUserPointCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The tide's App log lines and events name ports by number, never by station: the nearest stations place the phone
 * (review 12-18 slice 13 M2). Checked on the lines themselves and through the event sink and the App log.
 */
@RunWith(RobolectricTestRunner::class)
class TideLogNoPlacesTest {
    private fun station(name: String) = TideStation(name, 51.2, 2.9, 4, emptyMap())

    @Test fun automaticPortsAreCountedNotNamed() {
        val line = FixedPortsWriter.autoPortsLog(listOf(station("Oostende"), station("Zeebrugge"), null, station("Dover")))
        assertEquals("Tide automatic ports: 3 picked (ports 1, 2, 4)", line)
        assertFalse(line.contains("Oostende") || line.contains("Dover"))
    }

    @Test fun ownPointsArePortNumbers() {
        assertEquals("Tide own points: high tides written for ports [2, 3] (skipped ports [4])", FixedPortsWriter.ownPointsLog(listOf(2, 3), listOf(4)))
    }

    /** A watch that answers the tide setting and the own points, and takes every write. */
    private class FakeWatch : SettingLink {
        val frames = mutableMapOf(2 to byteArrayOf(0x2E, 2, 0, 17, 0, 0, 0, 0)).apply {
            for (n in 1..3) put(TideUserPointCodec.unit(n), byteArrayOf(0x2E, TideUserPointCodec.unit(n).toByte()) + TideUserPointCodec.encode(TideUserPointCodec.FACTORY)!!)
        }
        override fun sendRequest(bytes: ByteArray) {
            if (bytes.size == 2 && bytes[0] == 0x2E.toByte()) frames[bytes[1].toInt()]?.let { f -> TestWatchLink.link.rawSettings.offer(f.joinToString(" ", "0x") { "%02X".format(it) }) }
        }
        override fun sendPacket(packet: IntArray) = Unit
        override suspend fun sendChecked(bytes: ByteArray): Boolean {
            if (bytes.size > 2 && bytes[0] == 0x2E.toByte()) frames[bytes[1].toInt()] = bytes.copyOf()
            return true
        }
    }

    private val watch = FakeWatch()
    private val access = WatchSettingsAccess().apply { busyCheck = { false } }
    private val key = "gshock-" + java.util.UUID.randomUUID()
    private val sender = TidePortSender(access, ApplicationProvider.getApplicationContext()).apply { watchKey = { key } }
    private val brussels = ZoneId.of("Europe/Brussels")
    private val writer = FixedPortsWriter(access, sender, ApplicationProvider.getApplicationContext()).apply {
        now = { ZonedDateTime.of(2026, 11, 29, 9, 0, 0, 0, brussels).toInstant() }; zone = { brussels }; quietNight = { false }
    }
    private val stations = sender.stations().filter(io.github.excusemi.pulsesquared.tide.TideHarmonics::canPredict)
    private val lines = mutableListOf<String>()
    private val sinkBefore = Events.sink

    @Before fun install() {
        TestWatchLink.install().rawSettings.link = watch
        TestWatchLink.link.rawSettings.settleMs = 0
        Events.clear()
        AppLog.clear()
        Events.sink = { e -> EventText.logWords(e)?.let { lines += it }; AppLog.eventLine(e) }
    }

    @After fun release() {
        Events.sink = sinkBefore
        TestWatchLink.release()
    }

    private fun assertNoName(names: List<String>) {
        val all = lines + AppLog.recentLines()
        assertTrue("something was logged", lines.isNotEmpty())
        for (n in names) assertFalse("$n in ${all.filter { n in it }}", all.any { n in it })
    }

    @Test fun aFailedSendNamesThePortNotTheStation() = runBlocking {
        val s = stations[0]
        sender.transfer = { throw IllegalStateException("link lost") }
        val line = sender.send(s, auto = false, byUser = true)
        assertTrue(line, line.startsWith("Sending Port 1 failed"))
        assertNoName(listOf(s.name))
    }

    @Test fun aFailedFixedPortsWriteNamesThePortsNotTheStations() = runBlocking {
        val picks = listOf(stations[0], stations[1], stations[2], null)
        sender.transfer = { "The transfer did not end." }
        writer.apply(picks, active = 1, setting = null)
        assertNoName(picks.filterNotNull().map { it.name })
    }
}
