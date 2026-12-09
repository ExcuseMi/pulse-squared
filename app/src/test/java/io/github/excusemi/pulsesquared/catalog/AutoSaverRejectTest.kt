package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.ui.design.SaveState
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A value the read-back found not kept goes back to what the watch has, with the reason next to it. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AutoSaverRejectTest {
    @Test fun aMismatchRevertsToTheWatchsValue() = runTest {
        val saver = AutoSaver(backgroundScope, { _, _ -> WriteOutcome.Done })
        saver.loaded(mapOf("face" to "a"))
        saver.change("face", "b", immediate = true)
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals("b", saver.state.value.shown["face"])
        saver.checking(setOf("face"))
        assertEquals(setOf("face"), saver.state.value.checking)
        saver.rejected("face", "a", "The watch did not accept this")
        saver.checking(emptySet())
        val s = saver.state.value
        assertEquals("a", s.shown["face"])
        assertEquals("a", s.confirmed["face"])
        assertEquals("The watch did not accept this", s.errors["face"])
        assertEquals(SaveState.Failed("The watch did not accept this"), s.save)
        assertEquals(emptySet<String>(), s.checking)
    }

    /** A plugin's write to another setting (or to one this screen did not write) never puts a line on these rows. */
    @Test fun aMismatchOfASettingThisScreenDidNotWriteShowsNoLine() = runTest {
        val saver = AutoSaver(backgroundScope, { _, _ -> WriteOutcome.Done })
        saver.loaded(mapOf("face" to "a", "slot" to "x"))
        saver.rejected("slot", "y", "The watch did not accept this")
        val s = saver.state.value
        assertEquals("y", s.shown["slot"])
        assertEquals(emptyMap<String, String>(), s.errors)
        assertEquals(SaveState.Idle, s.save)
    }

    /** A failure text that is no known reason (a library sentence, an exception) never reaches a row in English. */
    @Test fun aFailureTextThatIsNoKnownReasonShowsTheGeneralOne() = runTest {
        val saver = AutoSaver(backgroundScope, { _, _ -> WriteOutcome.Failed("Something the app has no words for") })
        saver.loaded(mapOf("face" to "a"))
        saver.change("face", "b", immediate = true)
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.WRITE_FAILED, saver.state.value.errors["face"])
    }
}
