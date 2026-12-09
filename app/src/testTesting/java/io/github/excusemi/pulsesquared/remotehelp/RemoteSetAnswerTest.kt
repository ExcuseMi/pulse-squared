package io.github.excusemi.pulsesquared.remotehelp

import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.ui.watchhealth.logWord
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.WristSettingsLog
import org.avmedia.gshockapi.io.SafeSettingWrite
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A remote set says how the write ended on the watch, and a refused write is never answered ok. */
class RemoteSetAnswerTest {
    private val refused = SettingWriteResult.Failed(SafeSettingWrite.REFUSED)

    @Test fun aConfirmedWriteSaysConfirmed() {
        val d = RemoteRun.setAnswer("breathing_minutes", 4, WriteOutcome.Done, SettingWriteResult.Done)
        assertTrue(d.ok)
        assertEquals("breathing_minutes = 4 confirmed", d.summary)
    }

    @Test fun aWriteWithoutResultSaysNotConfirmed() {
        val d = RemoteRun.setAnswer("breathing_minutes", 4, WriteOutcome.Done, SettingWriteResult.Unconfirmed)
        assertTrue(d.ok)
        assertTrue(d.summary, d.summary.contains("not confirmed"))
    }

    @Test fun aRefusedWriteIsNotOk() {
        val d = RemoteRun.setAnswer("breathing_minutes", 4, WriteOutcome.Failed(refused.message), refused)
        assertFalse(d.ok)
        assertEquals("breathing_minutes = 4 refused by the watch: ${SettingReasons.LIB_REFUSED}", d.summary)
    }

    @Test fun aWriteDuringTheQuietNightSaysHeldNotConfirmed() {
        val d = RemoteRun.heldAnswer("watch_modes", "00,01", "the night window")
        assertEquals("watch_modes = 00,01 held for the quiet night, written after the night is read (the night window)", d.summary)
        assertFalse(d.summary.contains("confirmed"))
    }

    @Test fun aQueuedWriteSaysQueued() {
        val d = RemoteRun.setAnswer("breathing_minutes", 4, WriteOutcome.Waiting, null)
        assertEquals("breathing_minutes = 4 queued: waits for the watch", d.summary)
    }

    @Test fun theLogLineOfARefusedWriteSaysRefused() {
        assertEquals("refused", refused.logWord())
        assertEquals("written", SettingWriteResult.Unconfirmed.logWord())
        assertTrue(WristSettingsLog.line("wrist_side", "left", refused).startsWith("Settings: wrist_side = left refused: "))
        assertEquals(
            "Settings: wrist_side = left written: Done",
            WristSettingsLog.line("wrist_side", "left", SettingWriteResult.Done),
        )
    }
}
