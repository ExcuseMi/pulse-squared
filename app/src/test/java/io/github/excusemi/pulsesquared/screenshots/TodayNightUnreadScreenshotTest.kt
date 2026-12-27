package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Today's sleep card when last night is not read yet (still on the watch): its headline is last night, not the older
 * night; once read, last night as before. 360 dp, made-up nights.
 */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class TodayNightUnreadScreenshotTest : ScreenshotTest() {
    private val friday = LocalDate.of(2026, 3, 13)
    private val morning = friday.atTime(8, 44)

    /** A night that ended on the morning of [day]: 5 h 59 asleep, score 71. */
    private fun night(day: LocalDate) = NightRow(day.toString(), score = 71, fellAsleep = day.minusDays(1).atTime(23, 30).toString(),
        wokeUp = day.atTime(5, 49).toString(), totalMin = 359, deepMin = 70, lightMin = 200, remMin = 89, awakeMin = 20, hr = 54, breathing = 14.2f)

    private fun ui(n: NightRow) = TodayUi(steps = 1200, goal = 8000, distanceKm = 0.9f, kcal = 80, activeMin = 6, hrNow = 61, hrRest = 52, hrMin = 49, hrMax = 88,
        battery = 83, lastNight = n)
    private val toNight = { composeRule.onNodeWithTag("today-night").performScrollTo(); Unit }

    private fun card(name: String, n: NightRow) = snap(name, false, before = toNight) { TodayContent(ui(n), today = friday, now = morning, layout = io.github.excusemi.pulsesquared.ui.today.TestLayouts.BIG) }

    private fun nightCardHas(text: String) = composeRule.onAllNodes(hasText(text, substring = true, ignoreCase = true) and hasAnyAncestor(hasTestTag("today-night")), useUnmergedTree = true)
        .fetchSemanticsNodes().isNotEmpty()

    private fun unread(name: String) {
        card(name, night(friday.minusDays(1)))
        assertEquals("headline is last night", true, nightCardHas(str(R.string.today_last_night)))
        assertEquals("says there is no night yet", true, nightCardHas(str(R.string.sleep_night_on_watch)))
        assertEquals("says what to do, in full", true, nightCardHas(str(R.string.sleep_night_open_on_watch)))
        assertEquals("the older night's length is not shown", false, nightCardHas("59"))
    }

    @Test fun unreadEnglish() = unread("today_night_unread_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun unreadDutch() = unread("today_night_unread_nl_360")
    /** The Sleep page in the same state: last night on the watch above the older nights. */
    private fun sleepPage(name: String) = snapBoth(name) {
        io.github.excusemi.pulsesquared.ui.sleep.SleepContent((1..5L).map { night(friday.minusDays(it)) }, today = friday, now = morning)
    }

    /** The same in the afternoon: no night came. */
    private fun sleepNone(name: String) = snapBoth(name) {
        io.github.excusemi.pulsesquared.ui.sleep.SleepContent((1..5L).map { night(friday.minusDays(it)) }, today = friday, now = friday.atTime(15, 0))
    }

    @Test fun sleepNoneEnglish() = sleepNone("sleep_night_none_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun sleepNoneDutch() = sleepNone("sleep_night_none_nl_360")
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun sleepNoneGerman() = sleepNone("sleep_night_none_de_360")

    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun sleepUnreadGerman() = sleepPage("sleep_night_unread_de_360")
    @Test fun sleepUnreadEnglish() = sleepPage("sleep_night_unread_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun sleepUnreadDutch() = sleepPage("sleep_night_unread_nl_360")
    @Test fun readEnglish() = card("today_night_read_en_360", night(friday))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun readDutch() = card("today_night_read_nl_360", night(friday))
}
