package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.avmedia.gshockapi.io.TideStationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tide page shows a text per kind of error, never an exception's or the parser's English (review 12-18 slice 13 L1). */
@RunWith(RobolectricTestRunner::class)
class TideFailTextTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val station = "name Oostende\nlat 51.2\nlon 2.9\nutc 1\nM2 182 4\nS2 50 30\nK1 10 20\nO1 10 30"

    /** Each parser error, by its line, with what the dialog should say. */
    private val cases = listOf(
        "name X\nlat north" to "Line 2: the latitude is not a number.",
        "lon x" to "Line 1: the longitude is not a number.",
        "utc x" to "Line 1: the UTC offset is not a number.",
        "z0 x" to "Line 1: z0 is not a number.",
        "# note\n\nM2 x" to "Line 3: expected a constituent, its amplitude (cm) and its phase lag (degrees).",
        "M2 3000 4" to "Line 1: the amplitude of M2 is not between 0 and 2000 cm.",
        "M2 1 4\nM2 1 4" to "Line 2: M2 is there twice.",
        "lat 1" to "The name line is missing.",
        "name X" to "The lat line is missing.",
        "name X\nlat 1" to "The lon line is missing.",
        "name X\nlat 1\nlon 1" to "The utc line is missing (hours east of UTC).",
        "name X\nlat 95\nlon 1\nutc 1" to "The latitude or longitude is out of range.",
        "name X\nlat 1\nlon 1\nutc 20" to "The UTC offset is out of range.",
        "name X\nlat 1\nlon 1\nutc 1\nM2 1 1" to "M2, S2, K1 and O1 are needed, each with an amplitude above 0.",
    )

    private fun error(text: String) = TideStationParser.parse(text) as TideStationParser.Result.Error

    @Test fun everyParserErrorHasItsOwnText() {
        cases.forEach { (text, want) -> assertEquals(text, want, TideFailText.parse(context, error(text))) }
        assertTrue(TideStationParser.parse(station) is TideStationParser.Result.Ok)
    }

    @Test @Config(qualifiers = "nl") fun dutchKeepsTheLineNumber() {
        assertEquals("Regel 3: verwacht een getijcomponent, de amplitude (cm) en de faseverschuiving (graden).", TideFailText.parse(context, error("# note\n\nM2 x")))
        assertEquals("Regel 2: M2 staat er twee keer.", TideFailText.parse(context, error("M2 1 4\nM2 1 4")))
        cases.forEach { (text, english) ->
            val shown = TideFailText.parse(context, error(text))
            assertFalse(shown, shown == english || shown == error(text).message)
        }
    }

    @Test fun anUnknownParserTextStillNamesItsLine() {
        assertEquals("Line 7: this line is not understood.", TideFailText.parse(context, TideStationParser.Result.Error("Line 7: something new.")))
        assertEquals("Check the values.", TideFailText.parse(context, TideStationParser.Result.Error("Something new.")))
    }

    @Test fun exceptionsBecomeAKindOfError() {
        val timeout = java.util.concurrent.TimeoutException("reply 0x2E after 5000 ms")
        assertEquals(TideFailText.Kind.TIMEOUT, TideFailText.kind(timeout))
        assertEquals(TideFailText.Kind.PERMISSION, TideFailText.kind(SecurityException("Need BLUETOOTH_CONNECT")))
        assertEquals(TideFailText.Kind.OTHER, TideFailText.kind(IllegalStateException("index 3 out of bounds")))
        assertEquals("the watch did not answer in time.", TideFailText.reason(context, timeout, "a test"))
        val other = TideFailText.reason(context, IllegalStateException("index 3 out of bounds"), "a test")
        assertEquals("an error in the app. The App log has the details.", other)
        assertFalse(other.contains("IllegalState") || other.contains("index 3"))
    }

    @Test @Config(qualifiers = "nl") fun exceptionsInDutch() {
        assertEquals("het horloge antwoordde niet op tijd.", TideFailText.reason(context, java.util.concurrent.TimeoutException("x"), "a test"))
        assertEquals("de app mag Bluetooth niet gebruiken.", TideFailText.reason(context, SecurityException("x"), "a test"))
    }

    private class NoAnswer : IllegalStateException("no answer to 0x2E")

    @Test fun noAnswerAndTheirCauses() {
        assertEquals(TideFailText.Kind.NO_ANSWER, TideFailText.kind(io.github.excusemi.pulsesquared.session.ScreenWatch.NotShown("AA:BB")))
        assertEquals(TideFailText.Kind.NO_ANSWER, TideFailText.kind(NoAnswer()))
        assertEquals(TideFailText.Kind.TIMEOUT, TideFailText.kind(IllegalStateException("waiting", java.util.concurrent.TimeoutException("x"))))
        assertEquals("the watch did not answer.", TideFailText.reason(context, io.github.excusemi.pulsesquared.session.ScreenWatch.NotShown("AA:BB"), "test"))
    }
}
