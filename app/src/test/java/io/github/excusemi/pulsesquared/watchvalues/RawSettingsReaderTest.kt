package io.github.excusemi.pulsesquared.watchvalues

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSettingsReaderTest {
    private class Fake(val answers: (Int) -> List<String>) : RawRequester {
        val asked = mutableListOf<Int>()
        override suspend fun request(code: Int, timeoutMs: Long): List<String> {
            asked += code
            return answers(code)
        }
    }

    private fun ok(code: Int) = listOf("0x%02X 01 02".format(code))

    @Test
    fun theTableHoldsTheAgreedCodesOnceEach() {
        val expected = listOf(
            0x51, 0x52, 0x41, 0x50, 0x82, 0x4F, 0x4A, 0x38, 0x59,
            0x55, 0x57, 0x40, 0x2A, 0x2E, 0x45, 0x43, 0x13, 0x42, 0x3D, 0x53, 0x18,
        )
        assertEquals(expected, RawSettings.CODES)
        assertEquals(expected.size, RawSettings.CODES.toSet().size)
        assertEquals("0x2A", RawSettings.name(0x2A))
        assertEquals("watch.raw.0x13", RawSettings.variable(0x13))
    }

    @Test
    fun readsEveryCodeOneAfterTheOtherAndKeepsHex() = runBlocking {
        val fake = Fake { ok(it) }
        val reader = RawSettingsReader(clock = { 1000L })
        reader.refresh(fake)

        assertEquals(RawSettings.CODES, fake.asked)
        assertEquals("41 01 02", reader.values()["0x41"])
        assertEquals(RawSettings.CODES.size, reader.values().size)
        assertEquals(1000L, reader.lastReadMillis())
    }

    @Test
    fun aCodeIsReadAtMostOnceInThirtyMinutes() = runBlocking {
        var now = 0L
        val fake = Fake { ok(it) }
        val reader = RawSettingsReader(clock = { now })
        reader.refresh(fake)
        val first = fake.asked.size
        assertTrue(first > 0)
        now = 29 * 60_000L
        reader.refresh(fake)
        assertEquals(first, fake.asked.size)
        now = 30 * 60_000L
        reader.refresh(fake)
        assertEquals(2 * first, fake.asked.size)
    }

    @Test
    fun aCodeThatWasWrittenIsReadAgainAtOnceAndOnlyThatOne() = runBlocking {
        val fake = Fake { ok(it) }
        val reader = RawSettingsReader(clock = { 1000L })
        reader.refresh(fake)
        val first = fake.asked.size
        reader.forget(0x4F)
        assertNull(reader.values()["0x4F"])
        reader.refresh(fake)
        assertEquals(first + 1, fake.asked.size)
        assertEquals(0x4F, fake.asked.last())
        assertEquals("4F 01 02", reader.values()["0x4F"])
    }

    @Test
    fun nothingIsReadWhileTheLifeLogRuns() = runBlocking {
        val fake = Fake { ok(it) }
        val reader = RawSettingsReader(busy = { true })
        reader.refresh(fake)

        assertTrue(fake.asked.isEmpty())
        assertTrue(reader.values().isEmpty())
        assertNull(reader.lastReadMillis())
    }

    @Test
    fun aFailingOrEmptyCodeStaysUnknownAndTheOthersAreStillRead() = runBlocking {
        val fake = Fake { code ->
            when (code) {
                0x52 -> throw IllegalStateException("no link")
                0x41 -> emptyList()
                0x50 -> listOf("0x99 01") // answer to another request
                else -> ok(code)
            }
        }
        val reader = RawSettingsReader()
        reader.refresh(fake)

        assertNull(reader.values()["0x52"])
        assertNull(reader.values()["0x41"])
        assertNull(reader.values()["0x50"])
        assertEquals("51 01 02", reader.values()["0x51"])
        assertEquals(RawSettings.CODES.size - 3, reader.values().size)
    }

    /** Field 0.1.520, the watch's idle link: 17 % of the reads took over 1.5 s; such a value was dropped and not asked again for 30 minutes. */
    @Test
    fun aReadWithoutAnAnswerKeepsItsValueAndIsAskedAgainAtTheNextCall() = runBlocking {
        var now = 0L
        var answers = true
        val fake = Fake { code -> if (code == 0x41 && !answers) emptyList() else ok(code) }
        val reader = RawSettingsReader(clock = { now })
        reader.refresh(fake)
        now = 30 * 60_000L
        answers = false
        reader.refresh(fake)
        assertEquals("the value of before stays", "41 01 02", reader.values()["0x41"])
        now += 1_000
        answers = true
        val before = fake.asked.size
        reader.refresh(fake)
        assertEquals("only that one is asked again", listOf(0x41), fake.asked.drop(before))
        // Twice in a row without an answer: it counts as read and the value is unknown, as a code the watch ignores.
        now += 30 * 60_000L
        answers = false
        reader.refresh(fake)
        now += 1_000
        reader.refresh(fake)
        assertNull(reader.values()["0x41"])
        val asked = fake.asked.size
        now += 1_000
        reader.refresh(fake)
        assertEquals("not asked a third time within the half hour", asked, fake.asked.size)
    }

    /** A read gets 3 s, and one call stays under the 5 s a variable gets: the codes left over are read at the next call. */
    @Test
    fun aCallGivesEachReadTheIdleLinksTimeAndEndsBeforeAVariablesLimit() = runBlocking {
        var now = 0L
        val timeouts = mutableListOf<Long>()
        val slow = object : RawRequester {
            val asked = mutableListOf<Int>()
            override suspend fun request(code: Int, timeoutMs: Long): List<String> {
                asked += code
                timeouts += timeoutMs
                // The idle link: 0.7 s a read; the last one of the call gets no answer in what was left.
                val took = minOf(700L, timeoutMs)
                now += if (asked.size % 6 == 0) timeoutMs else took
                return if (asked.size % 6 == 0) emptyList() else ok(code)
            }
        }
        val reader = RawSettingsReader(clock = { now })
        reader.refresh(slow)
        assertEquals(RawSettingsReader.REPLY_TIMEOUT_MS, timeouts.first())
        assertEquals("1.5 s was the limit before", 3_000L, RawSettingsReader.REPLY_TIMEOUT_MS)
        assertTrue("the call ended at $now ms", now <= RawSettingsReader.BUDGET_MS && RawSettingsReader.BUDGET_MS < 5_000)
        assertEquals("five answered, the sixth was cut short by the call's end", 6, slow.asked.size)
        // The one cut short does not count as read: the next call starts with it.
        val cut = slow.asked.last()
        now += 60_000
        reader.refresh(slow)
        assertEquals(cut, slow.asked[6])
    }

    @Test
    fun noCodeIsReadBareThatTheLibraryRefusesBare() {
        for (code in RawSettings.CODES) {
            val verdict = org.avmedia.gshockapi.casio.CommandTable.check(org.avmedia.gshockapi.ble.GetSetMode.GET, RawSettings.requestFor(code))
            val reason = (verdict as? org.avmedia.gshockapi.casio.Verdict.Reject)?.reason.orEmpty()
            assertFalse("0x%02X: %s".format(code, reason), reason.contains("option"))
        }
        assertEquals(listOf(0x2E, 0x02), RawSettings.requestFor(0x2E).map { it.toInt() })
    }

    @Test
    fun aCodeTheWatchDoesNotHaveIsNotAskedOfThatWatchAgain() = runBlocking {
        var now = 0L
        var key = "w1"
        val fake = Fake { code -> if (code == 0x55) throw RawRequester.NotSupported(code) else ok(code) }
        val reader = RawSettingsReader(clock = { now }, watch = { key })
        reader.refresh(fake)
        assertEquals(1, fake.asked.count { it == 0x55 })
        now = 60 * 60_000L
        reader.refresh(fake)
        assertEquals("not asked again an hour later", 1, fake.asked.count { it == 0x55 })
        assertTrue("the others are", fake.asked.count { it == 0x51 } == 2)
        key = "w2"
        reader.refresh(fake)
        assertEquals("another watch is asked", 2, fake.asked.count { it == 0x55 })
    }

    @Test
    fun theRefusalTextsWithStatus81AreNotSupported() {
        assertTrue(RawWatchRequest.notSupported("watch refused: status 81"))
        assertTrue(RawWatchRequest.notSupported("The watch refused the read (status 81)."))
        assertFalse(RawWatchRequest.notSupported("watch refused: status 0A"))
        assertFalse(RawWatchRequest.notSupported(null))
    }

    @Test
    fun anAnswerThatLandsAfterAWatchChangeIsNotKeptForTheNewWatch() = runBlocking {
        // Review 12-18 slice 13 L16: the watch changes while a request waits.
        var watch = "A"
        val fake = Fake { code -> if (code == RawSettings.CODES.first()) { watch = "B" }; ok(code) }
        val reader = RawSettingsReader(clock = { 1000L }, watch = { watch })
        reader.refresh(fake)
        assertEquals(1, fake.asked.size)
        assertTrue(reader.values().isEmpty())
        // The next refresh reads for B.
        reader.refresh(fake)
        assertEquals("41 01 02", reader.values()["0x41"])
    }
}
