package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.history.BreathingShown
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.HeartCard
import io.github.excusemi.pulsesquared.ui.today.HeartRange
import io.github.excusemi.pulsesquared.ui.today.TimelineContent
import io.github.excusemi.pulsesquared.ui.today.TimelineModel
import io.github.excusemi.pulsesquared.ui.today.TodayAlarm
import io.github.excusemi.pulsesquared.ui.today.TodayCards
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.StoredLayout
import io.github.excusemi.pulsesquared.ui.today.Spo2Shown
import io.github.excusemi.pulsesquared.ui.today.TideNext
import io.github.excusemi.pulsesquared.ui.today.TodayLayout
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** Today's small cards, heart rate card and timeline, the timeline page, the edit mode and the recovery ring (made-up data). */
@Config(qualifiers = "w412dp-h2000dp-420dpi")
class TodayCardsScreenshotTest : ScreenshotTest() {
    private val today = DemoMonth.TODAY
    private val now = DemoMonth.NOW
    // One zone for the whole page, the phone's own, as the app has it.
    private val zone = java.time.ZoneId.systemDefault()
    private val instant = DemoMonth.HERE
    // Each day with its goal and exactly the steps of its hours, as the watch sends them.
    private val hourSum = DemoMonth.hours.groupBy { it.date }.mapValues { (_, h) -> h.sumOf { it.steps ?: 0 } }
    private val days = DemoMonth.days.map { it.copy(stepGoal = 6500, steps = hourSum[it.date] ?: it.steps, cardioFeedback = it.cardioRatio?.let { 3 }, cardioStrain = it.cardioRatio?.let { r -> (r * 400).toInt() }, cardioTolerance = it.cardioRatio?.let { 400 }) }
    private val nights = DemoMonth.nights
    private val workouts: List<WorkoutRow> = DemoMonth.workoutsHere().let { l ->
        l + l.first().copy(startMs = today.atTime(17, 52).atZone(zone).toInstant().toEpochMilli())
    }
    private val slots = DemoMonth.slots
    private val ranges = DemoMonth.days.associate { d -> d.date to HrDayRange(d.date, (d.hrRest ?: 55) - 4, d.hrMax ?: 140, 70.0) }
    private val moments = TimelineModel.today(today, nights, workouts, days, DemoMonth.hours, instant, zone)
    private val ui = days.first().let { d ->
        TodayUi(steps = d.steps, goal = 6500, distanceKm = d.distanceM!! / 1000f, kcal = d.kcal, activeMin = d.activeMin, hrNow = slots.last().bpm,
            hrNowAtMs = instant.toEpochMilli() - 4 * 60_000, hrRest = d.hrRest, hrMin = slots.minOf { it.bpm }, hrMax = slots.maxOf { it.bpm }, slots = slots,
            lastNight = nights.first(), lastWorkout = workouts.last(), days = days, hours = DemoMonth.hours, moments = moments, hrRanges = ranges, nights = nights, spo2 = Spo2Shown(97, today.atTime(3, 12)),
            breathing = BreathingShown(today.minusDays(2).atTime(21, 5), 300, 120, 90, 60),
            dayline = io.github.excusemi.pulsesquared.ui.today.DayTimelineModel.of(today, now, emptyList(), null, DemoMonth.hours, slots, emptyList(), emptyList()))
    }
    private val battery = BatteryNow("w", 83, instant.toEpochMilli(), steps = true)
    private val alarm = TodayAlarm(today.plusDays(1).atTime(6, 45).atZone(zone), today = today)

    private val extremes = listOf(io.github.excusemi.pulsesquared.tide.Extreme(instant.epochSecond - 9_000, 0.6, false), io.github.excusemi.pulsesquared.tide.Extreme(instant.epochSecond + 12_000, 4.1, true))

    @Composable
    private fun content(ui: TodayUi = this.ui, layout: StoredLayout? = null, editing: Boolean = false, hr: String? = null, cannotGive: (String) -> Boolean = { false }, alarm: TodayAlarm? = this.alarm) =
        TodayContent(ui, today = today, now = now, alarm = alarm, layout = layout, onLayout = {}, editing = editing, hrMeasurement = hr, battery = battery, cannotGive = cannotGive,
            readinessOn = true, readiness = { ReadinessLoad.Done(null) },
            tide = { io.github.excusemi.pulsesquared.ui.tide.TideTodayContent(extremes, zone.rules.getOffset(instant).totalSeconds, "Exampleport") }, tideNext = { TideNext("23:00", true, "4.1 m") })

    private val able = TodayCards.ALL.filter { it !in TodayCards.FULL_ONLY }
    /** Every card that can be small, [n] in a row. */
    private fun inRowsOf(n: Int) = TodayLayout(able.chunked(n) + TodayCards.FULL_ONLY.map { listOf(it) }, TodayCards.FULL_ONLY)

