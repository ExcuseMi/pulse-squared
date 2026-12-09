package io.github.excusemi.pulsesquared.ui.watchhealth

import io.github.excusemi.pulsesquared.ui.health.HealthOpenRead
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import org.avmedia.gshockapi.io.RawSettingIO
import org.avmedia.gshockapi.io.SettingLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Activity details once said "The watch did not answer" while connected. A LifeLog read had started (a page
 * opened), the watch answered busy (00 01) during its start, and the person's settings read failed at once. With a
 * fake watch that answers busy while a transfer starts: the person's read waits for it and then succeeds, the screen
 * says "Waiting for the watch..." meanwhile; and opening a page never starts a LifeLog read.
 */
class ReadDuringTransferTest {
    private class FakeWatch : SettingLink {
        @Volatile var busy = true
        val frame = byteArrayOf(0x53, 1, 2, 3, 4)
        var requests = 0

        override fun sendRequest(bytes: ByteArray) {
            requests++
            // During the transfer's start the watch answers everything with busy, never the frame asked for.
            if (busy) TestWatchLink.link.rawSettings.offer("0x00 01") else if (bytes[0] == frame[0]) TestWatchLink.link.rawSettings.offer(frame.joinToString(" ", "0x") { "%02X".format(it) })
        }

        override fun sendPacket(packet: IntArray) = Unit
        override suspend fun sendChecked(bytes: ByteArray): Boolean = true
    }

    private val watch = FakeWatch()
    private val access = WatchSettingsAccess().apply {
        busyCheck = { watch.busy }
        waitStepMs = 20
    }

    @Before fun install() {
        TestWatchLink.install().rawSettings.link = watch
        TestWatchLink.link.rawSettings.settleMs = 0
    }

    @After fun release() {
        TestWatchLink.release()
    }

    @Test
    fun theSettingsReadWaitsForTheTransferAndSucceeds() = runBlocking {
        val read = async { access.read(0x53) }
        delay(150)
        assertTrue("the screen says it waits", access.waiting.value)
        watch.busy = false
        val frame = read.await()
        assertNotNull("the read succeeds after the transfer", frame)
        assertEquals(0x53, frame!![0].toInt())
        assertFalse(access.waiting.value)
    }

    @Test
    fun aTransferThatNeverEndsGivesAReasonNotAHang() = runBlocking {
        access.waitMaxMs = 100
        assertNull(access.read(0x53))
        assertEquals("0x53: the watch is busy sending health data", access.explain(0x53))
        assertEquals("nothing was sent while busy", 0, watch.requests)
    }

    /** The wake-up alarms are written at a connection, as the health transfer starts: the write waits, never fails at once. */
    @Test
    fun aWriteWaitsForTheTransferInsteadOfFailing() = runBlocking {
        val write = async { access.update(0x53, setOf(1), change = { f -> f.copyOf().also { it[1] = 9 } }) }
        delay(150)
        assertTrue("the write waits", access.waiting.value)
        assertEquals("nothing was sent while busy", 0, watch.requests)
        watch.busy = false
        val r = write.await()
        assertFalse("not refused as busy", r is org.avmedia.gshockapi.io.SettingWriteResult.Failed && r.message == io.github.excusemi.pulsesquared.watchvalues.SettingReasons.BUSY)
        assertTrue("the watch was asked after the transfer", watch.requests > 0)
    }

    @Test
    fun aWriteDuringATransferThatNeverEndsIsRefusedAsBusy() = runBlocking {
        access.waitMaxMs = 100
        val r = access.update(0x53, setOf(1), change = { f -> f })
        assertTrue(r is org.avmedia.gshockapi.io.SettingWriteResult.Failed)
        assertEquals(0, watch.requests)
    }

    @Test
    fun openingAPageStartsNoLifeLogRead() {
        val open = HealthOpenRead(clock = { 1_000_000L }, running = { false })
        assertFalse(open.tryStart(lifeLog = true))
        assertTrue("a step-counter watch still reads on open", open.tryStart(lifeLog = false))
    }
}
