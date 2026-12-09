package io.github.excusemi.pulsesquared.watchvalues

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The read-back after a setting write: it gives way to a tap, one read for a block, and a value the watch did not keep. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingReadBackTest {
    private val code = 0x51

    private fun byteSetting(key: String, at: Int) = WatchSetting(key, SettingType.Bool, code, setOf(at),
        read = { f -> f[at].toInt() },
        change = { f, v -> f.copyOf().also { it[at] = (v as Int).toByte() } })

    private val a = byteSetting("a", 1)
    private val b = byteSetting("b", 2)

    private class Watch(var frame: ByteArray?) {
        val log = ArrayList<String>()
        var reads = 0
    }

    private fun TestScope.readBack(watch: Watch, waiting: () -> Boolean = { false }) =
        SettingReadBack(backgroundScope, { watch.reads++; watch.log += "read"; watch.frame?.copyOf() }, waiting)

    @Test fun aTapMadeWhileTheReadBackWaitsRunsFirst() = runTest {
        val watch = Watch(byteArrayOf(0x51, 5, 0))
        var tapRunning = false
        val rb = readBack(watch) { tapRunning }
        rb.expect(a, 5)
        // The person taps again before the read-back's turn: that write takes 3 s.
        launch {
            delay(500)
            tapRunning = true
            watch.log += "tap start"
            delay(3_000)
            watch.log += "tap end"
            tapRunning = false
        }
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(listOf("tap start", "tap end", "read"), watch.log)
        assertEquals(emptySet<String>(), rb.checking.value)
    }

    @Test fun writesToOneBlockGetOneRead() = runTest {
        val watch = Watch(byteArrayOf(0x51, 5, 7))
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5)
        rb.expect(b, 7)
        assertEquals(setOf("a", "b"), rb.checking.value)
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(1, watch.reads)
        assertTrue(seen.isEmpty())
        assertEquals(emptySet<String>(), rb.checking.value)
    }

    @Test fun aValueTheWatchDidNotKeepComesBackWithTheWatchsValue() = runTest {
        val watch = Watch(byteArrayOf(0x51, 1, 7))
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5)
        rb.expect(b, 7)
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(listOf(SettingReadBack.Mismatch("a", 5, 1)), seen)
        assertEquals(emptySet<String>(), rb.checking.value)
    }

    /** A write that got no answer and did not land: the reason says the watch did not answer, not that it refused. */
    @Test fun aWriteWithoutAnswerThatDidNotLandSaysSo() = runTest {
        val watch = Watch(byteArrayOf(0x51, 1, 2))
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5, answered = false)
        rb.expect(b, 7)
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(listOf(SettingReasons.NO_WRITE_ANSWER, SettingReasons.NOT_KEPT), seen.map { it.reason })
    }

    @Test fun noAnswerIsTriedAgainAndThenOnlyClearsTheMark() = runTest {
        val watch = Watch(null)
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(1, watch.reads)
        assertEquals("the mark stays while a read is still to come", setOf("a"), rb.checking.value)
        advanceTimeBy(200_000)
        runCurrent()
        assertEquals(SettingReadBack.TRIES, watch.reads)
        assertTrue(seen.isEmpty())
        assertEquals(emptySet<String>(), rb.checking.value)
    }

    /** A busy link (notification texts queued) times the first read out: the later read decides, a match is no warning. */
    @Test fun aReadThatTimedOutIsNoRefusalTheNextReadDecides() = runTest {
        val watch = Watch(null)
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5)
        advanceTimeBy(2_000)
        runCurrent()
        watch.frame = byteArrayOf(0x51, 5, 0)
        advanceTimeBy(200_000)
        runCurrent()
        assertEquals(2, watch.reads)
        assertTrue(seen.isEmpty())
        assertEquals(emptySet<String>(), rb.checking.value)
    }

    @Test fun aValueNotKeptIsStillFoundAfterAReadWithoutAnswer() = runTest {
        val watch = Watch(null)
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5)
        advanceTimeBy(2_000)
        runCurrent()
        watch.frame = byteArrayOf(0x51, 1, 0)
        advanceTimeBy(200_000)
        runCurrent()
        assertEquals(listOf(SettingReadBack.Mismatch("a", 5, 1)), seen)
    }

    /** Only the settings that were written are checked: another value in the same block is not reported. */
    @Test fun aSettingThatWasNotWrittenIsNeverReported() = runTest {
        val watch = Watch(byteArrayOf(0x51, 5, 9))
        val rb = readBack(watch)
        val seen = ArrayList<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        rb.expect(a, 5)
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(seen.isEmpty())
    }
}