    @Test fun pageLight() = snap("today_cards_page", false) { content() }
    @Test fun pageDark() = snap("today_cards_page", true) { content() }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi", fontScale = 1.3f) fun pageGermanLarge() = snap("today_cards_page_de_large", false) { content() }
    @Test @Config(qualifiers = "nl-w360dp-h2000dp-420dpi") fun pageDutchNarrow() = snap("today_cards_page_nl_360", true) { content() }
    @Test @Config(qualifiers = "w412dp-h5200dp-420dpi") fun bigLight() = snap("today_cards_big", false) { content(layout = inRowsOf(1)) }
    @Test @Config(qualifiers = "de-w360dp-h5200dp-420dpi") fun bigGermanDark() = snap("today_cards_big_de", true) { content(layout = inRowsOf(1)) }
    @Test fun halfLight() = snap("today_cards_half", false) { content(layout = inRowsOf(2)) }
    @Test @Config(qualifiers = "de-w360dp-h2000dp-420dpi") fun halfGermanDark() = snap("today_cards_half_de", true) { content(layout = inRowsOf(2)) }
    @Test fun smallLight() = snap("today_cards_small", false) { content(layout = inRowsOf(3)) }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi") fun smallGermanDark() = snap("today_cards_small_de", true) { content(layout = inRowsOf(3)) }
    // The header's alarm shows only its icon where its time has no room.
    @Test @Config(qualifiers = "w320dp-h3800dp-420dpi", fontScale = 2f) fun smallLargest() = snap("today_cards_small_largest", false, allowCut = setOf("Alarm 6:45 AM")) { content(layout = inRowsOf(3)) }

