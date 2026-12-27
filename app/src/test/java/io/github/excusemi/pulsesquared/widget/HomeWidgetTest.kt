package io.github.excusemi.pulsesquared.widget

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.watch.WatchIds
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** The widget on a launcher: drawn from the stored values of the shown watch, only when placed and only when it differs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeWidgetTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val manager = AppWidgetManager.getInstance(app)
    private val noon = LocalDateTime.of(2026, 3, 10, 12, 0)
    private val a = "AA:BB:CC:00:00:01"
    private val b = "AA:BB:CC:00:00:02"

    private fun <T> io(block: () -> T): T = runBlocking(Dispatchers.IO) { block() }
    private fun draw(now: LocalDateTime = noon, force: Boolean = false) = io { HomeWidget.draw(app, force, now) }
    private fun store(address: String, steps: Int, sleep: Int?) = io {
        val dao = HistoryDb.forWatch(app, WatchIds.of(address)).dao()
        dao.putDay(DayRow("2026-03-10", steps = steps))
        sleep?.let { dao.putNight(NightRow("2026-03-10", rechargeStatus = 5, rechargeLevel = 40, totalMin = it)) }
    }
    /** Placed, and Android's own request for the picture answered: the widget's work is one queue. */
    private fun place(provider: Class<out HomeWidgetProvider> = HomeWidgetProvider::class.java): Int = shadowOf(manager).createWidget(provider, R.layout.widget_start).also {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        HomeWidget.answer(app, force = false) { done.complete(Unit) }
        runBlocking { done.await() }
    }
    /** The place Robolectric gives is none: the smallest layout or, laid out as [of], the values in their order. */
    private fun shown(id: Int, of: Shown): String {
        val cells = ArrayList<String>()
        fun walk(v: android.view.View) {
            if (v.id == R.id.widget_cell_value) cells += (v as TextView).text.toString()
            else if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) }
        }
        walk(shadowOf(manager).getViewFor(id))
        return if (of == Shown.STEPS) cells.last() else cells[of.ordinal]
    }
    private enum class Shown { RECOVERY, SLEEP, STEPS }
    private fun alarm() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .singleOrNull { shadowOf(it.operation).savedIntent.action == HomeWidgetProvider.DAY_OVER }

    /** The app itself also draws on a change, at the real time: it would draw over the test's noon. */
    @Before fun start() {
        runBlocking { HomeWidget.stopFollowing() }
        OpenedWatch.open(a)
    }
    @After fun end() { OpenedWatch.close(); AppTheme.set(app, AppTheme.Choice.AUTO) }

    @Test fun notPlacedDoesNothing() {
        store(a, 6420, 452)
        assertFalse(draw(force = true))
        assertNull(alarm())
    }

    @Test fun drawnOnceAndAgainOnlyWhenItDiffers() {
        store(a, 6420, 452)
        val id = place()
        draw(force = true)
        assertEquals("6,420", shown(id, Shown.STEPS))
        assertEquals("7 h 32", shown(id, Shown.SLEEP))
        assertFalse("nothing changed", draw())
        store(a, 6421, 452)
        assertTrue(draw())
        assertEquals("6,421", shown(id, Shown.STEPS))
        AppTheme.set(app, AppTheme.Choice.DARK)
        assertTrue(draw())
        assertFalse(draw())
    }

    @Test fun theOldDayGoesByAnAlarmThatDoesNotWakeThePhone() {
        store(a, 6420, 452)
        val id = place()
        draw(force = true)
        val set = alarm()!!
        assertEquals(AlarmManager.RTC, set.type)
        val midnight = noon.toLocalDate().plusDays(1).atStartOfDay()
        assertEquals(midnight.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), set.triggerAtMs)
        assertTrue(draw(midnight))
        assertEquals("--", shown(id, Shown.STEPS))
        assertEquals("7 h 32", shown(id, Shown.SLEEP))
        assertTrue(draw(midnight.withHour(4)))
        assertEquals("--", shown(id, Shown.SLEEP))
        assertNull("nothing of a day shows any more", alarm())
    }

    /** Both entries of the widget list are drawn and counted as one widget. */
    @Test fun theSquareEntryIsTheSameWidget() {
        store(a, 6420, 452)
        val id = place(HomeWidgetSquareProvider::class.java)
        draw(force = true)
        assertEquals("6,420", shown(id, Shown.STEPS))
        assertFalse(draw())
    }

    @Test fun aNewHeartRateAloneDrawsItAgain() {
        store(a, 6420, 452)
        place()
        draw(force = true)
        io { HistoryDb.forWatch(app, WatchIds.of(a)).dao().putHrSlots(listOf(io.github.excusemi.pulsesquared.history.HrSlotRow("2026-03-10", 700, 71, 100))) }
        assertTrue(draw())
        assertFalse(draw())
        assertTrue("grey", draw(noon.withHour(14)))
        assertFalse(draw(noon.withHour(18)))
    }

    @Test fun theShownWatchOfTwo() {
        store(a, 6420, 452)
        store(b, 99, null)
        val id = place()
        draw(force = true)
        assertEquals("6,420", shown(id, Shown.STEPS))
        OpenedWatch.open(b)
        draw()
        assertEquals("99", shown(id, Shown.STEPS))
        assertEquals("--", shown(id, Shown.SLEEP))
    }

    @Test fun aTapAsksForTodayOnce() {
        val intent = TodayOpen.intent(app)
        assertEquals(ComponentName(app, io.github.excusemi.pulsesquared.MainActivity::class.java), intent.component)
        TodayOpen.onIntent(intent)
        assertTrue(TodayOpen.asked.value)
        TodayOpen.consumed()
        TodayOpen.onIntent(intent)
        assertFalse("the same intent again", TodayOpen.asked.value)
    }

    /** Android calls it by no clock, and offers it for the home screen only. */
    @Test fun itsDeclaration() {
        val info = manager.installedProviders.firstOrNull { it.provider.className == HomeWidgetProvider::class.java.name }
        val xml = java.io.File("src/main/res/xml/home_widget.xml").readText()
        assertTrue("updatePeriodMillis=\"0\"" in xml && "widgetCategory=\"home_screen|not_keyguard\"" in xml)
        info?.let { assertEquals(0, it.updatePeriodMillis) }
    }
}
