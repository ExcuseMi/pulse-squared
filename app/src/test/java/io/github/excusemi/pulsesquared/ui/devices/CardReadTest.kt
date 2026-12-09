package io.github.excusemi.pulsesquared.ui.devices

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first read after a connection fills the card by itself: battery, then health, "Syncing..." meanwhile. */
class CardReadTest {
    @Test
    fun theCardIsReadWithReadingShownMeanwhile() = runTest {
        val gate = CompletableDeferred<Unit>()
        var stored: Int? = null
        var health = 0
        val before = CardRead.finished.value
        val job = async {
            CardRead.run("c5:93:00:00:00:24", battery = { 83 }, storeBattery = { stored = it }, health = { health++; gate.await() })
        }
        while (health == 0) yield()
        assertEquals(setOf("C5:93:00:00:00:24"), CardRead.reading.value)
        gate.complete(Unit)
        job.await()
        assertEquals(83, stored)
        assertEquals(1, health)
        assertTrue("nothing is reading", CardRead.reading.value.isEmpty())
        assertEquals(before + 1, CardRead.finished.value)
    }

    @Test
    fun aBatteryThatFailsStillReadsHealthAndEndsReading() = runTest {
        var health = 0
        var stored: Int? = null
        CardRead.run("AA:BB:CC:DD:EE:01", battery = { error("no answer") }, storeBattery = { stored = it }, health = { health++; error("busy") })
        assertEquals(null, stored)
        assertEquals(1, health)
        assertTrue(CardRead.reading.value.isEmpty())
    }

    /** It runs from the connection itself, not from a screen: the Application's action runner starts it. */
    @Test
    fun theConnectionStartsTheCardRead() {
        val runner = File("src/main/java/io/github/excusemi/pulsesquared/ui/actions/ActionRunner.kt").readText()
        val ready = runner.substringAfter("private suspend fun runActionsWhenReady").substringBefore("private suspend fun runActionsOnRequest")
        assertTrue("runActionsWhenReady starts CardRead.run", "CardRead.run(" in ready)
    }
}