    /** The recovery alone, of two and of three. */
    private val sizes = TodayLayout(listOf(listOf("recovery"), listOf("night", "workout"), listOf("heart", "steps", "timeline")) + TodayCards.ALL.filter { it !in setOf("recovery", "night", "workout", "heart", "steps", "timeline") }.map { listOf(it) },
        TodayCards.ALL.toSet() - setOf("recovery", "night", "workout", "heart", "steps", "timeline"))
    private fun carry(id: String, x: androidx.compose.ui.unit.Dp, over: String, y: Float) = {
        fun box(i: String) = composeRule.onNodeWithTag("today-card:$i").getUnclippedBoundsInRoot()
        val from = box(id)
        val to = box(over)
        with(composeRule.density) {
            composeRule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(from.left.toPx() + 60f, from.top.toPx() + 60f)); advanceEventTime(700); move() }
            composeRule.onRoot().performTouchInput { repeat(6) { moveTo(androidx.compose.ui.geometry.Offset(x.toPx() + 6f - it, (to.top + (to.bottom - to.top) * y).toPx())) } }
        }
        composeRule.waitForIdle()
    }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun dragBetweenLight() = snap("today_drag_between", false, before = carry("cardio", 200.dp, "distance", 1.05f)) { content() }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun dragBetweenDark() = snap("today_drag_between", true, before = carry("cardio", 200.dp, "distance", 1.05f)) { content() }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun dragBesideLight() = snap("today_drag_beside", false, before = carry("heart", 330.dp, "night", 0.5f)) { content(layout = sizes) }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun dragBesideDark() = snap("today_drag_beside", true, before = carry("heart", 330.dp, "night", 0.5f)) { content(layout = sizes) }
    /** A large font: the row's cards lie under each other, and so does the free place. */
    @Test @Config(qualifiers = "w320dp-h915dp-420dpi", fontScale = 2f) fun dragStackedLarge() = snap("today_drag_stacked", false, before = carry("oxygen", 200.dp, "resting", 0.3f)) {
        content(alarm = null, layout = TodayLayout(listOf(listOf("oxygen"), listOf("distance", "resting")) + TodayCards.ALL.filter { it !in setOf("oxygen", "distance", "resting") }.map { listOf(it) },
            TodayCards.ALL.toSet() - setOf("oxygen", "distance", "resting")))
    }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun dragSwap() = snap("today_drag_swap", true, before = carry("night", 200.dp, "distance", 0.5f)) { content() }

    /** Heart rate in activities only: a workout and the night, the rest of the day empty with its reason. */
    private val sparse = ui.copy(slots = slots.filter { it.time.hour < 7 || (it.time.hour == 17 && it.time.minute > 20) })
    @Test fun sparseLight() = snap("today_cards_sparse", false) { content(sparse, hr = "activities") }
    @Test fun sparseDark() = snap("today_cards_sparse", true) { content(sparse, hr = "activities") }
    @Test fun noHeartRate() = snap("today_cards_no_heart", false) { content(ui.copy(slots = emptyList(), hrNow = null, hrNowAtMs = null, hrRest = null, hrMin = null, hrMax = null, dayline = null), hr = "activities") }

    /** Nothing but steps: a quiet dash on the cards, never 0. */
    private val nothing = TodayUi(steps = 120, days = days.drop(1).take(1).map { it.copy(cardioFeedback = null, cardioRatio = null) })
    @Test fun noValuesSmall() = snap("today_cards_empty", false) { TodayContent(nothing, today = today, now = now, layout = inRowsOf(3), onLayout = {}) }
    @Test @Config(qualifiers = "w412dp-h3200dp-420dpi") fun noValuesBig() = snap("today_cards_empty_big", false) { TodayContent(nothing, today = today, now = now, layout = inRowsOf(1), onLayout = {}) }

    @Composable
    private fun heart(range: HeartRange) = HeartCard(ui, { null }, {}, today = today, now = now, nowMs = instant.toEpochMilli(), onOpen = {}, initial = range)
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun heartWeek() = snap("today_heart_week", false) { heart(HeartRange.WEEK) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun heartMonth() = snap("today_heart_month", true) { heart(HeartRange.MONTH) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun heartYear() = snap("today_heart_year", false) { heart(HeartRange.YEAR) }

    private val page = TimelineModel.of(nights, workouts, instant, zone).let { base ->
        val all = base + TimelineModel.goals(days, DemoMonth.hours, instant, zone)
        TimelineModel.days(TimelineModel.dates(all, days).take(5), all)
    }
    @Test fun timelineLight() = snap("today_timeline", false) { TimelineContent(page, today, more = true) }
    @Test fun timelineDark() = snap("today_timeline", true) { TimelineContent(page, today, more = true) }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi", fontScale = 1.3f) fun timelineGermanLarge() = snap("today_timeline_de_large", false) { TimelineContent(page, today, more = true) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun timelineEmpty() = snap("today_timeline_empty", false) { TimelineContent(emptyList(), today) }

    @Test fun editLight() = snap("today_cards_edit", false) { content(editing = true) }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi", fontScale = 1.3f) fun editGermanLarge() = snap("today_cards_edit_de_large", true) { content(editing = true) }

    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun recoveryLight() = snap("today_recovery_ring", false) { SleepContent(nights, today) }
    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun recoveryDark() = snap("today_recovery_ring", true) { SleepContent(nights, today) }

    /** The ring of every verdict, with its word whole, large and as a small mark. */
    @androidx.compose.runtime.Composable
    private fun rings() = androidx.compose.foundation.layout.Column {
        listOf(1 to 20, 2 to 40, 3 to 64, 4 to 90, 5 to 16, 6 to 100).chunked(2).forEach { two ->
            androidx.compose.foundation.layout.Row {
                two.forEach { (status, level) ->
                    val step = io.github.excusemi.pulsesquared.ui.sleep.RecoverySteps.of(status, level)!!
                    val word = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.status(status)!!)
                    io.github.excusemi.pulsesquared.ui.sleep.RecoveryRing(step, 124.dp, androidx.compose.ui.Modifier.padding(8.dp), word)
                    io.github.excusemi.pulsesquared.ui.sleep.RecoveryRing(step, 24.dp)
                }
            }
        }
    }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun ringsLight() = snap("recovery_rings", false) { rings() }
    @Test @Config(qualifiers = "de-w412dp-h480dp-420dpi", fontScale = 2f) fun ringsGermanLarge() = snap("recovery_rings_de_large", true) { rings() }
    @Test @Config(qualifiers = "de-w360dp-h1400dp-420dpi") fun recoveryGermanNarrow() = snap("today_recovery_ring_de_360", false) { SleepContent(nights, today) }

    @Test fun eachSmallCardOpensItsPage() {
        val opened = mutableListOf<String>()
        composeRule.setContent {
            TodayContent(ui, today = today, now = now, layout = inRowsOf(3), onLayout = {}, readinessOn = true, battery = battery, alarm = alarm, tide = {}, tideNext = { null },
                onOpenDetail = { opened += it.name }, onOpenDay = { opened += "day $it" }, onOpenSleep = { opened += "sleep" }, onOpenBattery = { opened += "battery" }, onOpenAlarms = { opened += "alarms" },
                onOpenTimeline = { opened += "timeline" }, onOpenActivities = { opened += "workouts" }, onOpenTide = { opened += "tide" })
        }
        val want = mapOf("steps" to Measure.STEPS.name, "distance" to Measure.DISTANCE.name, "energy" to Measure.ENERGY.name, "active" to Measure.ACTIVITY.name, "night" to "sleep", "recovery" to "sleep",
            "cardio" to Measure.CARDIO.name, "heart" to Measure.HEART.name, "timeline" to "timeline", "breathing" to "day ${ui.breathing!!.at.toLocalDate()}", "workout" to "workouts", "tide" to "tide", "resting" to Measure.HEART.name,
            "hrv" to "sleep", "oxygen" to Measure.HEART.name, "battery" to "battery", "streak" to Measure.STEPS.name, "alarm" to "alarms", "readiness" to "sleep", "breathing_rate" to Measure.NIGHT_BREATHING.name)
        assertEquals(able.toSet(), want.keys)
        able.forEach { composeRule.onNodeWithTag("small-card:$it").performScrollTo().performClick() }
        assertEquals(able.map { want[it] }, opened.toList())
    }

    @Test fun theTimelineOpensItsPageItsNightsAndItsWorkouts() {
        val opened = mutableListOf<String>()
        composeRule.setContent {
            TodayContent(ui, today = today, now = now, onLayout = {}, onOpenTimeline = { opened += "timeline" }, onOpenNight = { opened += "night $it" }, onOpenWorkout = { opened += "workout ${it.sport}" })
        }
        composeRule.onNodeWithText(str(R.string.timeline_see_all)).performScrollTo().performClick()
        composeRule.onNodeWithTag("moment:woke").performScrollTo().performClick()
        composeRule.onNodeWithTag("moment:workout").performScrollTo().performClick()
        assertEquals(listOf("timeline", "night ${nights.first().date}", "workout ${workouts.last().sport}"), opened.toList())
    }

    @Test fun aWorkoutHasOneStartTimeOnThePage() {
        val was = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
            val here = java.time.ZoneId.systemDefault()
            // 22:52 UTC is 5:52 PM there.
            val w = workouts.last().copy(startMs = java.time.Instant.parse("2026-11-30T22:52:00Z").toEpochMilli())
            val m = TimelineModel.today(today, emptyList(), listOf(w), emptyList(), emptyList(), now.atZone(here).toInstant(), here)
            composeRule.setContent { TodayContent(ui.copy(lastWorkout = w, moments = m), today = today, now = now, onLayout = {}) }
            fun shows(card: String) = composeRule.onAllNodes(hasText("5:52 PM", substring = true) and (hasTestTag(card) or hasAnyAncestor(hasTestTag(card))), useUnmergedTree = true).fetchSemanticsNodes().size
            assertEquals("timeline", 1, shows("moment:workout"))
            assertEquals("last workout", 1, shows("today-workout"))
        } finally {
            java.util.TimeZone.setDefault(was)
        }
    }

    @Test fun aValueTheWatchCannotGiveIsNotThere() {
        composeRule.setContent { content(layout = inRowsOf(3), cannotGive = { it == "blood_oxygen" }) }
        assertEquals(0, composeRule.onAllNodesWithTag("small-card:oxygen").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("small-card:heart").assertIsDisplayed()
    }

    @Test fun aSubjectShowsOnce() {
        // The cardio load is a row of the heart rate card only while it has no card of its own.
        val layout = androidx.compose.runtime.mutableStateOf<TodayLayout?>(null)
        composeRule.setContent { content(layout = layout.value) }
        assertEquals(0, composeRule.onAllNodesWithTag("today-cardio", useUnmergedTree = true).fetchSemanticsNodes().size)
        layout.value = TodayLayout(TodayCards.ALL.map { listOf(it) }, setOf("cardio"))
        composeRule.waitForIdle()
        assertEquals(1, composeRule.onAllNodesWithTag("today-cardio", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun cardsAreSwitchedOnAndOffInTheList() {
        val layout = androidx.compose.runtime.mutableStateOf<StoredLayout?>(null)
        composeRule.setContent {
            TodayContent(ui, today = today, now = now, layout = layout.value, onLayout = { layout.value = it }, editing = true)
        }
        fun tap(id: String) = composeRule.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("today-switch:$id")) and !isToggleable()).performScrollTo().performClick()
        fun shown() = (layout.value as TodayLayout).let { l -> l.rows.map { r -> r.filter { it !in l.hidden } }.filter { it.isNotEmpty() } }
        tap("energy")
        assertEquals(listOf("distance", "active"), shown()[1])
        tap("hrv")
        assertEquals(listOf("hrv"), shown().last())
        tap("energy")
        assertEquals(listOf("distance", "energy", "active"), shown()[1])
        composeRule.onNodeWithTag("today-edit-reset").performScrollTo().performClick()
        assertEquals(null, layout.value)
        composeRule.onNodeWithTag("today-edit-done-top").performScrollTo().performClick()
        composeRule.onNodeWithTag("today-board").assertExists()
    }

    @Test fun theChartsRangeIsChosenOnTheCard() {
        composeRule.setContent { heart(HeartRange.TODAY) }
        composeRule.onNodeWithTag("today-heart-fine", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.detail_range_year)).performClick()
        composeRule.onNodeWithTag("today-heart-period", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun str(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)
}
