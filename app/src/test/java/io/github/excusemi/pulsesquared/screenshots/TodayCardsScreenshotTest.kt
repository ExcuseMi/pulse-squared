package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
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
import io.github.excusemi.pulsesquared.ui.today.TimelineData
import io.github.excusemi.pulsesquared.ui.today.TimelineGroup
import io.github.excusemi.pulsesquared.ui.today.TimelineModel
import io.github.excusemi.pulsesquared.ui.today.TimelineStored
import io.github.excusemi.pulsesquared.ui.today.TodayAlarm
import io.github.excusemi.pulsesquared.ui.today.TodayCards
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.StoredLayout
import io.github.excusemi.pulsesquared.ui.today.Spo2Shown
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
            pluginCards = plugins, week = { listOf(io.github.excusemi.pulsesquared.insights.WeekInsight.Steps(1_240, 8_000)) },
            weekInsight = { io.github.excusemi.pulsesquared.ui.today.InsightCardsContent(null, listOf(io.github.excusemi.pulsesquared.insights.WeekInsight.Steps(1_240, 8_000))) },
            tide = { io.github.excusemi.pulsesquared.ui.tide.TideTodayContent(extremes, zone.rules.getOffset(instant).totalSeconds, "Exampleport") }, tideNext = { io.github.excusemi.pulsesquared.ui.tide.tideNextOf(extremes, zone.rules.getOffset(instant).totalSeconds, instant.epochSecond) })

    private val plugins = listOf(
        io.github.excusemi.pulsesquared.ui.today.TodayPluginCard("weather", PluginCard("now", "Weather now", listOf(UiBlock.Value("Outside", "12", "°C")))),
        io.github.excusemi.pulsesquared.ui.today.TodayPluginCard("js", PluginCard("stress", "Stress", listOf(UiBlock.Chart("Last hours", true, List(12) { UiBlock.Chart.Point(it.toDouble(), false, 20.0 + it * 7 % 31) })), userPlugin = "stress")),
        io.github.excusemi.pulsesquared.ui.today.TodayPluginCard("js", PluginCard("quote", "Quote of the day", listOf(UiBlock.Text("Walk a little further than you planned.")), userPlugin = "quote")))
    private val every = TodayCards.ALL + plugins.map { TodayCards.plugin(it.plugin, it.card.userPlugin, it.card.id) }
    /** Every card there is, a plugin's too, [n] in a row. */
    private fun everyCard(n: Int) = TodayLayout(every.chunked(n))
    /** The sleep score small at the top, the sleep card small beside it and whole further down. */
    private val twice = TodayLayout(listOf(listOf("sleep_score", "night#2", "heart#2"), listOf("steps"), listOf("heart"), listOf("night"), listOf("recovery")) +
        TodayCards.ALL.filter { it !in setOf("sleep_score", "steps", "heart", "night", "recovery") }.map { listOf(it) }, TodayCards.ALL.toSet() - setOf("sleep_score", "steps", "heart", "night", "recovery"))

    @Test @Config(qualifiers = "w412dp-h1700dp-420dpi") fun allSmallLight() = snap("small_all", false) { content(layout = everyCard(3)) }
    @Test @Config(qualifiers = "w412dp-h1700dp-420dpi") fun allSmallDark() = snap("small_all", true) { content(layout = everyCard(3)) }
    @Test @Config(qualifiers = "de-w360dp-h1900dp-420dpi") fun allSmallGerman() = snap("small_all_de_360", false) { content(layout = everyCard(3)) }
    @Test @Config(qualifiers = "w412dp-h2300dp-420dpi") fun allHalfLight() = snap("half_all", false) { content(layout = everyCard(2)) }
    @Test @Config(qualifiers = "w412dp-h2300dp-420dpi") fun allHalfDark() = snap("half_all", true) { content(layout = everyCard(2)) }
    @Test @Config(qualifiers = "de-w360dp-h2500dp-420dpi") fun allHalfGerman() = snap("half_all_de_360", false) { content(layout = everyCard(2)) }
    @Test @Config(qualifiers = "w412dp-h1800dp-420dpi") fun twiceLight() = snap("twice", false) { content(layout = twice) }
    @Test @Config(qualifiers = "w412dp-h1800dp-420dpi") fun twiceDark() = snap("twice", true) { content(layout = twice) }
    @Test @Config(qualifiers = "w412dp-h2400dp-420dpi") fun editPageLight() = snap("edit", false) { content(editing = true) }
    @Test @Config(qualifiers = "w412dp-h2400dp-420dpi") fun editPageDark() = snap("edit", true) { content(editing = true) }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi") fun editPageGerman() = snap("edit_de_360", false) { content(editing = true) }
    @Test @Config(qualifiers = "nl-w360dp-h3400dp-420dpi", fontScale = 1.5f) fun editPageLarge() = snap("edit_nl_large", true) { content(editing = true) }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun editPencil() = snap("edit_way_in", false) { hinted() }
    @Test @Config(qualifiers = "de-w360dp-h800dp-420dpi", fontScale = 1.5f) fun editPencilGermanLarge() = snap("edit_way_in_de_large", true) { hinted() }
    @Composable
    private fun hinted() = TodayContent(ui, today = today, now = now, alarm = alarm, onLayout = {}, hint = true, nav = io.github.excusemi.pulsesquared.ui.today.TodayDayNav(null, true, {}, {}))

    // The sensor on "activity and night", in the evening: the last reading is of the morning.
    private val morning = ui.copy(slots = slots.filter { it.time.hour < 7 }, hrNow = 52, hrNowAtMs = today.atTime(6, 58).atZone(zone).toInstant().toEpochMilli())
    private val none = ui.copy(slots = emptyList(), hrNow = null, hrNowAtMs = null, hrRest = null, hrMin = null, hrMax = null)
    private val heartRows = TodayLayout(listOf(listOf("heart", "steps", "night"), listOf("heart#2", "oxygen")) + TodayCards.ALL.filter { it !in setOf("heart", "steps", "night", "oxygen") }.map { listOf(it) }, TodayCards.ALL.toSet() - setOf("heart", "steps", "night", "oxygen"))
    @Test @Config(qualifiers = "w412dp-h640dp-420dpi") fun heartNotMeasuredLight() = snap("small_heart_not_measured", false) { content(morning, heartRows, hr = "activities") }
    @Test @Config(qualifiers = "nl-w360dp-h640dp-420dpi") fun heartNotMeasuredDutch() = snap("small_heart_not_measured_nl_360", true) { content(morning, heartRows, hr = "activities") }
    @Test @Config(qualifiers = "de-w360dp-h640dp-420dpi") fun heartNotMeasuredGerman() = snap("small_heart_not_measured_de_360", false) { content(morning, heartRows, hr = "activities") }
    @Test @Config(qualifiers = "w412dp-h640dp-420dpi") fun heartOff() = snap("small_heart_not_measured_off", false) { content(none, heartRows, hr = "off") }
    @Test @Config(qualifiers = "w412dp-h640dp-420dpi") fun heartAlwaysWithAGap() = snap("small_heart_not_measured_always", false) { content(morning, heartRows, hr = "always") }

    /** Every small and half card with a time on it writes it as the clock setting says. */
    @Test @Config(qualifiers = "w412dp-h2300dp-420dpi") fun theTimesOnSmallCardsFollowTheClockSetting() {
        val ids = listOf("tide", "alarm", "oxygen", "heart", "timeline", "steps_hours")
        val perRow = androidx.compose.runtime.mutableStateOf(3)
        val timed = morning.copy(moments = moments.filter { it.time != null })
        composeRule.setContent { content(timed, TodayLayout(ids.chunked(perRow.value) + every.filter { it !in ids }.map { listOf(it) }, every.toSet() - ids.toSet())) }
        val clock = io.github.excusemi.pulsesquared.utils.AppClock
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val times = mapOf("tide" to ("11:00 PM" to "23:00"), "alarm" to ("6:45 AM" to "06:45"), "oxygen" to ("3:12 AM" to "03:12"), "heart" to ("6:58 AM" to "06:58"),
            "timeline" to ("5:52 PM" to "17:52"), "steps_hours" to ("8:00 AM" to "08:00"))
        val wrong = mutableListOf<String>()
        try {
            for (n in listOf(3, 2)) for (choice in listOf(io.github.excusemi.pulsesquared.utils.AppClock.Choice.H12, io.github.excusemi.pulsesquared.utils.AppClock.Choice.H24)) {
                perRow.value = n
                clock.set(context, choice)
                composeRule.waitForIdle()
                // The steps per hour have their time only on a half card.
                for ((id, t) in times) if (id != "steps_hours" || n == 2) {
                    val time = if (choice == io.github.excusemi.pulsesquared.utils.AppClock.Choice.H12) t.first else t.second
                    val found = composeRule.onAllNodes(hasText(time, substring = true) and hasAnyAncestor(hasTestTag("small-card:$id")), useUnmergedTree = true).fetchSemanticsNodes().size
                    if (found != 1) wrong += "$id, $n in a row, $choice: $found"
                }
            }
            assertEquals(emptyList<String>(), wrong)
        } finally { clock.set(context, io.github.excusemi.pulsesquared.utils.AppClock.Choice.AUTO) }
    }

    @Test fun theSmallHeartCardSaysWhyThereIsNoReadingOfNow() {
        val opened = mutableListOf<String>()
        val shown = androidx.compose.runtime.mutableStateOf(morning to "activities")
        composeRule.setContent {
            TodayContent(shown.value.first, today = today, now = now, layout = heartRows, onLayout = {}, hrMeasurement = shown.value.second, onOpenSetting = { opened += it }, onOpenDetail = { opened += it.name })
        }
        fun says(text: String) = composeRule.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasTestTag("small-card:heart")), useUnmergedTree = true).fetchSemanticsNodes().size
        fun tap() = composeRule.onNodeWithTag("small-card:heart").performClick()
        assertEquals(listOf(1, 1), listOf(says("6:58 AM"), says(str(R.string.today_small_heart_activities))))
        tap()
        shown.value = none to "off"
        composeRule.waitForIdle()
        assertEquals(1, says(str(R.string.today_small_heart_off)))
        tap()
        // Always on: not worn, say; its time, no reason the app does not know, and the heart rate's own page.
        shown.value = morning to "always"
        composeRule.waitForIdle()
        assertEquals(listOf(1, 0, 0), listOf(says("6:58 AM"), says(str(R.string.today_small_heart_activities)), says("min ago")))
        tap()
        // A new reading: its age.
        shown.value = ui to "activities"
        composeRule.waitForIdle()
        assertEquals(listOf(1, 0), listOf(says("4 min ago"), says(str(R.string.today_small_heart_activities))))
        tap()
        assertEquals(listOf("hr_measurement", "hr_measurement", Measure.HEART.name, Measure.HEART.name), opened.map { if (it == io.github.excusemi.pulsesquared.hrsensor.HrSensor.SETTING_ID) "hr_measurement" else it })
    }

    @Test @Config(qualifiers = "de-w360dp-h3400dp-420dpi", fontScale = 1.5f) fun editPageGermanLarge() = snap("edit_de_large", false) { content(editing = true) }
    /** The top of the page at its real size: the steps card and one row. */
    @Test @Config(qualifiers = "w412dp-h470dp-420dpi") fun editRowLight() = snap("edit_row", false) { content(editing = true) }
    @Test @Config(qualifiers = "w412dp-h470dp-420dpi") fun editRowDark() = snap("edit_row", true) { content(editing = true) }
    /** Small, half and roomy cards, a plugin's too, with the x in the place of each one's icon. */
    @Test @Config(qualifiers = "de-w360dp-h2900dp-420dpi") fun editSmallGerman() = snap("edit_small_de_360", false) { content(layout = everyCard(3), editing = true) }
    @Test @Config(qualifiers = "w412dp-h3400dp-420dpi") fun editHalf() = snap("edit_half", true) { content(layout = everyCard(2), editing = true) }
    @Test @Config(qualifiers = "w412dp-h3600dp-420dpi") fun editRoomy() = snap("edit_extra", false) { content(layout = TodayLayout(every.map { listOf(it) }), editing = true) }

    /** At a large font a name that does not fit beside its value has the value under it. */
    @Test @Config(qualifiers = "nl-w360dp-h1600dp-420dpi", fontScale = 1.5f) fun largeRowsDutch() = snap("large_rows_nl", false) {
        val ids = listOf("recovery", "heart", "tide")
        content(layout = TodayLayout(ids.map { listOf(it) } + every.filter { it !in ids }.map { listOf(it) }, every.toSet() - ids.toSet()), alarm = null)
    }

    private fun carryRow(first: String, over: String) = {
        fun mid(tag: String) = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.top + (it.bottom - it.top) / 2 }
        with(composeRule.density) {
            val x = 200.dp.toPx()
            val from = mid("today-row:$first").toPx()
            val to = composeRule.onNodeWithTag("today-card:$over").getUnclippedBoundsInRoot().bottom.toPx()
            composeRule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(x, from)); repeat(6) { moveTo(androidx.compose.ui.geometry.Offset(x, from + (to - from) * (it + 1) / 6)) } }
        }
        composeRule.waitForIdle()
    }
    @Test @Config(qualifiers = "w412dp-h1200dp-420dpi") fun editRowInHand() = snap("edit_row_moves", false, before = carryRow("distance", "heart")) { content(editing = true) }

    /** The real sheet, opened on the page: Sleep there in all three sizes, the extra cards still to add. */
    private fun addSheet(name: String, dark: Boolean) {
        val layout = TodayLayout(listOf(listOf("steps"), listOf("distance", "energy", "night#2"), listOf("night#3", "active"), listOf("night")) +
            every.filter { it !in setOf("steps", "distance", "energy", "active", "night") }.map { listOf(it) }, TodayCards.EXTRA.toSet())
        composeRule.setContent { ThemedFrame(dark) { content(layout = layout, editing = true) } }
        composeRule.onNodeWithTag("today-edit-top-add").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today-add-list").assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        assertEquals("texts cut off on $name", emptyList<String>(), TextAudit.cut(composeRule))
    }
    @Test @Config(qualifiers = "w412dp-h2500dp-420dpi") fun addLight() = addSheet("add_light", false)
    @Test @Config(qualifiers = "w412dp-h2500dp-420dpi") fun addDark() = addSheet("add_dark", true)
    @Test @Config(qualifiers = "de-w360dp-h2700dp-420dpi") fun addGerman() = addSheet("add_de_360_light", false)
    @Test @Config(qualifiers = "nl-w360dp-h3700dp-420dpi", fontScale = 1.5f) fun addLarge() = addSheet("add_nl_large_dark", true)

    /** Today with the days before it: arrows, pencil and alarm together; on an earlier day no pencil. */
    @Composable
    private fun header(day: java.time.LocalDate?) = TodayContent(ui, today = today, now = now, alarm = alarm, onLayout = {}, nav = io.github.excusemi.pulsesquared.ui.today.TodayDayNav(day, true, {}, {}))
    private fun pencil(there: Boolean) = {
        composeRule.onNodeWithTag("today-day-back").assertExists()
        composeRule.onNodeWithTag("today-edit-pencil").let { if (there) it.assertExists() else it.assertDoesNotExist() }
        Unit
    }
    @Test @Config(qualifiers = "w412dp-h640dp-420dpi") fun arrows() = snap("edit_way_in_arrows", false, before = pencil(true)) { header(null) }
    @Test @Config(qualifiers = "de-w360dp-h800dp-420dpi", fontScale = 1.5f) fun arrowsGermanLarge() = snap("edit_way_in_arrows_de_large", false, before = pencil(true)) { header(null) }
    @Test @Config(qualifiers = "w412dp-h640dp-420dpi") fun arrowsYesterday() = snap("edit_way_in_arrows_yesterday", false, before = pencil(false)) { header(today.minusDays(1)) }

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

    private val page = TimelineData(nights, workouts, days, TimelineStored(DemoMonth.hours)).let { d ->
        val all = TimelineGroup.entries.toSet()
        val dates = TimelineModel.dates(d, all, instant, zone).take(5)
        TimelineModel.days(dates, TimelineModel.moments(d, dates, all, instant, zone))
    }
    @Test fun timelineLight() = snap("today_timeline", false) { TimelineContent(page, today, more = true) }
    @Test fun timelineDark() = snap("today_timeline", true) { TimelineContent(page, today, more = true) }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi", fontScale = 1.3f) fun timelineGermanLarge() = snap("today_timeline_de_large", false) { TimelineContent(page, today, more = true) }
    @Test @Config(qualifiers = "w412dp-h480dp-420dpi") fun timelineEmpty() = snap("today_timeline_empty", false) { TimelineContent(emptyList(), today) }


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
            "hrv" to "sleep", "oxygen" to Measure.HEART.name, "battery" to "battery", "streak" to Measure.STEPS.name, "alarm" to "alarms", "readiness" to "sleep", "sleep_score" to "sleep", "breathing_rate" to Measure.NIGHT_BREATHING.name)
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

    @Test fun aCardWithoutAPageOpensLarge() {
        composeRule.setContent { content(layout = everyCard(3)) }
        listOf("trends" to "today-trends", "table" to "today-large", "insight" to "today-large").forEach { (id, tag) ->
            composeRule.onNodeWithTag("small-card:$id").performScrollTo().performClick()
            composeRule.onNodeWithTag(tag).assertExists()
            composeRule.runOnUiThread { androidx.test.espresso.Espresso.onIdle() }
            androidx.test.espresso.Espresso.pressBack()
            composeRule.waitForIdle()
        }
    }

    @Test fun resetAsksFirst() {
        val layout = androidx.compose.runtime.mutableStateOf<StoredLayout?>(inRowsOf(3))
        composeRule.setContent { TodayContent(ui, today = today, now = now, layout = layout.value, onLayout = { layout.value = it }, editing = true) }
        composeRule.onNodeWithTag("today-edit-reset").performScrollTo().performClick()
        assertEquals(inRowsOf(3), layout.value)
        composeRule.onNodeWithText(str(R.string.today_edit_reset_do)).performClick()
        assertEquals(null, layout.value)
    }

    @Test fun theHintIsForAPageNobodyChanged() {
        val layout = androidx.compose.runtime.mutableStateOf<StoredLayout?>(null)
        var edited = 0
        composeRule.setContent { TodayContent(ui, today = today, now = now, layout = layout.value, onLayout = { layout.value = it }, hint = true, onEdited = { edited++ }) }
        composeRule.onNodeWithTag("today-edit-hint-close").performClick()
        assertEquals(1, edited)
        layout.value = inRowsOf(3)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today-edit-hint").assertDoesNotExist()
    }

    @Test fun theChartsRangeIsChosenOnTheCard() {
        composeRule.setContent { heart(HeartRange.TODAY) }
        composeRule.onNodeWithTag("today-heart-fine", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.detail_range_year)).performClick()
        composeRule.onNodeWithTag("today-heart-period", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun str(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)
}
