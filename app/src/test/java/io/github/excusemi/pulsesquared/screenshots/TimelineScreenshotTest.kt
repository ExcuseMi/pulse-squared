package io.github.excusemi.pulsesquared.screenshots

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrDayPeak
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.ui.today.TimelineCard
import io.github.excusemi.pulsesquared.ui.today.TimelineContent
import io.github.excusemi.pulsesquared.ui.today.TimelineData
import io.github.excusemi.pulsesquared.ui.today.TimelineFilter
import io.github.excusemi.pulsesquared.ui.today.TimelineGroup
import io.github.excusemi.pulsesquared.ui.today.TimelineModel
import io.github.excusemi.pulsesquared.ui.today.TimelineStored
import io.github.excusemi.pulsesquared.ui.today.TodayCards
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayLayout
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningStep
import io.github.excusemi.pulsesquared.wakeup.MorningWhat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

/** The timeline with every kind of moment on a full day (today) and the few of an ordinary day (yesterday), its chips and Today's card. Made-up data. */
@Config(qualifiers = "w412dp-h1700dp-420dpi")
class TimelineScreenshotTest : ScreenshotTest() {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val zone = java.time.ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 11, 24)
    private val yesterday = today.minusDays(1)
    private val now = at(today.atTime(20, 0))
    private val all = TimelineGroup.entries

    private fun at(t: LocalDateTime) = t.atZone(zone).toInstant()
    private fun night(end: LocalDate, asleep: String, woke: String, min: Int) = NightRow(end.toString(), fellAsleep = "${end.minusDays(1)}T$asleep:00", wokeUp = "${end}T$woke:00", totalMin = min)
    private fun event(kind: EventKind, hour: Int, minute: Int, area: String? = null) = Event("$kind$hour", kind, Actor.phone(), at(today.atTime(hour, minute)).toEpochMilli(), zone.id,
        fields = area?.let { mapOf(PhoneEventKinds.AREA to EventField(it)) }.orEmpty())
    private fun morning(date: LocalDate, vararg steps: Triple<Int, Int, MorningWhat>) = Morning(at(date.atTime(7, 0)), steps.map { (h, m, w) -> MorningStep(at(date.atTime(h, m)), w) })

    private val data = TimelineData(
        nights = listOf(night(today, "23:12", "07:03", 442), night(yesterday, "23:40", "06:52", 405)),
        workouts = listOf(WorkoutRow(startMs = at(today.atTime(12, 10)).toEpochMilli(), sport = 1, sportName = "RUNNING", totalSec = 1920, distance = 5.2)),
        days = listOf(DayRow(today.toString(), steps = 9400, stepGoal = 8000, breathingAt = "${today}T19:30:00", breathingSec = 300), DayRow(yesterday.toString(), steps = 4300, stepGoal = 8000)),
        stored = TimelineStored(
            hours = listOf(8 to 1300, 12 to 5200, 17 to 1700, 18 to 1200).map { (h, s) -> HourRow(today.toString(), h, steps = s) } + listOf(8 to 900, 13 to 1900, 17 to 1500).map { (h, s) -> HourRow(yesterday.toString(), h, steps = s) },
            peaks = listOf(HrDayPeak.of(today.toString(), 146, 17 * 60 + 44, 500), HrDayPeak.of(yesterday.toString(), 118, 13 * 60 + 26, 600)),
            spo2 = listOf("${yesterday}T23:50:00" to 97, "${today}T03:00:00" to 94, "${today}T06:40:00" to 96).map { (t, p) -> Spo2Row(t, t.take(10), p) }),
        mornings = listOf(morning(today, Triple(7, 0, MorningWhat.BUZZED), Triple(7, 2, MorningWhat.STOPPED_WATCH), Triple(7, 3, MorningWhat.UP)),
            morning(yesterday, Triple(6, 52, MorningWhat.UP), Triple(7, 0, MorningWhat.UP_BEFORE))),
        events = listOf(event(EventKind.HOME_LEFT, 8, 10), event(EventKind.AREA_ENTERED, 8, 41, "Library"), event(EventKind.AREA_LEFT, 17, 5, "Library"), event(EventKind.HOME_ENTERED, 17, 48)),
    )
    private fun moments(day: LocalDate, on: Set<TimelineGroup>) = TimelineModel.moments(data, listOf(day), on, now, zone)
    private fun days(on: Set<TimelineGroup>) = TimelineModel.dates(data, on, now, zone).let { TimelineModel.days(it, TimelineModel.moments(data, it, on, now, zone)) }
    private val standard = all.filter { it.byDefault }.toSet()

    @Composable
    private fun page(on: Set<TimelineGroup> = all.toSet(), groups: List<TimelineGroup> = all) = TimelineContent(days(on), today, groups = groups, on = on)

    @After fun back() = all.forEach { TimelineFilter.set(context, it, it.byDefault) }

    @Test fun fullLight() = snap("timeline_full", false) { page() }
    @Test fun fullDark() = snap("timeline_full", true) { page() }
    @Test @Config(qualifiers = "de-w360dp-h1900dp-420dpi") fun fullGermanNarrow() = snap("timeline_full_de_360", false) { page() }
    @Test @Config(qualifiers = "nl-w360dp-h2800dp-420dpi", fontScale = 1.5f) fun fullDutchLarge() = snap("timeline_full_nl_large", true) { page() }
    @Test @Config(qualifiers = "de-w360dp-h2800dp-420dpi", fontScale = 1.5f) fun fullGermanLarge() = snap("timeline_full_de_large", false) { page() }
    private val chosen = setOf(TimelineGroup.HEART, TimelineGroup.ALARM, TimelineGroup.PLACES)
    @Test @Config(qualifiers = "w412dp-h900dp-420dpi") fun filteredLight() = snap("timeline_filtered", false) { page(chosen) }
    @Test @Config(qualifiers = "w412dp-h900dp-420dpi") fun filteredDark() = snap("timeline_filtered", true) { page(chosen) }
    @Test @Config(qualifiers = "w412dp-h700dp-420dpi") fun nothingOfTheChoice() = snap("timeline_none_chosen", false) { TimelineContent(emptyList(), today, groups = all, on = setOf(TimelineGroup.PLACES)) }
    @Test @Config(qualifiers = "w412dp-h700dp-420dpi") fun allOffDark() = snap("timeline_all_off", true) { page(emptySet(), all - TimelineGroup.PLACES) }
    @Test @Config(qualifiers = "w412dp-h700dp-420dpi") fun allOff() = snap("timeline_all_off", false) { page(emptySet(), all - TimelineGroup.PLACES) }

    @Composable
    private fun card(day: LocalDate, on: Set<TimelineGroup>, past: Boolean = false) = androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) { TimelineCard(moments(day, on), false, {}, {}, {}, past) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun cardFullLight() = snap("timeline_card_full", false) { card(today, all.toSet()) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun cardOrdinaryLight() = snap("timeline_card_ordinary", false) { card(yesterday, standard, past = true) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun cardOrdinaryDark() = snap("timeline_card_ordinary", true) { card(yesterday, standard, past = true) }
    @Test @Config(qualifiers = "de-w360dp-h480dp-420dpi") fun cardOrdinaryGerman() = snap("timeline_card_ordinary_de_360", false) { card(yesterday, standard, past = true) }

    /** The card in all three sizes, with only the chosen group's newest moment. */
    @Composable
    private fun sizes(on: TimelineGroup) = TodayContent(TodayUi(steps = 9400, moments = moments(today, setOf(on))), today = today, now = today.atTime(20, 0), onLayout = {},
        layout = TodayLayout(listOf(listOf("timeline#3", "steps#3", "distance#3"), listOf("timeline#2", "steps#2"), listOf("timeline")) + TodayCards.ALL.filter { it != "timeline" }.map { listOf(it) }, TodayCards.ALL.toSet() - "timeline"))
    @Test @Config(qualifiers = "w412dp-h700dp-420dpi") fun sizesHeart() = snap("timeline_sizes_heart", false) { sizes(TimelineGroup.HEART) }
    @Test @Config(qualifiers = "de-w360dp-h700dp-420dpi") fun sizesActivityGerman() = snap("timeline_sizes_activity_de_360", true) { sizes(TimelineGroup.ACTIVITY) }
    @Test @Config(qualifiers = "w412dp-h700dp-420dpi") fun sizesPlaces() = snap("timeline_sizes_places", false) { sizes(TimelineGroup.PLACES) }

    @Test fun chipsHideAndShowAndTheChoiceIsKept() {
        composeRule.setContent {
            val on = TimelineFilter.on.collectAsState().value
            TimelineContent(days(on), today, groups = all, on = on, onGroup = { g, show -> TimelineFilter.set(context, g, show) })
        }
        fun count(tag: String) = composeRule.onAllNodesWithTag("moment:$tag").fetchSemanticsNodes().size
        assertEquals("places start off", 0, count("place_left"))
        composeRule.onNodeWithTag("timeline-group:places").performScrollTo().performClick()
        composeRule.onNodeWithTag("timeline-group:places").assertIsSelected()
        assertEquals(2, count("place_left"))
        composeRule.onNodeWithTag("timeline-group:sleep").performClick()
        assertEquals(0, count("woke"))
        TimelineFilter.load(context)
        assertEquals(all.toSet() - TimelineGroup.SLEEP, TimelineFilter.on.value)
        all.drop(1).forEach { composeRule.onNodeWithTag("timeline-group:${it.name.lowercase()}").performClick() }
        composeRule.onNodeWithText(context.getString(R.string.timeline_all_off)).assertExists()
    }
}
