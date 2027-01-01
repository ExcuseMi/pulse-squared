package io.github.excusemi.pulsesquared.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.MainActivity
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.HistoryTestData
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.insights.ReadinessRow
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.utils.AppForeground
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchNames
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The small window over the home screen: the tapped value and what is behind it, of the widget's watch, from what is stored and nothing else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WidgetWindowActivityTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val a = "AA:BB:CC:00:00:01"
    private val b = "AA:BB:CC:00:00:02"
    private val noon = LocalDateTime.of(2026, 3, 10, 12, 0)
    private val readinessBefore = InsightsSettings(app).readiness

    private fun io(block: () -> Unit) = runBlocking(Dispatchers.IO) { block() }
    private fun pair(vararg addresses: String) = runBlocking {
        addresses.forEach { LocalDataStorage.addDeviceAddress(app, it); LocalDataStorage.setDeviceName(app, it, "CASIO GBX-H5600") }
    }
    private fun store(address: String, steps: Int) = io {
        val dao = HistoryDb.forWatch(app, WatchIds.of(address)).dao()
        dao.putDay(DayRow("2026-03-10", steps = steps, hrRest = 54, hrMin = 50, hrMax = 121, cardioRatio = 1.1f, cardioStrain = 42, cardioTolerance = 38, cardioFeedback = 2))
        dao.putNight(NightRow("2026-03-10", score = 82, rechargeStatus = 5, rechargeLevel = 40, totalMin = 452, hrv = 48, hrvBaseline = 45))
        dao.putHrSlots(listOf(HrSlotRow("2026-03-10", 480, 66, 100), HrSlotRow("2026-03-10", 540, 71, 100)))
    }
    private fun open(value: WidgetValue, watch: String? = null, block: (ActivityScenario<WidgetWindowActivity>) -> Unit) =
        ActivityScenario.launch<WidgetWindowActivity>(WidgetWindowActivity.intent(app, value, watch)).use { s ->
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("widget-window").fetchSemanticsNodes().isNotEmpty() }
            block(s)
        }
    /** A widget on the home screen with [spots], and its window opened by a tap on [value]. */
    private fun placed(vararg spots: WidgetValue): Int = shadowOf(AppWidgetManager.getInstance(app)).createWidget(HomeWidgetProvider::class.java, R.layout.widget_start).also { choose(it, *spots) }
    private fun choose(id: Int, vararg spots: WidgetValue) = LocalDataStorage.put(app, HomeWidgetValues.PREFIX + id, HomeWidgetValues.text(List(HomeWidgetValues.SPOTS) { spots.getOrNull(it) }))
    private fun openOf(id: Int, value: WidgetValue, values: List<WidgetValue>, block: (ActivityScenario<WidgetWindowActivity>) -> Unit) =
        ActivityScenario.launch<WidgetWindowActivity>(WidgetWindowActivity.intent(app, value, null, id, values)).use { s ->
            waitForTag("widget-window")
            rule.waitForIdle()
            block(s)
        }
    private fun signs(): List<String> = rule.onAllNodes(SemanticsMatcher("a sign") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("widget-window-sign:") == true })
        .fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }.map { it.config[SemanticsProperties.ContentDescription].single() }
    /** The title, the chosen sign and the activity's name say the same. */
    private fun assertShows(s: ActivityScenario<WidgetWindowActivity>, value: WidgetValue) {
        rule.waitForIdle()
        rule.onNodeWithTag("widget-window-title").assertTextEquals(app.getString(value.title))
        rule.onNodeWithTag("widget-window-sign:${value.id}").assertIsSelected()
        s.onActivity { assertEquals(app.getString(value.title), it.title) }
    }
    private val four = listOf(WidgetValue.STEPS, WidgetValue.SLEEP, WidgetValue.STRAIN, WidgetValue.HEART)

    private fun card(tag: String) = rule.onNodeWithTag(tag)
    /** Read through its own flow, or drawn after the first look at it. */
    private fun waitFor(text: String) = rule.waitUntil(10_000) {
        rule.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasTestTag("widget-window")), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }
    private fun closed(s: ActivityScenario<WidgetWindowActivity>) {
        rule.waitForIdle()
        var finishing = true
        runCatching { s.onActivity { finishing = it.isFinishing } }
        assertTrue(finishing)
    }

    @Before fun start() {
        runBlocking { HomeWidget.stopFollowing() }
        WidgetWindow.clock = { noon }
        InsightsSettings(app).readiness = true
        OpenedWatch.open(a)
        shadowOf(app as android.app.Application).clearStartedServices()
    }
    @After fun end() {
        WidgetWindow.clock = LocalDateTime::now
        InsightsSettings(app).readiness = readinessBefore
        OpenedWatch.close()
        TodayOpen.consumed()
        runBlocking {
            listOf(a, b).forEach { LocalDataStorage.removeDeviceAddress(app, it) }
            LocalDataStorage.deleteAsync(app, HomeWidgetWatch.KEY)
        }
    }

    /** Each value's first card, by its tag, and what is in it. */
    private val cards = mapOf(
        WidgetValue.RECOVERY to ("sleep-recovery" to "Good"), WidgetValue.SLEEP to ("sleep-hero" to "7 h 32"), WidgetValue.SCORE to ("roomy-card:sleep_score" to "82"),
        WidgetValue.HRV to ("sleep-hrv-trend" to "48 ms"), WidgetValue.READINESS to ("roomy-card:readiness" to "74"), WidgetValue.HEART to ("today-heart" to "71"),
        WidgetValue.RESTING to ("roomy-card:resting" to "54"), WidgetValue.STEPS to ("today-hero" to "6,420"), WidgetValue.STRAIN to ("today-cardio-card" to "42"))

    @Test fun eachValueShowsItsCard() {
        pair(a)
        store(a, 6420)
        io { InsightsDb.get(app).dao().putReadiness(ReadinessRow("2026-03-10", score = 74, asleepMin = 452)) }
        assertEquals(WidgetValue.entries.toSet(), cards.keys)
        for ((value, expected) in cards) open(value) {
            waitFor(expected.second)
            card(expected.first).assertExists()
            rule.onNodeWithTag("widget-window-close").assertIsDisplayed()
            rule.onNodeWithTag("widget-window-open").assertIsDisplayed()
        }
    }

    private fun month(address: String) = io {
        MadeUpDays.store(HistoryDb.forWatch(app, WatchIds.of(address)).dao())
        // The step goal comes with a read.
        LastReadStore.save(app, HistoryTestData.transfer(at = MadeUpDays.now), WatchIds.of(address))
        MadeUpDays.readiness.forEach(InsightsDb.get(app).dao()::putReadiness)
    }
    private fun waitForTag(tag: String) = rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    /** What is behind each value, all of it from the stores: the tags of its cards and charts, and words in them. */
    private val parts = mapOf(
        WidgetValue.RECOVERY to (listOf("recovery-ring", "sleep-ans-scale", "sleep-night-values") to listOf("usual 45 ms", "usual 53 bpm", "usual 14.5 /min")),
        WidgetValue.SLEEP to (listOf("sleep-span", "sleep-vs-usual", "sleep-chart") to listOf("7 h 54", "88 min", "262 min", "102 min", "22 min", "Average 52", "Average breathing", "14.2 /min")),
        WidgetValue.SCORE to (listOf("widget-window-score-parts", "sleep-score-trend") to listOf("7 h 32", "88 min", "22 min")),
        WidgetValue.HRV to (listOf("sleep-hrv-trend", "sleep-hrv-status") to listOf("48", "usual 45 ms")),
        WidgetValue.READINESS to (listOf("widget-window-readiness-parts", "widget-window-readiness-trend") to listOf("Slept 7 h 32 (usual 6 h 55)", "resting HR 3 above usual", "102 min")),
        WidgetValue.HEART to (listOf("today-heart-fine-chart") to listOf("131", "12:14", "48", "4:10", "54", "at 5:1")),
        WidgetValue.RESTING to (listOf("today-trend-heart-chart") to listOf("54", "rest avg")),
        WidgetValue.STEPS to (listOf("today-hero", "today-steps-chart", "today-trend-steps") to listOf("6,420", "8,000", "4.70 km", "1,840", "52 min")),
        WidgetValue.STRAIN to (listOf("today-cardio-card", "today-trend-cardio-chart") to listOf("Productive", "1.1", "42", "38")))

    @Test fun eachValueShowsWhatIsBehindIt() {
        WidgetWindow.clock = { MadeUpDays.now }
        pair(a)
        month(a)
        assertEquals(WidgetValue.entries.toSet(), parts.keys)
        for ((value, expected) in parts) open(value) {
            expected.first.forEach(::waitForTag)
            expected.second.forEach { runCatching { waitFor(it) }.onFailure { e -> throw AssertionError("$value: $it", e) } }
            // Of another value, or advice that only makes the window longer.
            for (tag in listOf("sleep-advice", "today-trend-heart-choice", "open-hint")) assertEquals("$value $tag", 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    /** Only the value itself is stored: what is missing has no card, no heading and no "--". */
    @Test fun whatIsNotStoredIsLeftOut() {
        pair(a)
        io {
            val dao = HistoryDb.forWatch(app, WatchIds.of(a)).dao()
            dao.putDay(DayRow("2026-03-10", steps = 6420))
            dao.putNight(NightRow("2026-03-10", score = 82, totalMin = 452))
            InsightsDb.get(app).dao().allReadiness().forEach { InsightsDb.get(app).dao().deleteReadiness(it.date) }
        }
        val own = mapOf(WidgetValue.SLEEP to "7 h 32", WidgetValue.SCORE to "82", WidgetValue.STEPS to "6,420", WidgetValue.STRAIN to "--", WidgetValue.RECOVERY to "--", WidgetValue.HRV to "--",
            WidgetValue.READINESS to "--", WidgetValue.RESTING to "--")
        for ((value, text) in own) open(value) {
            waitFor(text)
            rule.waitForIdle()
            val here = rule.onAllNodesWithTag("widget-window").fetchSemanticsNodes().size
            assertEquals(1, here)
            for (tag in listOf("sleep-night-values", "sleep-chart", "sleep-vs-usual", "sleep-hrv-trend", "widget-window-readiness-parts", "widget-window-readiness-trend", "today-trend-heart", "today-steps-chart"))
                assertEquals("$value $tag", 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)
            for (word in listOf("Deep", "Awake", "Average heart rate", "Average breathing", "Energy", "Active time")) rule.onNodeWithText(word).assertDoesNotExist()
            if (text != "--") rule.onNodeWithText("--").assertDoesNotExist()
        }
    }

    /** At most 85 % of the screen; the title, the arrow and the X stay while the rest scrolls; a tap in it neither closes the window nor opens the app. */
    @Test fun aLongOneScrollsAndOpensNothing() {
        WidgetWindow.clock = { MadeUpDays.now }
        pair(a)
        month(a)
        for ((value, last) in mapOf(WidgetValue.STEPS to "today-trend-steps", WidgetValue.RECOVERY to "sleep-night-values")) open(value) { s ->
            while (shadowOf(app as android.app.Application).nextStartedActivity != null) Unit
            waitForTag(last)
            val screen = rule.onNodeWithTag("widget-window-beside").fetchSemanticsNode().size.height
            assertTrue("$value", rule.onNodeWithTag("widget-window").fetchSemanticsNode().size.height <= screen * 0.85f + 1)
            rule.onNodeWithTag(last).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("widget-window-open").assertIsDisplayed()
            rule.onNodeWithTag("widget-window-close").assertIsDisplayed()
            rule.onNodeWithTag(last).performTouchInput { click() }
            rule.onNodeWithTag(cards.getValue(value).first).performScrollTo().performTouchInput { click() }
            rule.waitForIdle()
            s.onActivity { assertFalse(it.isFinishing) }
            assertNull("$value", shadowOf(app as android.app.Application).nextStartedActivity)
        }
    }

    /** The card's own words for nothing, never a 0 and never an endless wait. */
    @Test fun withoutDataTheCardSaysSo() {
        pair(b)
        OpenedWatch.open(b)
        for (value in WidgetValue.entries) open(value) {
            rule.onNodeWithText("0").assertDoesNotExist()
            waitFor(if (value == WidgetValue.SLEEP) "no night yet" else "--")
        }
    }

    /** Hours old on Today it is no heart rate of now; here it is the latest, with its time. */
    @Test fun theHeartRateHasItsTime() {
        pair(a)
        store(a, 6420)
        open(WidgetValue.HEART) {
            waitFor("71")
            waitFor("at 9:0")
            rule.onNodeWithText("now", substring = true, ignoreCase = true).assertDoesNotExist()
        }
    }

    @Test fun theWatchOfTheWidget() {
        pair(a, b)
        store(a, 6420)
        store(b, 99)
        open(WidgetValue.STEPS) { waitFor("6,420") }
        open(WidgetValue.STEPS, WatchIds.of(b)) {
            waitFor("99")
            waitFor("GBX-H5600-2")
        }
        LocalDataStorage.put(app, HomeWidgetWatch.KEY, WatchIds.of(b))
        open(WidgetValue.STEPS) { waitFor("99") }
        // Removed since the widget was drawn: the one it shows by now.
        runBlocking { LocalDataStorage.removeDeviceAddress(app, b) }
        open(WidgetValue.STEPS, WatchIds.of(b)) { waitFor("6,420") }
    }

    @Test fun withoutAWatchItSaysWhatToDo() {
        OpenedWatch.close()
        open(WidgetValue.STEPS) { rule.onNodeWithText(app.getString(R.string.widgetwindow_no_watch)).assertExists() }
    }

    @Test fun whatIsStoredMeanwhileShows() {
        pair(a)
        store(a, 6420)
        open(WidgetValue.STEPS) {
            waitFor("6,420")
            store(a, 6500)
            waitFor("6,500")
        }
    }

    /** The value's page, of the same watch; the window is gone. */
    @Test fun openInApp() {
        pair(a, b)
        for (value in WidgetValue.entries) for (watch in listOf(null, WatchIds.of(b))) open(value, watch) { s ->
            while (shadowOf(app as android.app.Application).nextStartedActivity != null) Unit
            rule.onNodeWithTag("widget-window-open").performClick()
            closed(s)
            val started = shadowOf(app as android.app.Application).nextStartedActivity
            assertEquals(ComponentName(app, MainActivity::class.java), started.component)
            assertTrue("$value", started.filterEquals(TodayOpen.intent(app, value.opens, watch)))
        }
    }

    /** The arrow and the X: as large as each other, not so close that one is hit for the other, and nothing under the card. */
    @Test fun theArrowStandsLeftOfTheX() {
        pair(a)
        open(WidgetValue.STEPS) {
            val arrow = rule.onNodeWithTag("widget-window-open").fetchSemanticsNode()
            val x = rule.onNodeWithTag("widget-window-close").fetchSemanticsNode()
            val dp = app.resources.displayMetrics.density
            assertEquals(listOf("Open in app"), arrow.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription])
            for (n in listOf(arrow, x)) assertTrue("48 dp", n.touchBoundsInRoot.width >= 48 * dp - 1 && n.touchBoundsInRoot.height >= 48 * dp - 1)
            assertEquals(arrow.size, x.size)
            assertEquals(arrow.boundsInRoot.top, x.boundsInRoot.top, 0.5f)
            assertTrue("apart", x.touchBoundsInRoot.left - arrow.touchBoundsInRoot.right >= 8 * dp - 1)
        }
    }

    @Test fun theWaysOut() {
        pair(a)
        open(WidgetValue.STEPS) { rule.onNodeWithTag("widget-window-close").performClick(); closed(it) }
        open(WidgetValue.STEPS) { rule.onNodeWithTag("widget-window-beside").performTouchInput { click(Offset(20f, 20f)) }; closed(it) }
        open(WidgetValue.STEPS) { s -> s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; closed(s) }
        // A swipe that misses the window (it gets shorter on some values) leaves it open.
        open(WidgetValue.STEPS) { s ->
            rule.onNodeWithTag("widget-window-beside").performTouchInput { swipe(Offset(width * 0.8f, 20f), Offset(width * 0.2f, 20f), 200) }
            rule.waitForIdle()
            s.onActivity { assertFalse(it.isFinishing) }
        }
        // Between the title and the close button: on the window, not beside it.
        open(WidgetValue.STEPS) { s ->
            rule.onNodeWithTag("widget-window").performTouchInput { click(Offset(width / 2f, 20f)) }
            rule.waitForIdle()
            s.onActivity { assertFalse(it.isFinishing) }
        }
    }

    /** It stays through a turn of the phone and ends when the person goes elsewhere. */
    @Test fun itEndsOutOfSight() {
        pair(a)
        open(WidgetValue.STEPS) { s ->
            s.recreate()
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("widget-window").fetchSemanticsNodes().isNotEmpty() }
            s.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            closed(s)
        }
    }

    /** Nothing that reads the watch, connects it or opens it in the app; to the rest of the app it is not in front. */
    @Test fun itReadsNoWatch() {
        pair(a, b)
        store(b, 99)
        var moved = 0
        val before = OpenedWatch.listener
        OpenedWatch.listener = { moved++ }
        try {
            for (value in WidgetValue.entries) open(value, WatchIds.of(b)) {
                rule.waitForIdle()
                assertFalse("the app is not in front", AppForeground.inFront.value)
                assertFalse("no transfer", H5600Session.anyInFlight())
            }
        } finally { OpenedWatch.listener = before }
        assertEquals("no other watch opened", 0, moved)
        assertEquals(a, OpenedWatch.address.value)
        assertNull(TodayOpen.asked.value)
        assertNull("no service", shadowOf(app as android.app.Application).nextStartedService)
        // Its code reaches the stores only.
        val main = java.io.File("src/main/java/io/github/excusemi/pulsesquared")
        for (f in listOf("widget/WidgetWindow.kt", "widget/WidgetWindowActivity.kt", "ui/today/WidgetWindowContent.kt")) java.io.File(main, f).readText().let { code ->
            for (word in listOf("ViewModel", "GShockRepository", "SessionManager", "OpenedWatch", "HealthAction")) assertFalse("$f: $word", word in code)
        }
    }

    /** The widget's values in its order, the tapped one first in sight, each sign 48 dp and with its name; a tap goes there, and the arrow to that one's page. */
    @Test fun theSignsOfTheOthers() {
        pair(a)
        store(a, 6420)
        val id = placed(*four.toTypedArray())
        openOf(id, WidgetValue.STRAIN, four) { s ->
            assertEquals(four.map { app.getString(it.title) }, signs())
            assertShows(s, WidgetValue.STRAIN)
            card("today-cardio-card").assertIsDisplayed()
            val dp = app.resources.displayMetrics.density
            four.forEach { v ->
                val n = rule.onNodeWithTag("widget-window-sign:${v.id}").fetchSemanticsNode()
                assertTrue("48 dp", n.size.width >= 48 * dp - 1 && n.size.height >= 48 * dp - 1)
                assertEquals(Role.Tab, n.config[SemanticsProperties.Role])
            }
            rule.onNodeWithTag("widget-window-sign:steps").performClick()
            assertShows(s, WidgetValue.STEPS)
            waitFor("6,420")
            while (shadowOf(app as android.app.Application).nextStartedActivity != null) Unit
            rule.onNodeWithTag("widget-window-open").performClick()
            closed(s)
            assertTrue(shadowOf(app as android.app.Application).nextStartedActivity.filterEquals(TodayOpen.intent(app, TodayOpen.Page.STEPS, null)))
        }
    }

    /** One after the other, not round, and a turn of the phone keeps the one that shows. */
    @Test fun aSwipeGoesToTheNext() {
        pair(a)
        store(a, 6420)
        val id = placed(*four.toTypedArray())
        openOf(id, WidgetValue.SLEEP, four) { s ->
            swipe(left = true)
            assertShows(s, WidgetValue.STRAIN)
            s.recreate()
            waitForTag("widget-window")
            assertShows(s, WidgetValue.STRAIN)
            swipe(left = false)
            assertShows(s, WidgetValue.SLEEP)
        }
        openOf(id, WidgetValue.STRAIN, four) { s ->
            swipe(left = true)
            assertShows(s, WidgetValue.HEART)
            swipe(left = true)
            assertShows(s, WidgetValue.HEART)
        }
    }
    /** Under the title, on the first card's heading, where no chart is. */
    private fun swipe(left: Boolean) = rule.onNodeWithTag("widget-window-pager").performTouchInput {
        val from = Offset(width * if (left) 0.9f else 0.1f, 30f)
        swipe(from, Offset(width - from.x, 30f))
    }

    /** A slide or a tap on a chart that shows a value there is the chart's; beside the chart the same slide turns the page. */
    @Test fun aSlideOnAChartStaysThere() {
        WidgetWindow.clock = { MadeUpDays.now }
        pair(a)
        month(a)
        val values = listOf(WidgetValue.HRV, WidgetValue.STEPS, WidgetValue.SLEEP, WidgetValue.HEART)
        val id = placed(*values.toTypedArray())
        for ((value, chart) in mapOf(WidgetValue.STEPS to "today-steps-chart", WidgetValue.SLEEP to "sleep-chart", WidgetValue.HEART to "today-heart-fine-chart")) openOf(id, value, values) { s ->
            waitForTag(chart)
            val node = rule.onNodeWithTag(chart, useUnmergedTree = true).performScrollTo()
            node.performTouchInput { swipeLeft(right * 0.8f, right * 0.1f) }
            assertShows(s, value)
            node.performTouchInput { swipeRight(right * 0.1f, right * 0.8f) }
            assertShows(s, value)
            node.performTouchInput { click() }
            assertShows(s, value)
        }
    }

    @Test fun oneValueHasNoSigns() {
        pair(a)
        openOf(placed(WidgetValue.STEPS), WidgetValue.STEPS, listOf(WidgetValue.STEPS)) {
            assertEquals(emptyList<String>(), signs())
            rule.onNodeWithTag("widget-window-signs").assertDoesNotExist()
        }
    }

    /** A tap on an older picture: what was taken out of the widget since is left out; of a widget that is gone only the tapped value shows. */
    @Test fun aWidgetThatChangedOrIsGone() {
        pair(a)
        val id = placed(WidgetValue.HEART, WidgetValue.STEPS)
        openOf(id, WidgetValue.STEPS, four) { s ->
            assertEquals(listOf(WidgetValue.STEPS, WidgetValue.HEART).map { app.getString(it.title) }, signs())
            assertShows(s, WidgetValue.STEPS)
        }
        openOf(id, WidgetValue.SLEEP, listOf(WidgetValue.SLEEP)) { assertEquals(emptyList<String>(), signs()) }
        openOf(id + 100, WidgetValue.STEPS, four) { assertEquals(emptyList<String>(), signs()) }
        // A value this version does not have, and one twice.
        val odd = WidgetWindowActivity.intent(app, WidgetValue.STEPS, null, id, four).putExtra("widget_window_values", arrayOf("heart_rate", "gone", "steps", "steps"))
        ActivityScenario.launch<WidgetWindowActivity>(odd).use {
            waitForTag("widget-window")
            assertEquals(listOf(WidgetValue.HEART, WidgetValue.STEPS).map { v -> app.getString(v.title) }, signs())
        }
    }

    @Test fun anUnknownValueOpensNothing() {
        ActivityScenario.launch<WidgetWindowActivity>(Intent(app, WidgetWindowActivity::class.java)).use { closed(it) }
    }

    /** Only this app starts it, in a task of its own that the recent apps leave out. */
    @Test fun itsDeclaration() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, WidgetWindowActivity::class.java), 0)
        assertFalse(info.exported)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_INSTANCE, info.launchMode)
        assertNull(info.taskAffinity)
        assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
        assertEquals("Android 8.0 refuses a see-through activity that fixes its orientation", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, info.screenOrientation)
    }
}
