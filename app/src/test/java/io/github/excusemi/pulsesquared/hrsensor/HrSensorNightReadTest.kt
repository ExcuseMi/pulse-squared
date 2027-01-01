package io.github.excusemi.pulsesquared.hrsensor

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A health read that brought a night is kept for the watch that was read, with when that night ended. */
@RunWith(RobolectricTestRunner::class)
class HrSensorNightReadTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test fun theNightReadIsKeptForTheWatchThatWasReadNotTheOneOnScreen() {
        val at = LocalDateTime.of(2026, 12, 4, 7, 30)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val e = Event("r1", EventKind.WATCH_HEALTH_READ_DONE, Actor.app("Background health"), ms, "UTC", watch = "gshock-bbbbbbbbbbbb",
            fields = mapOf(EventText.NIGHT_DATE to EventField("2026-12-04")))
        HrSensor.seenForTest(app, e)
        val read = HrSensor.nightReadAt(app, "gshock-bbbbbbbbbbbb")
        assertEquals(at, read?.at)
        // No record in memory: the night counts from the start of its date.
        assertEquals(LocalDate.of(2026, 12, 4).atStartOfDay(), read?.ended)
        assertEquals(NightGuard.NightRead(at, LocalDate.of(2026, 12, 4).atStartOfDay()), read)
        assertNull("another watch's night is not this one's", HrSensor.nightReadAt(app, "gshock-aaaaaaaaaaaa"))
    }

    private fun withNight(date: LocalDate, woke: LocalDateTime?) = org.avmedia.gshockapi.model.StepCounterData(
        hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = 12,
        h5600 = org.avmedia.gshockapi.model.H5600HealthData(sleep = org.avmedia.gshockapi.model.SleepData(
            org.avmedia.gshockapi.model.SleepNight(date = date, zoneQuarterHours = 4, sleepScore = 60, rechargeStatus = 4, rechargeLevel = 50,
                fellAsleep = null, wokeUp = woke, totalSleepMinutes = 420, deepMinutes = 60, lightMinutes = 250, remMinutes = 90,
                awakeMinutes = 20, heartRateNight = 55, heartRateBaseline = 56, heartRateVariability = 40, breathingRate = 15f,
                breathingBaseline = 15f, heartRateVariabilityBaseline = 42), emptyList(), emptyList(), null)),
    )

    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun aNightReadByAnyReadIsKeptOnceNotOnlyTheBackgroundReadsEvent() {
        // The Health screen's read brought the night at 09:36 (the background read's event named no night).
        val woke = LocalDateTime.of(2026, 12, 5, 9, 20)
        val read = LocalDateTime.of(2026, 12, 5, 9, 36)
        HrSensor.stored(app, withNight(LocalDate.of(2026, 12, 5), woke), "gshock-cccccccccccc", ms(read))
        assertEquals(NightGuard.NightRead(read, woke), HrSensor.nightReadAt(app, "gshock-cccccccccccc"))
        // The same record in a later read: still read at 09:36.
        HrSensor.stored(app, withNight(LocalDate.of(2026, 12, 5), woke), "gshock-cccccccccccc", ms(read.plusMinutes(3)))
        assertEquals(NightGuard.NightRead(read, woke), HrSensor.nightReadAt(app, "gshock-cccccccccccc"))
        // A read without a night keeps it.
        HrSensor.stored(app, org.avmedia.gshockapi.model.StepCounterData(hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = 30),
            "gshock-cccccccccccc", ms(read.plusMinutes(5)))
        assertEquals(NightGuard.NightRead(read, woke), HrSensor.nightReadAt(app, "gshock-cccccccccccc"))
    }

    /** Each start left one more follower; 64 of them waiting for a write held every thread the writes need. */
    @Test fun startingAgainLeavesOneFollower() = kotlinx.coroutines.runBlocking {
        val followers = (io.github.excusemi.pulsesquared.events.Events.live as kotlinx.coroutines.flow.MutableSharedFlow<Event>).subscriptionCount
        suspend fun settled(): Int {
            var last = -1
            while (followers.value != last) { last = followers.value; kotlinx.coroutines.delay(300) }
            return last
        }
        HrSensor.load(app)
        val one = settled()
        repeat(70) { HrSensor.load(app) }
        assertEquals(one, settled())
    }
}
