package io.github.excusemi.pulsesquared.providers.builtin.health

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The words of the health signals, English and Dutch. */
@RunWith(RobolectricTestRunner::class)
class HealthWordsTest {
    private val day = LocalDate.of(2026, 12, 2)
    private fun words() = ResHealthWords(ApplicationProvider.getApplicationContext<Context>().resources)

    @Test fun english() {
        val w = words()
        assertEquals("Resting heart rate higher than usual", w.title(HealthSignal.RhrHigh(day, 74, 61)))
        assertEquals("74 bpm today, usually about 61 bpm.", w.text(HealthSignal.RhrHigh(day, 74, 61)))
        assertEquals("10,250 steps today, your goal is 10,000.", w.text(HealthSignal.StepGoal(day, 10_250, 10_000)))
    }

    @Config(qualifiers = "nl")
    @Test fun dutch() {
        val w = words()
        assertEquals("Tijd om te bewegen", w.title(HealthSignal.Still(0, 1, 0, "x")))
        assertEquals("10.250 stappen vandaag, je doel is 10.000.", w.text(HealthSignal.StepGoal(day, 10_250, 10_000)))
    }
}
