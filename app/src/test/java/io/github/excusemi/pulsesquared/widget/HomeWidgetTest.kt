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
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.PerWatch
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
        runBlocking { HomeWidget.stopFollowing() }
        links(held = false)
        PerWatch.resetForTest()
        LinkKeeper.companionBound = false
        AppTheme.set(app, AppTheme.Choice.AUTO)
        runBlocking {
            listOf(a, b).forEach { LocalDataStorage.removeDeviceAddress(app, it); LocalDataStorage.deleteAsync(app, WatchNames.KEY_ALIAS + it) }
            LocalDataStorage.deleteAsync(app, HomeWidgetWatch.KEY)
            io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(app).keys()
                .filter { it.startsWith(HomeWidgetValues.PREFIX) || it.startsWith(HomeWidgetValues.ASIDE) }.forEach { LocalDataStorage.deleteAsync(app, it) }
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

    /** The values at [id], in their order. */
    private fun values(id: Int): List<String> {
        val out = ArrayList<String>()
        fun walk(v: android.view.View) {
            if (v.id == R.id.widget_cell_value) out += (v as TextView).text.toString()
            else if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) }
        }
        walk(shadowOf(manager).getViewFor(id))
        return out
    }
    /** Not by [HomeWidgetValues.set]: that also draws, at the real time. */
    private fun show(id: Int, vararg spots: WidgetValue?) = LocalDataStorage.put(app, HomeWidgetValues.PREFIX + id, HomeWidgetValues.text(spots.toList()))

    @Test fun theChosenValues() {
        val dao = HistoryDb.forWatch(app, WatchIds.of(a)).dao()
        io {
            dao.putDay(DayRow("2026-03-10", steps = 6420, cardioRatio = 1.1f, cardioStrain = 42, cardioTolerance = 38, cardioFeedback = 2))
            dao.putNight(NightRow("2026-03-10", score = 82, rechargeStatus = 5, rechargeLevel = 40, totalMin = 452))
        }
        val id = place()
        draw(force = true)
        assertEquals(listOf("Good", "7 h 32", "6,420"), values(id))
        show(id, WidgetValue.RECOVERY, WidgetValue.STRAIN, WidgetValue.SCORE, null)
        assertTrue(draw())
        assertEquals(listOf("Good", "42", "82"), values(id))
        assertFalse(draw())
        // Steps and a heart rate are not shown now: no new picture, whatever they do.
        io { dao.putDay(dao.day("2026-03-10")!!.copy(steps = 7000)) }
        io { dao.putHrSlots(listOf(io.github.excusemi.pulsesquared.history.HrSlotRow("2026-03-10", 700, 71, 100))) }
        assertFalse(draw())
        io { dao.putDay(dao.day("2026-03-10")!!.copy(cardioStrain = 43)) }
        assertTrue(draw())
        assertEquals(listOf("Good", "43", "82"), values(id))
        // Damaged: the standard one.
        LocalDataStorage.put(app, HomeWidgetValues.PREFIX + id, "recovery,moon")
        assertTrue(draw())
        assertEquals(listOf("Good", "7 h 32", "7,000"), values(id))
    }

    @Test fun theClockIsOnlySetForWhatShows() {
        store(a, 6420, 452)
        val id = place()
        show(id, WidgetValue.STEPS, null, null, null)
        draw(force = true)
        val zone = ZoneId.systemDefault()
        assertEquals(noon.toLocalDate().plusDays(1).atStartOfDay().atZone(zone).toInstant().toEpochMilli(), alarm()!!.triggerAtMs)
        show(id, WidgetValue.SLEEP, null, null, null)
        draw()
        assertEquals(noon.toLocalDate().plusDays(1).atTime(4, 0).atZone(zone).toInstant().toEpochMilli(), alarm()!!.triggerAtMs)
        show(id, WidgetValue.STRAIN, null, null, null)
        draw()
        assertNull("no strain, nothing to grow old", alarm())
    }

    /** The app's readiness only while its switch is on, as on Today. */
    @Test fun theReadinessNeedsItsSwitch() {
        store(a, 6420, 452)
        val settings = io.github.excusemi.pulsesquared.insights.InsightsSettings(app)
        val before = settings.readiness
        io { io.github.excusemi.pulsesquared.insights.InsightsDb.get(app).dao().putReadiness(
            io.github.excusemi.pulsesquared.insights.ReadinessRow("2026-03-10", score = 74, asleepMin = 452)) }
        val id = place()
        show(id, WidgetValue.READINESS, null, null, null)
        try {
            settings.readiness = true
            draw(force = true)
            assertEquals(listOf("74"), values(id))
            settings.readiness = false
            assertTrue(draw())
            assertEquals(listOf("--"), values(id))
        } finally { settings.readiness = before }
    }

    private val other = listOf(WidgetValue.STEPS, WidgetValue.STRAIN, null, null)
    private fun stored(id: Int): String? = LocalDataStorage.get(app, HomeWidgetValues.PREFIX + id)

    @Test fun theStandardChoiceIsStoredAsNone() {
        HomeWidgetValues.set(app, 7, other)
        assertEquals(other, HomeWidgetValues.spots(app, 7))
        assertEquals("another widget keeps its own", HomeWidgetValues.DEFAULT, HomeWidgetValues.spots(app, 8))
        HomeWidgetValues.set(app, 7, List(4) { null })
        assertEquals("an empty one is no choice", other, HomeWidgetValues.spots(app, 7))
        HomeWidgetValues.set(app, 7, HomeWidgetValues.DEFAULT)
        assertNull(stored(7))
        assertEquals(HomeWidgetValues.DEFAULT, HomeWidgetValues.spots(app, 7))
    }

    /** Two placed: each has its own, and only the one whose picture differs is drawn again. */
    @Test fun eachWidgetHasItsOwn() {
        store(a, 6420, 452)
        val one = place()
        val two = place(HomeWidgetSquareProvider::class.java)
        show(two, WidgetValue.STEPS, null, null, null)
        assertTrue(draw())
        assertEquals(listOf("Good", "7 h 32", "6,420"), values(one))
        assertEquals(listOf("6,420"), values(two))
        assertFalse(draw())
        val before = shadowOf(manager).getViewFor(two)
        store(a, 6420, 460)
        assertTrue(draw())
        assertEquals("7 h 40", values(one)[1])
        org.junit.Assert.assertSame("nothing it shows changed", before, shadowOf(manager).getViewFor(two))
    }

    /** What a test build stored behind the values goes with the next choice, and the standard one is stored as none again. */
    @Test fun whatATestBuildAddedIsGoneAfterAChoice() {
        LocalDataStorage.put(app, HomeWidgetValues.PREFIX + 7, HomeWidgetValues.text(other) + ";window")
        assertEquals(other, HomeWidgetValues.spots(app, 7))
        val next = listOf(WidgetValue.HRV, null, null, null)
        HomeWidgetValues.set(app, 7, next)
        assertEquals(HomeWidgetValues.text(next), stored(7))
        HomeWidgetValues.set(app, 7, HomeWidgetValues.DEFAULT)
        assertNull(stored(7))
    }

    private fun tapped(v: android.view.View): android.content.Intent { v.performClick(); return shadowOf(app as android.app.Application).nextStartedActivity }
    private fun cells(id: Int) = ArrayList<android.view.View>().also { out ->
        fun walk(v: android.view.View) { if (v.id == R.id.widget_cell) out += v else if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) } }
        walk(shadowOf(manager).getViewFor(id))
    }
    private fun around(id: Int) = shadowOf(manager).getViewFor(id).findViewById<android.view.View>(R.id.widget_root)

    /** Every value opens its small window, of the widget's watch; around them Today. Each has an intent of its own, which nothing can change. */
    @Test fun eachValueOpensItsWindow() {
        pair(a, b)
        choose(b)
        val id = place()
        for (value in WidgetValue.entries) {
            show(id, value, null, null, null)
            draw(force = true)
            val intent = tapped(cells(id).single())
            assertEquals(ComponentName(app, WidgetWindowActivity::class.java), intent.component)
            assertTrue("$value", intent.filterEquals(WidgetWindowActivity.intent(app, value, WatchIds.of(b), id)))
            assertTrue("the rest of it", tapped(around(id)).filterEquals(TodayOpen.intent(app, TodayOpen.Page.TODAY, WatchIds.of(b))))
        }
        val all = WidgetValue.entries.flatMap { v -> listOf(null, "gshock-a", "gshock-b").flatMap { w -> listOf(7, 8).flatMap { id -> listOf(listOf(v), WidgetValue.entries, WidgetValue.entries.reversed()).map { WidgetWindowActivity.pending(app, v, w, id, it) } } } }
        assertEquals("one each", all.size, all.toSet().size)
        assertTrue(all.all { shadowOf(it).flags and android.app.PendingIntent.FLAG_IMMUTABLE != 0 })
    }

    /**
     * One on the home screen from before the update has the picture and the taps of the old version: Android asks for a new
     * one after an update ([HomeWidgetProvider.onUpdate]), and it is drawn although nothing it shows changed.
     */
    @Test fun oneAlreadyPlacedGetsTheNewTapAfterAnUpdate() {
        store(a, 6420, 452)
        val id = place()
        LocalDataStorage.put(app, HomeWidgetValues.PREFIX + id, "steps,nothing,nothing,nothing")
        draw(force = true)
        manager.updateAppWidget(id, android.widget.RemoteViews(app.packageName, R.layout.widget_start))
        assertTrue("the old picture", cells(id).isEmpty())
        val end = java.util.concurrent.CountDownLatch(1)
        HomeWidget.answer(app, force = true) { end.countDown() }
        assertTrue(end.await(10, java.util.concurrent.TimeUnit.SECONDS))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(ComponentName(app, WidgetWindowActivity::class.java), tapped(cells(id).single()).component)
        val update = java.io.File("src/main/java/io/github/excusemi/pulsesquared/widget/HomeWidget.kt").readText().substringAfter("override fun onUpdate(").substringBefore("override fun")
        assertTrue("Android's question is answered so", "answer(context, force = true)" in update)
    }

    @Test fun aRemovedWidgetTakesItsChoiceAlong() {
        HomeWidgetValues.set(app, 7, other)
        HomeWidgetValues.set(app, 8, other)
        HomeWidgetProvider().onDeleted(app, intArrayOf(7))
        assertNull(stored(7))
        assertEquals(other, HomeWidgetValues.spots(app, 8))
    }

    /** Android's restore on another phone: the choices wait, and follow their widgets to the new ids, also where the numbers overlap. */
    @Test fun restoredWidgetsKeepTheirChoice() {
        val kv = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(app)
        val third = listOf(WidgetValue.HRV, null, null, null)
        LocalDataStorage.put(app, HomeWidgetValues.PREFIX + 1, HomeWidgetValues.text(other))
        LocalDataStorage.put(app, HomeWidgetValues.PREFIX + 2, HomeWidgetValues.text(third))
        HomeWidgetValues.aside(kv)
        assertEquals("a new widget with the old number has the standard", HomeWidgetValues.DEFAULT, HomeWidgetValues.spots(app, 1))
        HomeWidgetProvider().onRestored(app, intArrayOf(1, 2, 3), intArrayOf(2, 3, 4))
        assertEquals(listOf(HomeWidgetValues.DEFAULT, other, third, HomeWidgetValues.DEFAULT), (1..4).map { HomeWidgetValues.spots(app, it) })
        assertEquals("none waits any more", emptyList<String>(), kv.keys().filter { it.startsWith(HomeWidgetValues.ASIDE) })
    }

    /** The launcher's restore on a phone where the app has widgets of its own: theirs are not given away. */
    @Test fun aRestoreNeverTakesTheChoiceOfAWidgetHere() {
        LocalDataStorage.put(app, HomeWidgetValues.PREFIX + 5, HomeWidgetValues.text(other))
        HomeWidgetValues.restored(app, intArrayOf(5), intArrayOf(9), here = setOf(5, 9))
        assertEquals(other, HomeWidgetValues.spots(app, 5))
        assertEquals(HomeWidgetValues.DEFAULT, HomeWidgetValues.spots(app, 9))
        // Not here: the same one under its new number.
        HomeWidgetValues.restored(app, intArrayOf(5), intArrayOf(10), here = setOf(10))
        assertNull(stored(5))
        assertEquals(other, HomeWidgetValues.spots(app, 10))
    }

    /** They mean nothing on another phone: a backup does not carry them. */
    @Test fun theChoicesStayOutOfABackup() {
        for (key in listOf(HomeWidgetValues.PREFIX + 7, HomeWidgetValues.ASIDE + 7))
            assertEquals(io.github.excusemi.pulsesquared.backup.ExportRules.Verdict.LEFT_OUT, io.github.excusemi.pulsesquared.backup.ExportRules.verdict(key, "steps,nothing,nothing,nothing"))
    }

    @Test fun theNamesOfPlacedOnes() {
        assertEquals(listOf(WidgetForm.NARROW, WidgetForm.SQUARE, WidgetForm.WIDE, WidgetForm.WIDE), listOf(78 to 224, 172 to 224, 290 to 110, 276 to 220).map { WidgetForm.of(it.first, it.second) })
        assertEquals(listOf(1, null, 2), WidgetForm.numbers(listOf(WidgetForm.NARROW, WidgetForm.SQUARE, WidgetForm.NARROW)))
        val one = place()
        val two = place(HomeWidgetSquareProvider::class.java)
        assertEquals(listOf(one to WidgetForm.NARROW, two to WidgetForm.SQUARE), HomeWidget.all(app).map { it.id to it.form })
        assertTrue(HomeWidget.all(app).all { it.width > 0 && it.height > 0 })
    }

    /** What a screen reader says of each value, and the page behind each one's window, as a tap on Today's cards. */
    @Test fun whatEachValueSaysAndWhereItLeads() {
        store(a, 6420, 452)
        val id = place()
        show(id, WidgetValue.STEPS, WidgetValue.STRAIN, WidgetValue.HRV, null)
        draw()
        assertEquals(listOf("Steps: 6,420", "Strain: no value", "Heart rate variability: no value"), cells(id).map { it.contentDescription.toString() })
        val all = TodayOpen.Page.entries.flatMap { p -> listOf(null, "gshock-a", "gshock-b").map { TodayOpen.pending(app, p, it) } }
        assertEquals("one each", all.size, all.toSet().size)
        assertTrue(all.all { shadowOf(it).flags and android.app.PendingIntent.FLAG_IMMUTABLE != 0 })
        val opens = WidgetValue.entries.associate { it to it.opens }
        assertEquals("a tap on Today's cards", mapOf(WidgetValue.RECOVERY to TodayOpen.Page.SLEEP, WidgetValue.SLEEP to TodayOpen.Page.SLEEP, WidgetValue.SCORE to TodayOpen.Page.SLEEP,
            WidgetValue.HRV to TodayOpen.Page.SLEEP, WidgetValue.READINESS to TodayOpen.Page.SLEEP, WidgetValue.HEART to TodayOpen.Page.HEART, WidgetValue.RESTING to TodayOpen.Page.HEART,
            WidgetValue.STEPS to TodayOpen.Page.STEPS, WidgetValue.STRAIN to TodayOpen.Page.CARDIO), opens)
    }

    /** The watch the widget was drawn for opens, also by the id it was drawn with. */
    @Test fun aTapOnAValueOpensItsWatch() {
        pair(a, b)
        TodayOpen.onIntent(app, TodayOpen.intent(app, TodayOpen.Page.STEPS, WatchIds.of(b)))
        assertEquals(b, OpenedWatch.address.value)
        assertEquals(TodayOpen.Page.STEPS, TodayOpen.asked.value)
        TodayOpen.consumed()
        assertNull(TodayOpen.asked.value)
    }

    /** Android ended the app after a tap and the person comes back: the used tap opens nothing and switches no watch; a tap now does. */
    @Test fun aUsedTapDoesNotComeBack() {
        pair(a, b)
        OpenedWatch.open(a, byPerson = true)
        TodayOpen.consumed()
        fun tap() = TodayOpen.intent(app, TodayOpen.Page.STEPS, WatchIds.of(b))
        TodayOpen.onCreate(app, tap(), android.os.Bundle())
        TodayOpen.onCreate(app, tap().addFlags(android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY), null)
        TodayOpen.onCreate(app, null, null)
        assertNull(TodayOpen.asked.value)
        assertEquals(a, OpenedWatch.address.value)
        // The app was not running, or runs: Android gives a tap to a made one, or to one it makes again, as a new intent.
        TodayOpen.onCreate(app, tap(), null)
        assertEquals(TodayOpen.Page.STEPS, TodayOpen.asked.value)
        assertEquals(b, OpenedWatch.address.value)
        TodayOpen.consumed()
        TodayOpen.onIntent(app, tap())
        assertEquals(TodayOpen.Page.STEPS, TodayOpen.asked.value)
        TodayOpen.consumed()
        val main = java.io.File("src/main/java/io/github/excusemi/pulsesquared/MainActivity.kt").readText()
        val made = main.substringAfter("override fun onCreate(").substringBefore("setContent")
        assertTrue("the activity's start", "TodayOpen.onCreate(this, intent, savedInstanceState)" in made && "TodayOpen.onIntent" !in made)
        assertTrue("a new intent", "TodayOpen.onIntent(this, intent)" in main.substringAfter("override fun onNewIntent(").substringBefore("override fun onCreate("))
    }

    private fun values(i: android.content.Intent) = i.getStringArrayExtra("widget_window_values")!!.toList()

    /** A tap brings the values that stand on that widget, in its order: of each its own, also of two alike, and after a change the new ones. */
    @Test fun aTapBringsTheValuesOfItsWidget() {
        store(a, 6420, 452)
        val one = place()
        val alike = place()
        val other = place()
        show(other, null, WidgetValue.STRAIN, null, WidgetValue.STEPS)
        draw(force = true)
        // So small a widget leaves the heart rate out.
        val taps = listOf(one, alike).map { id -> cells(id).map(::tapped) }
        for (t in taps) assertEquals(List(3) { listOf("recovery", "sleep", "steps") }, t.map(::values))
        assertEquals("each its own", 6, taps.flatten().map { it.data }.toSet().size)
        assertEquals(List(2) { listOf("strain", "steps") }, cells(other).map { values(tapped(it)) })
        val before = cells(one)
        show(one, WidgetValue.STEPS, WidgetValue.HRV, null, null)
        draw()
        assertEquals(List(2) { listOf("steps", "hrv") }, cells(one).map { values(tapped(it)) })
        assertEquals("the picture before it keeps its own", listOf("recovery", "sleep", "steps"), values(tapped(before.last())))
        assertEquals(listOf("recovery", "sleep", "steps"), values(tapped(cells(alike).first())))
    }

    /** Every size of a widget's picture has the same few targets: Android is asked for each once, of each widget. */
    @Test fun eachTargetIsMadeOnceForAPicture() {
        store(a, 6420, 452)
        place()
        show(place(HomeWidgetSquareProvider::class.java), WidgetValue.STEPS, WidgetValue.STRAIN, null, null)
        val asked = mutableListOf<Any?>()
        val window = HomeWidget.window
        val today = HomeWidget.today
        HomeWidget.window = { c, value, watch, id, among -> asked += Triple(value, id, among); window(c, value, watch, id, among) }
        HomeWidget.today = { c, watch -> asked += null; today(c, watch) }
        try { draw(force = true) } finally { HomeWidget.window = window; HomeWidget.today = today }
        assertEquals(HomeWidgetValues.DEFAULT.toSet() + WidgetValue.STRAIN + null, asked.map { (it as? Triple<*, *, *>)?.first }.toSet())
        assertEquals("once each", asked.distinct(), asked)
    }

    /** The page says when one value gives way: too low, and too narrow whatever its height. */
    @Test fun whenAValueGivesWay() {
        assertEquals(listOf(3, 3, 4), listOf(50 to 300, 57 to 118, 57 to 150).map { WidgetSize.of(it.first, it.second).most })
        for ((language, words) in mapOf("en" to listOf("low", "narrow"), "nl" to listOf("lage", "smalle"), "de" to listOf("niedriges", "schmales"))) {
            val c = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(language)) })
            words.forEach { assertTrue("$language $it", it in c.getString(R.string.homewidget_low, "x")) }
        }
    }

    /** From Android 12 on a held widget offers its page, and placing one asks nothing; before, there is no page to get in the way. */
    @Test fun theDeclarationsByVersion() {
        for (f in listOf("home_widget", "home_widget_square")) {
            fun attributes(dir: String) = Regex("""(android:\w+)="([^"]*)"""").findAll(java.io.File("src/main/res/$dir/$f.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
            val old = attributes("xml")
            val new = attributes("xml-v31")
            assertFalse("android:configure" in old)
            assertEquals("reconfigurable|configuration_optional", new["android:widgetFeatures"])
            assertEquals(HomeWidgetChoiceActivity::class.java.name, new["android:configure"])
            assertEquals("the rest is the same", old, new - "android:configure" - "android:widgetFeatures")
        }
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
        assertEquals(TodayOpen.Page.TODAY, TodayOpen.asked.value)
        TodayOpen.consumed()
        TodayOpen.onIntent(app, intent)
        assertNull("the same intent again", TodayOpen.asked.value)
    }

    /** Android calls it by no clock, and offers it for the home screen only. */
    @Test fun itsDeclaration() {
        val info = manager.installedProviders.firstOrNull { it.provider.className == HomeWidgetProvider::class.java.name }
        val xml = java.io.File("src/main/res/xml/home_widget.xml").readText()
        assertTrue("updatePeriodMillis=\"0\"" in xml && "widgetCategory=\"home_screen|not_keyguard\"" in xml)
        info?.let { assertEquals(0, it.updatePeriodMillis) }
    }

    /** Exactly [up] have a link now. */
    private fun links(vararg up: String, held: Boolean = true) = HomeWidget.link.follow(up.toSet(), held)
    /** The Bluetooth sign at [id]: true connected, false crossed out, null none. */
    private fun sign(id: Int): Boolean? {
        val v = shadowOf(manager).getViewFor(id)
        val shown = listOf(R.id.widget_link, R.id.widget_link_small).map { v.findViewById<android.widget.ImageView>(it) }.singleOrNull { it.visibility == android.view.View.VISIBLE } ?: return null
        // Being drawn on another thread right now: shown already, its picture not set yet.
        val picture = shown.drawable ?: return null
        return when (shadowOf(picture).createdFromResId) {
            R.drawable.ic_widget_link -> true
            R.drawable.ic_widget_link_off -> false
            else -> error("another picture")
        }
    }
    private fun says(id: Int) = shadowOf(manager).getViewFor(id).findViewById<android.view.View>(R.id.widget_root).contentDescription.toString()

    /** The sign is of the watch the widget shows, and only its own change draws again. */
    @Test fun theSignIsOfTheShownWatch() {
        store(a, 6420, 452)
        val id = place()
        draw(force = true)
        assertNull("no watch paired", sign(id))
        assertFalse("onnected" in says(id))
        pair(a, b)
        choose(b)
        links(a)
        assertTrue(draw())
        assertEquals("the other one is connected", false, sign(id))
        assertTrue(says(id), says(id).endsWith("Not connected"))
        links(a, b)
        assertTrue(draw())
        assertEquals(true, sign(id))
        assertTrue(says(id), says(id).endsWith(". Connected"))
        assertFalse(draw())
        links(b)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(WidgetLink.GRACE_MS))
        assertFalse("the other one went", draw())
        links(held = true)
        assertFalse("a short drop", draw())
        links(b)
        assertFalse(draw())
        links(held = false)
        assertTrue(draw())
        assertEquals(false, sign(id))
    }

    private fun untilSign(id: Int, what: Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (sign(id) == what) return
            assertTrue("never $what", System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    /** A link that went while the app is kept running: nothing else happens, and after a minute the sign says so. */
    @Test fun aRealDropShowsAfterAMinute() {
        pair(a)
        val id = place()
        val waits = kotlinx.coroutines.channels.Channel<Long>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val over = kotlinx.coroutines.channels.Channel<Unit>()
        HomeWidget.pause = { waits.trySend(it); over.receive() }
        try {
            LinkKeeper.companionBound = true
            HomeWidget.install(app)
            PerWatch.linkUp(a)
            untilSign(id, true)
            PerWatch.linkDown(a)
            val ms = runBlocking { kotlinx.coroutines.withTimeout(10_000) { waits.receive() } }
            assertEquals(WidgetLink.GRACE_MS, ms)
            assertEquals("not before", true, sign(id))
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))
            runBlocking { over.send(Unit) }
            untilSign(id, false)
        } finally {
            HomeWidget.pause = { kotlinx.coroutines.delay(it) }
        }
    }

    private fun dropAlarm() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .singleOrNull { shadowOf(it.operation).savedIntent.action == HomeWidgetProvider.LINK_OVER }
    private fun <T> soon(what: String, value: () -> T?): T {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            value()?.let { return it }
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    /** Android ends the companion service 5 s after the watch went: the minute goes on, with an alarm for an app that ends too. */
    @Test fun aServiceThatEndsAfterADropKeepsTheMinute() {
        pair(a)
        val id = place()
        HomeWidget.pause = { kotlinx.coroutines.awaitCancellation() }
        try {
            val companion = org.robolectric.Robolectric.buildService(io.github.excusemi.pulsesquared.pairing.GShockCompanionDeviceService::class.java).create()
            assertTrue(LinkKeeper.companionBound)
            HomeWidget.install(app)
            PerWatch.linkUp(a)
            untilSign(id, true)
            assertNull("no drop, no alarm", dropAlarm())
            val dropped = android.os.SystemClock.elapsedRealtime()
            PerWatch.linkDown(a)
            val alarm = soon("no alarm after the drop") { dropAlarm() }
            assertEquals("the phone is not woken", AlarmManager.ELAPSED_REALTIME, alarm.type)
            assertEquals(dropped + WidgetLink.GRACE_MS, alarm.triggerAtMs)
            companion.destroy()
            assertFalse(LinkKeeper.companionBound)
            org.robolectric.Robolectric.buildService(io.github.excusemi.pulsesquared.services.LinkForegroundService::class.java).create().destroy()
            place()
            assertFalse(draw())
            assertEquals("still in its minute", true, sign(id))

            PerWatch.linkUp(a)
            soon("the alarm stays with the watch back") { Unit.takeIf { dropAlarm() == null } }
            assertEquals(true, sign(id))

            LinkKeeper.companionBound = true
            PerWatch.linkDown(a)
            soon("no alarm after the second drop") { dropAlarm() }
            LinkKeeper.companionBound = false
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(WidgetLink.GRACE_MS))
            HomeWidgetProvider().onReceive(app, android.content.Intent(HomeWidgetProvider.LINK_OVER))
            untilSign(id, false)
        } finally {
            HomeWidget.pause = { kotlinx.coroutines.delay(it) }
        }
    }

    @Test fun withoutAWidgetADropSetsNoAlarm() {
        pair(a)
        val waits = kotlinx.coroutines.channels.Channel<Long>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        HomeWidget.pause = { waits.trySend(it); kotlinx.coroutines.awaitCancellation() }
        try {
            LinkKeeper.companionBound = true
            HomeWidget.install(app)
            PerWatch.linkUp(a)
            soon("the link is not followed") { Unit.takeIf { HomeWidget.link.connected(a) } }
            PerWatch.linkDown(a)
            runBlocking { kotlinx.coroutines.withTimeout(10_000) { waits.receive() } }
            assertNull(dropAlarm())
        } finally {
            HomeWidget.pause = { kotlinx.coroutines.delay(it) }
        }
    }

    /** The app's own following: a link shows at once, and with nothing that keeps the app running its end too. */
    @Test fun theAppFollowsTheLinks() {
        pair(a)
        val id = place()
        fun until(what: Boolean) = untilSign(id, what)
        LinkKeeper.companionBound = true
        HomeWidget.install(app)
        until(false)
        PerWatch.linkUp(a)
        until(true)
        PerWatch.linkDown(a)
        Thread.sleep(300)
        assertEquals("a drop waits", true, sign(id))
        PerWatch.linkUp(a)
        LinkKeeper.companionBound = false
        until(true)
        Thread.sleep(300)
        PerWatch.linkDown(a)
        until(false)
        PerWatch.visitStarted(a)
        until(true)
        PerWatch.visitEnded(a)
        until(false)
    }

    /** A tap opens the small window, and the process goes to another language for a moment: the widget does not. */
    @Test fun theWidgetKeepsTheAppsLanguage() {
        val m = app.getSystemService(android.app.LocaleManager::class.java)
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowLocaleManager>(m).setCallerAsInstallerForPackage(app.packageName)
        val plain = (app as android.content.ContextWrapper).baseContext.resources
        @Suppress("DEPRECATION")
        fun process(tags: String) = plain.updateConfiguration(
            android.content.res.Configuration(plain.configuration).apply { setLocales(android.os.LocaleList.forLanguageTags(tags)) }, plain.displayMetrics)
        val before = plain.configuration.locales.toLanguageTags()
        store(a, steps = 4321, sleep = 400)
        place()
        try {
            // The phone is in English here (Robolectric's own): Automatic, then Dutch, then English chosen.
            for (chosen in listOf("", "nl", "en")) {
                m.applicationLocales = android.os.LocaleList.forLanguageTags(chosen)
                io.github.excusemi.pulsesquared.i18n.AppLanguage.changed()
                process(chosen.ifEmpty { "en-US" })
                draw()
                for (now in listOf("de", "nl-BE", "en-US", "nl")) {
                    process(now)
                    assertFalse("app in '$chosen', process in $now", draw())
                }
            }
        } finally {
            m.applicationLocales = android.os.LocaleList.getEmptyLocaleList()
            io.github.excusemi.pulsesquared.i18n.AppLanguage.changed()
            process(before)
        }
    }
}
