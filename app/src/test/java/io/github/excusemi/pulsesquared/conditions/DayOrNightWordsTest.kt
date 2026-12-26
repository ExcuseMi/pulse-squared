package io.github.excusemi.pulsesquared.conditions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.routines.CaseNames
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The sun's condition is "Day or night (sun)" with Day and Night, in English and Dutch; a case title reads "Je slaapt, nacht". */
@RunWith(RobolectricTestRunner::class)
class DayOrNightWordsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun s(id: Int) = context.getString(id)

    @Test fun english() {
        assertEquals(listOf("Day or night (sun)", "day or night (sun)", "Day", "Night", "it is night", "it is day", "At night (sun down)", "By day (sun up)"),
            listOf(R.string.when_e_dark, R.string.when_k_dark, R.string.when_dark_day, R.string.when_dark_night, R.string.when_c_dark,
                R.string.when_c_not_dark, R.string.when_s_dark, R.string.when_s_not_dark).map(::s))
        assertEquals("Alarm of 10:00 skipped: you were up at 08:11", context.getString(R.string.wakeup_skip_line, "10:00", "08:11"))
        assertEquals("Alarm of 10:00 back on: asleep again at 09:07", context.getString(R.string.wakeup_back_on_line, "10:00", "09:07"))
        assertEquals("Also when you're already up", s(R.string.wakeup_also_when_up))
    }

    @Test @Config(qualifiers = "nl") fun dutch() {
        assertEquals(listOf("Dag of nacht (zon)", "dag of nacht (zon)", "Dag", "Nacht", "het donker is", "het licht is", "'s Nachts (zon onder)", "Overdag (zon op)"),
            listOf(R.string.when_e_dark, R.string.when_k_dark, R.string.when_dark_day, R.string.when_dark_night, R.string.when_c_dark,
                R.string.when_c_not_dark, R.string.when_s_dark, R.string.when_s_not_dark).map(::s))
        assertEquals("Je slaapt of rust, nacht", CaseNames.name(listOf(listOf(s(R.string.when_n_asleep), s(R.string.when_n_dark))), s(R.string.when_or_join)) { f, n -> "$f en nog $n" })
        assertEquals("Ook als je al op bent", s(R.string.wakeup_also_when_up))
        assertEquals("Wekker van 10:00 overgeslagen: je was op om 08:11", context.getString(R.string.wakeup_skip_line, "10:00", "08:11"))
    }
}
