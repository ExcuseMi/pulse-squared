package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.ui.settings.phoneRows
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The Phone card reads the latest state of each source from the events; Recent words for each kind. */
class PhoneStatusTest {
    private var now = 1_000L

    @Before fun setUp() { Events.install(null, Executor { it.run() }); Events.clear(); Events.clock = { now++ }; Events.sink = {} }
    @After fun reset() { Events.clear(); Events.clock = System::currentTimeMillis; Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) } }

    private fun area(name: String, inside: Boolean) = mapOf(PhoneEventKinds.AREA to EventField(name), PhoneEventKinds.INSIDE to EventField(inside))

    /** Home's last event no longer among the kept ones (a long day at home): the kept state still says Yes. */
    @Test fun homeFromTheKeptStateWhenItsEventIsGone() {
        PhoneFacts.post(EventKind.HOME_ENTERED, mapOf(PhoneEventKinds.AT_HOME to EventField(true)))
        val context = Events.context.value
        Events.clear()
        PhoneFacts.post(EventKind.DRIVING_STOPPED, emptyMap())
        assertEquals(null, PhoneStatus.of(Events.query()).atHome)
        val rows = phoneRows(PhoneStatus.of(Events.query(), context)).toMap()
        assertEquals("Yes", rows["At home"])
        assertEquals("No", rows["Driving"])
    }

    @Test fun theCardShowsTheLatestStates() {
        assertEquals(List(7) { null }, phoneRows(PhoneStatus.of(Events.query())).map { it.second })
        PhoneFacts.post(EventKind.DRIVING_STARTED, emptyMap())
        PhoneFacts.post(EventKind.DRIVING_STOPPED, emptyMap())
        PhoneFacts.post(EventKind.SLEEP_STARTED, mapOf(PhoneEventKinds.BASIS to EventField(SleepDetector.BASIS_PHONE)))
        PhoneFacts.post(EventKind.HOME_LEFT, mapOf(PhoneEventKinds.AT_HOME to EventField(false)))
        PhoneFacts.post(EventKind.AREA_ENTERED, area("Work", true))
        PhoneFacts.post(EventKind.AREA_ENTERED, area("Gym", true))
        PhoneFacts.post(EventKind.AREA_LEFT, area("Gym", false))
        PhoneFacts.post(EventKind.DND_CHANGED, PhoneSignals.dnd(2)!!)
        PhoneFacts.post(EventKind.CHARGING_CHANGED, PhoneSignals.charging(2))
        PhoneFacts.post(EventKind.PHONE_BATTERY_CHANGED, mapOf(PhoneEventKinds.LEVEL to EventField(80L)))
        val rows = phoneRows(PhoneStatus.of(Events.query())).toMap()
        assertEquals("No", rows["Driving"])
        assertEquals("Yes", rows["Asleep"])
        assertEquals("No", rows["At home"])
        assertEquals("Work", rows["In an area"])
        assertEquals("priority only", rows["Do Not Disturb"])
        assertEquals("Yes, 80%", rows["Charging"])
    }

    @Test fun eachPhoneKindHasItsRecentWords() {
        val cases = listOf(
            EventKind.DRIVING_STARTED to mapOf(PhoneEventKinds.VIA to EventField(DrivingDetector.VIA_CAR)) to "Driving (Android Auto)",
            EventKind.DRIVING_STOPPED to emptyMap<String, EventField>() to "Stopped driving",
            EventKind.PHONE_ACTIVITY_CHANGED to mapOf(PhoneEventKinds.ACTIVITY to EventField("ON_BICYCLE")) to "Now on a bicycle",
            EventKind.SLEEP_STARTED to mapOf(PhoneEventKinds.BASIS to EventField(SleepDetector.BASIS_PHONE)) to "Asleep",
            EventKind.SLEEP_STARTED to mapOf(PhoneEventKinds.BASIS to EventField(SleepDetector.BASIS_HEART_RATE)) to "Asleep (phone and heart rate)",
            EventKind.SLEEP_STOPPED to mapOf(PhoneEventKinds.CONFIDENCE to EventField(10L)) to "Awake",
            EventKind.SLEEP_STOPPED to mapOf(PhoneEventKinds.MINUTES to EventField(425L)) to "Awake, slept 7 h 05",
            EventKind.SLEEP_STOPPED to mapOf(PhoneEventKinds.BASIS to EventField(AwakeSigns.BASIS_WATCH_BUTTON)) to "Awake (watch button)",
            EventKind.SLEEP_STOPPED to mapOf(PhoneEventKinds.BASIS to EventField(AwakeSigns.BASIS_PHONE_USED)) to "Awake (phone in use)",
            EventKind.SLEEP_STOPPED to mapOf(PhoneEventKinds.BASIS to EventField(AwakeSigns.BASIS_WATCH_STEPS)) to "Awake (steps on the watch)",
            EventKind.HOME_ENTERED to mapOf(PhoneEventKinds.AT_HOME to EventField(true)) to "Arrived home",
            EventKind.HOME_LEFT to mapOf(PhoneEventKinds.AT_HOME to EventField(false)) to "Left home",
            EventKind.AREA_ENTERED to area("Work", true) to "Arrived at Work",
            EventKind.AREA_LEFT to area("Work", false) to "Left Work",
            EventKind.DND_CHANGED to PhoneSignals.dnd(1)!! to "Do Not Disturb off",
            EventKind.DND_CHANGED to PhoneSignals.dnd(3)!! to "Do Not Disturb on (total silence)",
            EventKind.CHARGING_CHANGED to PhoneSignals.charging(1) to "Phone charging (mains)",
            EventKind.CHARGING_CHANGED to PhoneSignals.charging(0) to "Phone not charging",
            EventKind.PHONE_BATTERY_CHANGED to mapOf(PhoneEventKinds.LEVEL to EventField(30L)) to "Phone battery 30%",
        )
        for ((kf, words) in cases) {
            val e = Events.emit(kf.first, io.github.excusemi.pulsesquared.events.Actor.phone(), kf.second, watch = "")!!
            assertEquals(words, EventText.line(e))
        }
    }
}
