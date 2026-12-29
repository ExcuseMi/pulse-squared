package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrDayPeak
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhoneFacts
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningStep
import io.github.excusemi.pulsesquared.wakeup.MorningWhat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The timeline's hour, heart rate, oxygen, breathing, alarm and place moments, and its chips. Made-up data. */
class TimelineKindsTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val today = LocalDate.of(2026, 11, 24)
    private val yesterday = today.minusDays(1)
    private val all = TimelineGroup.entries.toSet()
    private val now = at(today.atTime(20, 0))

    private fun at(t: LocalDateTime): Instant = t.atZone(zone).toInstant()
    private fun hours(date: LocalDate, vararg steps: Pair<Int, Int>) = steps.map { (h, s) -> HourRow(date.toString(), h, steps = s) }
    private fun day(date: LocalDate, steps: Int) = DayRow(date.toString(), steps = steps)
    private fun peak(date: LocalDate, bpm: Int, time: LocalTime, samples: Int = 400) = HrDayPeak.of(date.toString(), bpm, time.hour * 60 + time.minute, samples)
    private fun workout(from: LocalDateTime, minutes: Int) = WorkoutRow(startMs = at(from).toEpochMilli(), sport = 1, sportName = "RUNNING", totalSec = minutes * 60)
    private fun spo2(vararg r: Pair<LocalDateTime, Int>) = r.map { (t, p) -> Spo2Row("$t:00", t.toLocalDate().toString(), p) }
    private val night = NightRow(today.toString(), fellAsleep = "${yesterday}T23:10:00", wokeUp = "${today}T07:00:00", totalMin = 440)

    // ---- Most active hour

    @Test fun theBusiestHourWithItsSteps() {
        val h = hours(today, 8 to 900, 12 to 2400, 17 to 1800)
        assertEquals(12 to 2400, TimelineModel.activeHour(day(today, 5100), h))
        val m = TimelineModel.moments(TimelineData(days = listOf(day(today, 5100)), stored = TimelineStored(h)), listOf(today), all, now, zone).single()
        assertEquals(MomentKind.ACTIVE_HOUR, m.kind)
        assertNull("only the hour is known", m.time)
        assertEquals(12, m.hour)
        assertTrue(m.soFar)
        assertEquals(at(today.atTime(13, 0)), m.at)
    }

    @Test fun noBusiestHourWithoutAClearOne() {
        assertNull("quiet day", TimelineModel.activeHour(day(today, 1700), hours(today, 9 to 999, 15 to 701)))
        assertNull("two alike", TimelineModel.activeHour(day(today, 4000), hours(today, 9 to 2050, 15 to 1950)))
        assertNull("1,000 steps in no hour", TimelineModel.activeHour(day(today, 4500), hours(today, 9 to 2100, 15 to 1400)))
        assertNull("no hours", TimelineModel.activeHour(day(today, 9000), emptyList()))
        assertNull("no total", TimelineModel.activeHour(DayRow(today.toString()), hours(today, 9 to 2000)))
    }

    @Test fun theLastHourOfADayStaysOnThatDay() {
        val d = TimelineData(days = listOf(day(yesterday, 1500)), stored = TimelineStored(hours(yesterday, 23 to 1500)))
        val m = TimelineModel.moments(d, listOf(yesterday), all, now, zone).single()
        assertEquals(yesterday, m.date)
        assertEquals(at(today.atStartOfDay()), m.at)
        assertFalse(m.soFar)
        assertEquals(emptyList<Moment>(), TimelineModel.moments(d, listOf(today), all, now, zone))
    }

    // ---- Highest heart rate

    @Test fun theHighestHeartRateHasItsTime() {
        val m = TimelineModel.highestHeart(listOf(peak(yesterday, 131, LocalTime.of(17, 42))), emptyList(), now, zone).single()
        assertEquals(131, m.bpm)
        assertEquals(LocalTime.of(17, 42), m.time)
        assertFalse(m.soFar)
    }

    @Test fun aPeakOfAWorkoutIsNotToldAgain() {
        val run = listOf(workout(yesterday.atTime(18, 0), 30))
        fun shown(t: LocalTime) = TimelineModel.highestHeart(listOf(peak(yesterday, 171, t)), run, now, zone).size
        assertEquals("well before", 1, shown(LocalTime.of(17, 50)))
        assertEquals("its two minutes run into the start", 0, shown(LocalTime.of(17, 59)))
        assertEquals("in it", 0, shown(LocalTime.of(18, 12)))
        assertEquals("just after", 0, shown(LocalTime.of(18, 35)))
        assertEquals("later", 1, shown(LocalTime.of(18, 36)))
    }

    @Test fun aFewSamplesAreNoDay() =
        assertEquals(emptyList<Moment>(), TimelineModel.highestHeart(listOf(peak(today, 88, LocalTime.of(9, 0), samples = 29)), emptyList(), now, zone))

    // ---- Blood oxygen and breathing

    @Test fun theReadingsOfANightAreOneLineOnItsMorning() {
        val r = spo2(yesterday.atTime(23, 50) to 97, today.atTime(3, 0) to 93, today.atTime(6, 40) to 96, today.atTime(12, 0) to 98, today.atTime(12, 20) to 0)
        val d = TimelineData(nights = listOf(night), stored = TimelineStored(spo2 = r))
        val m = TimelineModel.moments(d, listOf(today), setOf(TimelineGroup.BODY), now, zone)
        assertEquals(listOf(LocalTime.of(12, 0), LocalTime.of(6, 40)), m.map { it.time })
        assertEquals(OxygenRun(98, 98, 1, LocalTime.of(12, 0)), m[0].oxygen)
        assertEquals(OxygenRun(93, 97, 3, LocalTime.of(23, 50)), m[1].oxygen)
        assertEquals("nothing of it on the evening before", emptyList<Moment>(), TimelineModel.moments(d, listOf(yesterday), setOf(TimelineGroup.BODY), now, zone))
    }

    @Test fun readingsByDayCloseTogetherAreOneLine() {
        val m = TimelineModel.oxygen(spo2(today.atTime(10, 0) to 97, today.atTime(10, 50) to 95, today.atTime(15, 0) to 98), emptyList(), zone)
        assertEquals(listOf(2, 1), m.map { it.oxygen!!.count })
    }

    @Test fun theBreathingExerciseOfADay() {
        val d = TimelineData(days = listOf(DayRow(today.toString(), breathingAt = "${today}T19:30:00", breathingSec = 180), DayRow(yesterday.toString())))
        val m = TimelineModel.moments(d, listOf(today, yesterday), all, now, zone).single()
        assertEquals(MomentKind.BREATHING to 180, m.kind to m.breathingSec)
    }

    // ---- Wake-up alarm

    private fun morning(date: LocalDate, vararg steps: Pair<LocalTime, MorningWhat>) = Morning(at(date.atTime(7, 0)), steps.map { (t, w) -> MorningStep(at(date.atTime(t)), w) })

    @Test fun anAlarmThatRangWasNotNeededOrWasSkipped() {
        val list = listOf(
            morning(today, LocalTime.of(7, 1) to MorningWhat.BUZZED, LocalTime.of(7, 6) to MorningWhat.PHONE_RANG, LocalTime.of(7, 8) to MorningWhat.UP),
            morning(yesterday, LocalTime.of(6, 50) to MorningWhat.UP, LocalTime.of(7, 0) to MorningWhat.UP_BEFORE),
            morning(today.minusDays(2), LocalTime.of(7, 0) to MorningWhat.SKIPPED_WEEKEND),
        )
        val m = TimelineModel.alarms(list, now, zone)
        assertEquals(listOf(LocalTime.of(7, 1), LocalTime.of(7, 0), LocalTime.of(7, 0)), m.map { it.time })
        assertEquals(list, m.map { it.morning })
    }

    @Test fun aMorningWithNothingToTellOrStillToComeIsLeftOut() {
        val tomorrow = morning(today.plusDays(1), LocalTime.of(7, 0) to MorningWhat.NOT_WRITTEN)
        val onlyAProblem = morning(today, LocalTime.of(7, 0) to MorningWhat.NOT_WRITTEN)
        assertEquals(emptyList<Moment>(), TimelineModel.alarms(listOf(tomorrow, onlyAProblem), now, zone))
        assertEquals(emptyList<Moment>(), TimelineModel.alarms(emptyList(), now, zone))
    }

    // ---- Places

    private fun event(kind: EventKind, t: LocalDateTime, area: String? = null, reason: String? = null) = Event("$kind$t", kind, Actor.phone(), at(t).toEpochMilli(), zone.id, reason = reason,
        fields = area?.let { mapOf(PhoneEventKinds.AREA to EventField(it)) }.orEmpty())
    private fun places(vararg e: Event) = TimelineModel.places(e.toList(), now, zone).sortedBy { it.at }.map { it.kind to it.time }

    @Test fun homeAndAnAreaLeftAndEntered() {
        val m = TimelineModel.places(listOf(
            event(EventKind.HOME_LEFT, today.atTime(8, 0)), event(EventKind.AREA_ENTERED, today.atTime(8, 30), "Library"),
            event(EventKind.AREA_LEFT, today.atTime(12, 0), "Library"), event(EventKind.HOME_ENTERED, today.atTime(12, 30))), now, zone).sortedBy { it.at }
        assertEquals(listOf(null, "Library", "Library", null), m.map { it.place })
        assertEquals(listOf(MomentKind.PLACE_LEFT, MomentKind.PLACE_ENTERED, MomentKind.PLACE_LEFT, MomentKind.PLACE_ENTERED), m.map { it.kind })
    }

    @Test fun aJumpOfTheLocationTakesBothAway() {
        assertEquals(emptyList<Any>(), places(event(EventKind.HOME_LEFT, today.atTime(10, 0)), event(EventKind.HOME_ENTERED, today.atTime(10, 4))))
        assertEquals("the leave that held stays", listOf(MomentKind.PLACE_LEFT to LocalTime.of(10, 6)),
            places(event(EventKind.HOME_LEFT, today.atTime(10, 0)), event(EventKind.HOME_ENTERED, today.atTime(10, 4)), event(EventKind.HOME_LEFT, today.atTime(10, 6))))
        assertEquals("not known yet whether it holds", emptyList<Any>(), places(event(EventKind.HOME_LEFT, today.atTime(19, 55))))
    }

    @Test fun insideAgainAfterARestartOrAnEditIsNoMove() {
        assertEquals(emptyList<Any>(), places(event(EventKind.HOME_ENTERED, today.atTime(9, 0))))
        assertEquals(emptyList<Any>(), places(event(EventKind.AREA_LEFT, today.atTime(9, 0), "Library", PhoneFacts.PLACE_EDITED)))
        assertEquals("told twice", 1, places(event(EventKind.HOME_LEFT, today.atTime(9, 0)), event(EventKind.HOME_LEFT, today.atTime(11, 0))).size)
    }

    // ---- Clock change, chips, the card

    @Test fun theDayTheClockGoesBackKeepsEachMomentsOwnTime() {
        val d = LocalDate.of(2026, 10, 25)
        val later = at(d.atTime(12, 0))
        // 02:30 comes twice: the event knows which, its clock time is the same.
        val second = Instant.parse("2026-10-25T01:30:00Z").toEpochMilli()
        val left = event(EventKind.HOME_LEFT, d.atTime(2, 30)).copy(createdAt = second)
        val data = TimelineData(days = listOf(day(d, 2000)), events = listOf(left),
            stored = TimelineStored(hours(d, 3 to 2000), listOf(peak(d, 120, LocalTime.of(3, 10))), spo2(d.atTime(3, 20) to 97)))
        val m = TimelineModel.moments(data, listOf(d), all, later, zone)
        assertEquals(listOf(MomentKind.ACTIVE_HOUR, MomentKind.OXYGEN, MomentKind.HIGHEST_HEART, MomentKind.PLACE_LEFT), m.map { it.kind })
        assertEquals(listOf(null, LocalTime.of(3, 20), LocalTime.of(3, 10), LocalTime.of(2, 30)), m.map { it.time })
    }

    @Test fun theMissingHourInSpringMovesNothingToAnotherDay() {
        val d = LocalDate.of(2027, 3, 28)
        val m = TimelineModel.moments(TimelineData(days = listOf(day(d, 1500)), stored = TimelineStored(hours(d, 1 to 1500), listOf(peak(d, 110, LocalTime.of(3, 0))))), listOf(d), all, at(d.atTime(12, 0)), zone)
        assertEquals(listOf(d, d), m.map { it.date })
        assertEquals("both at the moment the clock jumped", 1, m.map { it.at }.distinct().size)
    }

    @Test fun onlyTheChosenGroupsAndTheDaysTheyHave() {
        val data = TimelineData(listOf(night), listOf(workout(yesterday.atTime(18, 0), 30)), listOf(day(today.minusDays(5), 8000), day(today.minusDays(6), 300)), heartDays = setOf(today.minusDays(9).toString()))
        fun dates(vararg g: TimelineGroup) = TimelineModel.dates(data, g.toSet(), now, zone)
        assertEquals(listOf(today, yesterday), dates(TimelineGroup.SLEEP))
        assertEquals(listOf(yesterday), dates(TimelineGroup.WORKOUTS))
        assertEquals(listOf(today.minusDays(5)), dates(TimelineGroup.ACTIVITY))
        assertEquals(listOf(today.minusDays(9)), dates(TimelineGroup.HEART))
        assertEquals(emptyList<LocalDate>(), dates())
        assertEquals(listOf(MomentKind.WORKOUT), TimelineModel.moments(data, listOf(yesterday), setOf(TimelineGroup.WORKOUTS), now, zone).map { it.kind })
    }

    @Test fun oneGroupDoesNotFillTheCard() {
        fun m(kind: MomentKind, hour: Int) = Moment(kind, at(today.atTime(hour, 0)), today, LocalTime.of(hour, 0))
        val runs = (12..18).map { m(MomentKind.WORKOUT, it) }.reversed()
        val rest = listOf(m(MomentKind.HIGHEST_HEART, 11), m(MomentKind.ALARM, 7), m(MomentKind.WOKE, 6))
        assertEquals(listOf(18, 17, 11, 7, 6), TimelineModel.forCard(runs + rest).map { it.time!!.hour })
        assertEquals("alone it may", listOf(18, 17, 16, 15, 14), TimelineModel.forCard(runs).map { it.time!!.hour })
    }

    @Test fun theChoiceIsReadBackAndANewGroupStartsByItsDefault() {
        assertEquals(all - TimelineGroup.PLACES, TimelineFilter.decode(null))
        for (on in listOf(emptySet(), all, setOf(TimelineGroup.PLACES))) assertEquals(on, TimelineFilter.decode(TimelineFilter.encode(on)))
        assertEquals(setOf(TimelineGroup.ACTIVITY, TimelineGroup.HEART, TimelineGroup.BODY, TimelineGroup.ALARM), TimelineFilter.decode("SLEEP=0,WORKOUTS=0,GONE=1"))
    }
}
