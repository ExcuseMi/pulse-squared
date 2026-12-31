package io.github.excusemi.pulsesquared.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.MainActivity
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HrSlotRow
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

/** The small window over the home screen: Today's card of the tapped value, of the widget's watch, from what is stored and nothing else. */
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

    /** Each value's card on Today, by its tag, and what is in it. */
    private val cards = mapOf(
        WidgetValue.RECOVERY to ("sleep-recovery" to "Good"), WidgetValue.SLEEP to ("today-night" to "7 h 32"), WidgetValue.SCORE to ("roomy-card:sleep_score" to "82"),
        WidgetValue.HRV to ("sleep-hrv-trend" to "48 ms"), WidgetValue.READINESS to ("roomy-card:readiness" to "74"), WidgetValue.HEART to ("today-heart" to "71"),
        WidgetValue.RESTING to ("roomy-card:resting" to "54"), WidgetValue.STEPS to ("today-hero" to "6,420"), WidgetValue.STRAIN to ("today-cardio-card" to "42"))

    @Test fun eachValueShowsTodaysCard() {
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
