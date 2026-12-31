package io.github.excusemi.pulsesquared.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HourProfiles
import io.github.excusemi.pulsesquared.history.HistoryTestData
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.history.StoredHealth
import io.github.excusemi.pulsesquared.ui.health.HealthState
import io.github.excusemi.pulsesquared.ui.health.withStored
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.ui.today.USUAL_DAYS
import io.github.excusemi.pulsesquared.watch.WatchIds
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The small window's numbers are the ones Today shows of the same stored days. */
@RunWith(RobolectricTestRunner::class)
class WidgetWindowValuesTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val watch = WatchIds.of("AA:BB:CC:00:00:03")
    private val now = MadeUpDays.now

    @Before fun start() { WidgetWindow.clock = { now } }
    @After fun end() { WidgetWindow.clock = LocalDateTime::now }

    private fun window(day: DayRow): TodayUi = runBlocking(Dispatchers.IO) {
        val dao = HistoryDb.forWatch(app, watch).dao()
        dao.putDay(day)
        WidgetWindow.of(app, watch, WidgetValue.STEPS).first { it.today.days.any { d -> d == day } }.today
    }

    @Test fun theDistanceIsTodaysOwn() {
        val day = DayRow(MadeUpDays.today.toString(), steps = 10_000)
        // The watch's own where it fits the steps, else worked out from them, as Today does.
        for ((metres, km) in listOf(7000 to 7.0f, 9500 to 7.3f, 3000 to 7.3f, null to 7.3f)) assertEquals("$metres", km, window(day.copy(distanceM = metres)).distanceKm!!, 0.001f)
        assertEquals(null, window(DayRow(MadeUpDays.today.toString(), kcal = 900)).distanceKm)
    }

    @Test fun everyNumberIsTodaysOwn() {
        runBlocking(Dispatchers.IO) { MadeUpDays.store(HistoryDb.forWatch(app, watch).dao()) }
        LastReadStore.save(app, HistoryTestData.transfer(at = now), watch)
        val here = runBlocking(Dispatchers.IO) { WidgetWindow.of(app, watch, WidgetValue.STEPS).first { it.today.hours.isNotEmpty() }.today }
        // Today, from the same stores by its own way.
        val today = runBlocking { withContext(Dispatchers.IO) {
            val dao = HistoryDb.forWatch(app, watch).dao()
            val stored = StoredHealth.stepData(dao.allDays(), LastReadStore.load(app, watch), now, hrOfDay = dao::hrSlotsOf) { dao.hoursOf(it) }!!
            TodayModel.of(HealthState().withStored(stored), null, dao.allNights(), null, dao.allDays(), now, dao.watchHoursFrom(MadeUpDays.today.minusDays(31).toString()).first(),
                restSource = io.github.excusemi.pulsesquared.history.RestHrSources.of(app, watch))
        } }
        fun numbers(u: TodayUi) = listOf(u.steps, u.goal, u.distanceKm, u.kcal, u.activeMin, u.hrRest, u.hrMin, u.hrMax, u.lastNight, u.lastNightVsUsual, u.days,
            HourProfiles.of(u.hours, MadeUpDays.today, USUAL_DAYS)?.average)
        numbers(today).forEachIndexed { i, v -> assertNotNull("$i", v); assertEquals("$i", v, numbers(here)[i]) }
    }
}
