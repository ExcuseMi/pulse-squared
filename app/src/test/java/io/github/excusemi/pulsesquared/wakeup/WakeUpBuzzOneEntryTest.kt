package io.github.excusemi.pulsesquared.wakeup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** One wake-up is one entry on the watch: the buzzes repeat one id, and the entry is deleted when the buzzing ends. */
@OptIn(ExperimentalCoroutinesApi::class)
class WakeUpBuzzOneEntryTest {
    @Test fun aStoppedAlarmDeletesItsEntryOnce() = runTest {
        var sent = 0; var finished = 0
        val buzz = WatchWakeUpBuzz(sendIfConnected = { sent++ }, finish = { finished++ })
        val job = launch { buzz.rising() }
        advanceTimeBy(120_000)
        job.cancel(); job.join()
        assertTrue("it buzzed several times", sent > 5)
        assertEquals("the entry is deleted once, when the alarm stops", 1, finished)
    }

    @Test fun aShortPatternDeletesItsEntryAtTheEnd() = runTest {
        var sent = 0; var finished = 0
        WatchWakeUpBuzz(sendIfConnected = { sent++ }, finish = { finished++ }).times(3)
        assertEquals(3, sent)
        assertEquals(1, finished)
    }

    @Test fun everyBuzzOfAWakeUpUsesOneFixedIdAndNeverTheResendList() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WatchWakeUpBuzz.kt").readText()
        val using = src.substringAfter("fun using(")
        assertTrue("one id per watch for the whole wake-up", "ids.getOrPut(address)" in using)
        assertTrue("sent straight, not through the kept list", "hub.buzzWatch(" in using && "showNotification" !in using)
        assertTrue("deleted at the end", "hub.deleteBuzz(" in using)
    }
}
