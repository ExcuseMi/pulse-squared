package io.github.excusemi.pulsesquared.catalog

import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.ui.design.SaveState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoSaverTest {
    private val written = mutableListOf<Pair<String, Any>>()

    @Test
    fun aChangeMakesOneWriteWithoutAButton() = runTest {
        val saver = AutoSaver(backgroundScope, { id, v -> written += id to v; WriteOutcome.Done })
        saver.loaded(mapOf("auto_light" to false))
        saver.change("auto_light", true, immediate = true)
        assertEquals(SaveState.Saving, saver.state.value.save)
        runCurrent()
        assertEquals(listOf("auto_light" to true), written)
        assertEquals(true, saver.state.value.confirmed["auto_light"])
        assertEquals(SaveState.Saved, saver.state.value.save)
        advanceTimeBy(AutoSaver.SAVED_SHOWN_MS + 1)
        assertEquals(SaveState.Idle, saver.state.value.save)
    }

    @Test
    fun rapidChangesMakeOneWrite() = runTest {
        val saver = AutoSaver(backgroundScope, { id, v -> written += id to v; WriteOutcome.Done })
        for (v in 1000..1010) {
            saver.change("step_goal", v, immediate = false)
            advanceTimeBy(100)
        }
        assertEquals("nothing while the slider moves", emptyList<Pair<String, Any>>(), written)
        assertEquals(1010, saver.state.value.shown["step_goal"])
        advanceTimeBy(10_000); runCurrent()
        assertEquals(listOf("step_goal" to 1010), written)
    }

    @Test
    fun togglesDuringAWriteBecomeOneMoreWriteOfTheLastValue() = runTest {
        val saver = AutoSaver(backgroundScope, { id, v -> delay(1000); written += id to v; WriteOutcome.Done })
        saver.change("auto_light", true, immediate = true)
        runCurrent()
        repeat(5) { i -> saver.change("auto_light", i % 2 == 0, immediate = true); runCurrent() }
        advanceTimeBy(10_000); runCurrent()
        assertEquals(listOf("auto_light" to true, "auto_light" to true), written)
    }

    @Test
    fun aFailureRevertsAndKeepsTheReason() = runTest {
        val saver = AutoSaver(backgroundScope, { _, _ -> WriteOutcome.Failed("The watch did not answer. Nothing was changed.") })
        saver.loaded(mapOf("length_unit" to "km"))
        saver.change("length_unit", "miles", immediate = true)
        assertEquals("miles", saver.state.value.shown["length_unit"])
        runCurrent()
        val s = saver.state.value
        assertEquals("km", s.shown["length_unit"])
        assertEquals("The watch did not answer. Nothing was changed.", s.errors["length_unit"])
        assertTrue(s.save is SaveState.Failed)
    }

    @Test
    fun aThrowingWriteIsAFailureNotACrash() = runTest {
        val saver = AutoSaver(backgroundScope, { _, _ -> error("link lost") })
        saver.loaded(mapOf("x" to 1))
        saver.change("x", 2, immediate = true)
        runCurrent()
        assertEquals(1, saver.state.value.shown["x"])
        // The exception text goes to no row: the row gets the plain reason in the app's language.
        assertEquals(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.WRITE_FAILED, saver.state.value.errors["x"])
    }

    @Test
    fun aChangeThatWaitsStaysShownWithItsMarkAndCancelPutsTheWatchsValueBack() = runTest {
        val saver = AutoSaver(backgroundScope, { _, _ -> WriteOutcome.Waiting })
        saver.loaded(mapOf("auto_light" to false))
        saver.change("auto_light", true, immediate = true)
        runCurrent()
        assertEquals(true, saver.state.value.shown["auto_light"])
        assertEquals(setOf("auto_light"), saver.state.value.waiting)
        assertEquals(SaveState.Idle, saver.state.value.save)
        // A read meanwhile does not hide the waiting value.
        saver.loaded(mapOf("auto_light" to false))
        assertEquals(true, saver.state.value.shown["auto_light"])
        saver.cancel("auto_light")
        assertEquals(false, saver.state.value.shown["auto_light"])
        assertEquals(emptySet<String>(), saver.state.value.waiting)
    }
}
