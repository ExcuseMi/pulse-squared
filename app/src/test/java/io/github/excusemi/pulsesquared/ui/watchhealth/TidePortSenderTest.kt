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
    private val key = "gshock-" + java.util.UUID.randomUUID()
    private var night = false
    private val sender = TidePortSender(WatchSettingsAccess().apply { busyCheck = { false } }, ApplicationProvider.getApplicationContext()).apply { watchKey = { key }; quietNight = { night } }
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
        sender.transfer = { "The watch refused the tide transfer (state 1, reason 2)." }
        val line = sender.send(oostende, auto = true)
        assertEquals("The watch refused the tide data. Nothing was changed in the tide setting.", line)
        assertEquals(TideSettingCodec.SOURCE_PRESET, TideSettingCodec.parse(watch.frame)!!.source)
        assertNull(sender.sent())
        val r = lastResult()
        assertEquals(EventKind.WATCH_COMMAND_FAILED, r.kind)
        assertEquals(line, r.outcome?.why)
    }

    /** The library's reasons (English) map to the app's texts; an unknown one is the generic text. */
    @Test fun transferReasonsMapToTheAppsTexts() = runBlocking {
        sender.transfer = { "The watch did not answer the start of the transfer." }
        assertEquals("The watch did not answer the start of the transfer. Nothing was changed in the tide setting.", sender.send(oostende, auto = false))
        sender.transfer = { "The tide transfer ended: link lost" }
        assertEquals("The transfer broke off. Nothing was changed in the tide setting.", sender.send(oostende, auto = false))
        sender.transfer = { "Something new from the library." }
        assertEquals("Sending the tide data failed. Nothing was changed in the tide setting.", sender.send(oostende, auto = false))
    }

    /** In Dutch the whole line is Dutch; the English reason is only in the log, without the station's name. */
    @Test @org.robolectric.annotation.Config(qualifiers = "nl") fun aFailedTransferIsDutchInDutch() = runBlocking {
        val logged = mutableListOf<String>()
        val tree = object : timber.log.Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logged += message }
        }
        timber.log.Timber.plant(tree)
        try {
            sender.transfer = { "The watch did not answer the start of the transfer." }
            val line = sender.send(oostende, auto = false)
            assertEquals("Het horloge antwoordde niet op het begin van de overdracht. Er is niets veranderd aan de getij-instelling.", line)
            org.junit.Assert.assertTrue(logged.toString(), logged.any { "The watch did not answer the start of the transfer." in it })
            org.junit.Assert.assertFalse(logged.toString(), logged.any { "Oostende" in it })
        } finally {
            timber.log.Timber.uproot(tree)
        }
    }

    /** Every known reason has its own text, in both languages. */
    @Test fun everyKnownReasonHasItsOwnText() {
        val reasons = listOf(
            io.github.excusemi.pulsesquared.watchvalues.SettingReasons.NO_ANSWER_UNCHANGED,
            "The watch did not answer the start of the transfer.",
            "The watch refused the tide transfer (state 1, reason 0).",
            "The watch did not say how big the pieces are, or said a size the app does not accept.",
            "A piece of the tide data could not be sent to the watch.",
            "The watch did not confirm the end of the transfer.",
            "The watch aborted the transfer.",
            "The tide transfer ended: timeout",
        )
        val ids = reasons.map { io.github.excusemi.pulsesquared.tide.TideTransferReasons.text(it) }
        assertEquals(ids.size, ids.toSet().size)
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.R.string.tide_fail_other in ids)
    }

    /** Automatic, the phone near another station a day later: due. */
    private fun dueNearOther(): io.github.excusemi.pulsesquared.tide.NearPort = runBlocking {
        sender.transfer = { null }
        sender.send(oostende, auto = true, byUser = true)
        val store = io.github.excusemi.pulsesquared.tide.SentPortStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(ApplicationProvider.getApplicationContext()))
        store.set(key, store.get(key)!!.copy(atMs = System.currentTimeMillis() - 2 * 24 * 3_600_000L))
        Events.clear()
        val other = TideStations.ALL.first { it.name != "Oostende" }
        io.github.excusemi.pulsesquared.tide.NearPort(other, 3.0).also { assertEquals(true, sender.autoSendDue(sender.readSetting(), it)) }
    }

    /** Opening the Tide page sends the automatic port as the app's, never as the person's tap. */
    @Test fun theAutomaticSendIsTheAppsNotThePersons() = runBlocking {
        val near = dueNearOther()
        sender.autoSendIfDue(sender.readSetting(), near)
        val asked = Events.query(EventFilter()).first { it.kind == EventKind.WATCH_COMMAND_REQUESTED }
        assertEquals(io.github.excusemi.pulsesquared.plugin.api.ActorType.APP, asked.actor.type)
    }

    /** The page opened in the quiet night: nothing is written. */
    @Test fun noAutomaticSendInTheQuietNight() = runBlocking {
        val near = dueNearOther()
        night = true
        assertNull(sender.autoSendIfDue(sender.readSetting(), near))
        assertEquals(emptyList<Any>(), Events.query(EventFilter()).filter { it.kind == EventKind.WATCH_COMMAND_REQUESTED })
    }
}
