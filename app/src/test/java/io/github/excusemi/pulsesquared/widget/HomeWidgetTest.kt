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
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchNames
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
    @After fun end() {
        OpenedWatch.close()
        AppTheme.set(app, AppTheme.Choice.AUTO)
        runBlocking {
            listOf(a, b).forEach { LocalDataStorage.removeDeviceAddress(app, it); LocalDataStorage.deleteAsync(app, WatchNames.KEY_ALIAS + it) }
            LocalDataStorage.deleteAsync(app, HomeWidgetWatch.KEY)
        }
    }
    private fun pair(vararg addresses: String) = runBlocking {
        addresses.forEach { LocalDataStorage.addDeviceAddress(app, it); LocalDataStorage.setDeviceName(app, it, "CASIO GBX-H5600") }
    }
    /** Not by [HomeWidgetWatch.set]: that also draws, at the real time. */
    private fun choose(address: String) = LocalDataStorage.put(app, HomeWidgetWatch.KEY, WatchIds.of(address))
    /** The watch's name as the widget at [id] shows it, null: none. */
    private fun named(id: Int): String? {
        val v = shadowOf(manager).getViewFor(id)
        return listOf(R.id.widget_watch, R.id.widget_watch_line).map { v.findViewById<TextView>(it) }.singleOrNull { it.visibility == android.view.View.VISIBLE }?.text?.toString()
    }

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

    /** The chosen watch stays whatever is open; it is named, and gone it is the open one again. */
    @Test fun theChosenWatch() {
        pair(a, b)
        store(a, 6420, 452)
        store(b, 99, null)
        val id = place()
        draw(force = true)
        assertEquals("not chosen: the one open in the app", "6,420", shown(id, Shown.STEPS))
        assertEquals("GBX-H5600-1", named(id))
        choose(b)
        draw()
        assertEquals("99", shown(id, Shown.STEPS))
        assertEquals("GBX-H5600-2", named(id))
        LocalDataStorage.put(app, WatchNames.KEY_ALIAS + b, "Blue")
        assertTrue("renamed", draw())
        assertEquals("Blue", named(id))
        // Removed: the open one, and with one watch left no name.
        runBlocking { LocalDataStorage.removeDeviceAddress(app, b) }
        assertTrue(draw())
        assertEquals("6,420", shown(id, Shown.STEPS))
        assertNull(named(id))
    }

    /** Paired again a watch has another address and the same id: it stays the chosen one. */
    @Test fun aChosenWatchPairedAgainStaysChosen() {
        val again = WatchNames.Paired("gshock-b", "AA:BB:CC:00:00:09", "Blue")
        val other = WatchNames.Paired("gshock-a", a, "Black")
        assertEquals(again, HomeWidgetWatch.of("gshock-b", listOf(other, again)))
        assertNull("the only watch", HomeWidgetWatch.of("gshock-b", listOf(again)))
        assertNull("removed", HomeWidgetWatch.of("gshock-b", listOf(other, again.copy(id = "gshock-c"))))
        assertNull("none chosen", HomeWidgetWatch.of(null, listOf(other, again)))
    }

    @Test fun oneWatchHasNoName() {
        pair(a)
        store(a, 6420, 452)
        val id = place()
        draw(force = true)
        assertNull(named(id))
    }

    /** A tap opens Today of the watch the widget shows, also while another one is open. */
    @Test fun aTapOpensTheChosenWatch() {
        pair(a, b)
        TodayOpen.onIntent(app, TodayOpen.intent(app))
        assertEquals("not chosen: the open one stays", a, OpenedWatch.address.value)
        choose(b)
        TodayOpen.onIntent(app, TodayOpen.intent(app))
        assertEquals(b, OpenedWatch.address.value)
        TodayOpen.consumed()
    }

    @Test fun aTapAsksForTodayOnce() {
        val intent = TodayOpen.intent(app)
        assertEquals(ComponentName(app, io.github.excusemi.pulsesquared.MainActivity::class.java), intent.component)
        TodayOpen.onIntent(app, intent)
        assertTrue(TodayOpen.asked.value)
        TodayOpen.consumed()
        TodayOpen.onIntent(app, intent)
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
