package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import org.avmedia.gshockapi.io.RawSettingIO
import org.avmedia.gshockapi.io.SettingLink
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStations
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Set watch to Oostende": the port goes over the transfer, the setting selects it, the result is a line and an event. */
@RunWith(RobolectricTestRunner::class)
class TidePortSenderTest {
    /** A watch with the tide setting (unit 2) on its preset port. */
    private class FakeWatch : SettingLink {
        var frame = byteArrayOf(0x2E, 2, 0, 17, 0, 0, 0, 0)
        override fun sendRequest(bytes: ByteArray) {
            if (bytes.size == 2 && bytes[0] == 0x2E.toByte() && bytes[1] == 2.toByte()) TestWatchLink.link.rawSettings.offer(frame.joinToString(" ", "0x") { "%02X".format(it) })
        }
        override fun sendPacket(packet: IntArray) = Unit
        override suspend fun sendChecked(bytes: ByteArray): Boolean {
            if (bytes.size == frame.size && bytes[0] == 0x2E.toByte() && bytes[1] == 2.toByte()) frame = bytes.copyOf()
            return true
        }
    }

    private val watch = FakeWatch()
    private val sender = TidePortSender(WatchSettingsAccess().apply { busyCheck = { false } }, ApplicationProvider.getApplicationContext()).apply { val key = "gshock-" + java.util.UUID.randomUUID(); watchKey = { key } }
    private val oostende = TideStations.ALL.first { it.name == "Oostende" }

    @Before fun install() {
        TestWatchLink.install().rawSettings.link = watch
        TestWatchLink.link.rawSettings.settleMs = 0
        Events.clear()
    }

    @After fun release() {
        TestWatchLink.release()
    }

    private fun lastResult() = Events.query(EventFilter()).first { it.kind == EventKind.WATCH_COMMAND_DONE || it.kind == EventKind.WATCH_COMMAND_FAILED }

    @Test fun aSentPortIsSelectedKeptAndReported() = runBlocking {
        var sentBytes: ByteArray? = null
        sender.transfer = { sentBytes = it; null }
        assertEquals("Oostende sent to the watch and selected.", sender.send(oostende, auto = false))
        assertEquals(163, sentBytes!!.size)
        val s = TideSettingCodec.parse(watch.frame)!!
        assertEquals(TideSettingCodec.SOURCE_APP_PORT, s.source)
        assertEquals(1, s.appPort)
        assertEquals("Oostende", sender.sent()!!.name)
        assertEquals(EventKind.WATCH_COMMAND_DONE, lastResult().kind)
    }

    @Test fun aFailedTransferChangesNothingAndSaysWhy() = runBlocking {
        sender.transfer = { "The watch refused the record." }
        val line = sender.send(oostende, auto = true)
        assertEquals("The watch refused the record. Nothing was changed in the tide setting.", line)
        assertEquals(TideSettingCodec.SOURCE_PRESET, TideSettingCodec.parse(watch.frame)!!.source)
        assertNull(sender.sent())
        val r = lastResult()
        assertEquals(EventKind.WATCH_COMMAND_FAILED, r.kind)
        assertEquals(line, r.outcome?.why)
    }
}
