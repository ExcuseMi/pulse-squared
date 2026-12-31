package io.github.excusemi.pulsesquared.battery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugins.WatchFacts
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.ModelCaps
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The app's own events, sends and battery readings reach the day counts of the right watch. */
@RunWith(RobolectricTestRunner::class)
class WatchUseEventsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val address = "AA:BB:CC:DD:EE:51"
    private val watch get() = WatchIds.of(address)
    private val zone = ZoneId.systemDefault()
    private val date = LocalDate.of(2026, 11, 20)
    private fun at(h: Int) = date.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
    private fun stored(w: String = watch) = DayUseStore(AppStores.watchStore(context)).load(w)
    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) { check(System.currentTimeMillis() < end) { "not in time: $what" }; Thread.sleep(20) }
    }

    @Before fun start() { WatchUse.install(context); Thread.sleep(200) }
    @After fun clock() { Events.clock = System::currentTimeMillis }

    private fun connected(on: Boolean, w: String = watch) = Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(w), mapOf(EventText.CONNECTED to EventField(on)), watch = w)
    private fun day(now: Int) = WatchUse.of(context).days(watch, at(now)).days.firstOrNull { it.date == date.toString() }

    /** As the app sends them: the connection as the event handler does, the settings as a write of the app does. */
    @Test fun theAppsEventsReachTheDay() {
        Events.clock = { at(8) }
        connected(true)
        WatchFacts.settingsWritten(watch, mapOf(HrSensor.KEY to HrSensor.ALWAYS, "auto_light" to true, "light_duration" to "long"))
        until("the settings") { WatchUse.settings(Events.context.value, watch) == UseSettings(true, true, true) }
        until("the link") { (day(9)?.connected ?: 0) == 60 }
        Events.clock = { at(12) }
        WatchFacts.settingsWritten(watch, mapOf(HrSensor.KEY to "night"))
        connected(false)
        // Events come one after the other: once a later one of another watch counted, that end did. Asked for 14:00 before it, the
        // link would count as up until then.
        val other = WatchIds.of("AA:BB:CC:DD:EE:53")
        connected(true, other)
        until("the event after it") { WatchUse.of(context).days(other, at(13)).days.any { it.connected > 0 } }
        until("the link's end") { day(14)?.connected == 4 * 60 }
        until("the write") { day(14)?.hrKnown == 4 * 60 }
        WatchUse.onBattery(context, watch, at(14))
        val d = stored().days.single { it.date == date.toString() }
        assertEquals(UseDay(date.toString(), connected = 240, buzzes = 0, hrKnown = 360, hrAlways = 240, lightKnown = 360, lightOn = 360, longKnown = 360, longOn = 360), d)
    }

    /**
     * The listener comes late: "Always on" written at 8:00 and "At night" at 12:00 are both there before it takes the first.
     * Each event counts with the settings of its own moment.
     */
    @Test fun aLateListenerCountsEachEventWithItsOwnSettings() = late(WatchIds.of("AA:BB:CC:DD:EE:54"))

    private fun late(w: String) {
        val recorder = WatchUse.of(context)
        // The recorder's lock holds the listener at the first event.
        synchronized(recorder) {
            Events.clock = { at(8) }
            connected(true, w)
            WatchFacts.settingsWritten(w, mapOf(HrSensor.KEY to HrSensor.ALWAYS, "auto_light" to true, "light_duration" to "long"))
            Events.clock = { at(12) }
            WatchFacts.settingsWritten(w, mapOf(HrSensor.KEY to "night"))
            connected(false, w)
            connected(true, w + "-after")
        }
        until("the events") { recorder.days(w + "-after", at(13)).days.any { it.connected > 0 } }
        WatchUse.onBattery(context, w, at(14))
        assertEquals(UseDay(date.toString(), connected = 240, buzzes = 0, hrKnown = 360, hrAlways = 240, lightKnown = 360, lightOn = 360, longKnown = 360, longOn = 360),
            stored(w).days.single { it.date == date.toString() })
    }

    @Test fun aBuzzCountsOnlyWhereTheWatchVibrates() {
        val beeper = "AA:BB:CC:DD:EE:52"
        AppStores.watchStore(context).put(WatchIds.of(beeper), ModelCaps.KEY, ModelCaps.encode(mapOf("vibrate" to "0")))
        repeat(3) { WatchUse.buzzed(address) }
        WatchUse.buzzed(beeper); WatchUse.buzzed(null); WatchUse.buzzed("")
        fun buzzes(a: String) = WatchUse.of(context).days(WatchIds.of(a), System.currentTimeMillis()).days.sumOf { it.buzzes }
        assertEquals(3 to 0, buzzes(address) to buzzes(beeper))
        // A battery reading as the app records it writes them.
        WatchBattery.record(context, address, 67, "CASIO GBX-H5600")
        assertEquals(3, stored().days.sumOf { it.buzzes })
        // The watch's data deleted: the counts in memory go too.
        WatchUse.buzzed(address)
        AppStores.watchStore(context).delete(watch, DayUseStore.KEY)
        WatchUse.forget(watch)
        assertEquals(0, buzzes(address))
    }
}
