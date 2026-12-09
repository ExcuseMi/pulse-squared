package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.autolight.Place
import io.github.excusemi.pulsesquared.tide.TideMode
import io.github.excusemi.pulsesquared.tide.WrittenPoint
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.avmedia.gshockapi.io.TideStation
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoFacePlanTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, day: Int = 2) = ZonedDateTime.of(2026, 11, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private val on = AutoFaceSettings(on = true, tideArea = "Coast")
    private val steps = Face.CUSTOM_STEPS
    private val hr = Face.CUSTOM_HR
    private val timeOnly = Face(Face.TIME_ONLY)

    /** The plan over time: what the watch shows follows each face shown, as the runner writes it. */
    private inner class Sim(
        var s: AutoFaceSettings = on,
        start: Long = at(20, 0, day = 1),
        var watch: WatchFace = WatchFace("custom", "steps"),
        hrMode: String? = "always",
        var stepCount: Long = 9000,
    ) {
        var st = AutoFaceState(tick = start, hrMode = hrMode, wornAt = start, steps = stepCount, hr = 70, stepGoal = 8000, sleepDate = "2026-11-01")
        val shown = mutableListOf<Pair<Face, Reason?>>()
        var last: AutoFaceStep? = null

        fun go(input: AutoFaceInput): Face? {
            val r = AutoFacePlan.step(s, st, watch, input, zone)
            st = r.state
            last = r
            r.show?.let { watch = WatchFace(it.face, it.item ?: watch.item); shown += it to r.reason }
            return r.show
        }

        fun tick(t: Long) = go(AutoFaceInput.Tick(t))

        /** A health read; the steps count up by [more] (0: the same). */
        fun values(t: Long, more: Long = 0, bpm: Long? = 70, sleepDate: String? = null, score: Long? = null, total: Long? = null): Face? {
            stepCount += more
            return go(AutoFaceInput.Values(t, stepCount, bpm, 8000, sleepDate, score, total))
        }
    }

    @Test
    fun offForANewPersonAndTheDefaultsAreThePlugins() {
        val d = AutoFaceSettings()
        assertFalse(d.on)
        assertEquals(120, d.hrHigh)
        assertEquals(105, d.hrBack)
        assertEquals("", d.tideArea)
        assertEquals(0, d.nightStartMin)
        assertEquals(timeOnly, d.face(Moment.NIGHT))
        assertEquals(Face("custom", "sleep_score_and_level"), d.face(Moment.WAKING))
        assertEquals(steps, d.face(Moment.DAY))
        assertEquals(hr, d.face(Moment.STEP_GOAL))
        assertEquals(hr, d.face(Moment.EVENING))
        assertEquals(hr, d.face(Moment.HIGH_HR))
        assertEquals(timeOnly, d.face(Moment.DRIVING))
        assertEquals(Face(Face.TIDE), d.face(Moment.TIDE))
        assertTrue(Moment.entries.all { d.isOn(it) })
    }

    @Test
    fun offShowsNothing() {
        val sim = Sim(s = on.copy(on = false))
        assertNull(sim.go(AutoFaceInput.Driving(at(20, 5, 1), true)))
        assertNull(sim.tick(at(0, 1)))
    }

    @Test
    fun theNightFromMidnightAndOnlyWhenWorn() {
        val sim = Sim()
        sim.values(at(23, 30, 1), more = 10)
        assertEquals(timeOnly, sim.tick(at(0, 0)))
        assertEquals(Reason.NIGHT, sim.last?.reason)
        assertTrue(sim.st.night)

        val away = Sim(start = at(20, 0, 1))
        away.st = away.st.copy(wornAt = at(21, 0, 1))
        assertNull(away.tick(at(23, 59, 1)))
        assertNull(away.tick(at(0, 0)))
        assertTrue(away.st.night)
    }

    @Test
    fun theNightCanStartEarlier() {
        val sim = Sim(s = on.copy(nightStartMin = 23 * 60))
        sim.values(at(22, 30, 1), more = 10)
        assertEquals(timeOnly, sim.tick(at(23, 0, 1)))
        assertEquals(at(5, 0), AutoFacePlan.nextMark(sim.s, at(23, 0, 1), zone))
    }

    @Test
    fun asleepShowsTheNightFaceButNotInTheTideArea() {
        val sim = Sim()
        assertEquals(timeOnly, sim.go(AutoFaceInput.Sleep(at(21, 30, 1), true)))
        assertEquals(Reason.ASLEEP, sim.last?.reason)

        val coast = Sim()
        coast.go(AutoFaceInput.Area(at(20, 30, 1), "Coast", true))
        assertNull(coast.go(AutoFaceInput.Sleep(at(21, 30, 1), true)))
    }

    /** The night, 05:00, the first steps once the watch has last night: its score for an hour, then the day face. */
    @Test
    fun wakingShowsLastNightForAnHour() {
        val sim = Sim(start = at(23, 0, 1), watch = WatchFace("time_only", "heart_rate"), stepCount = 0)
        sim.st = sim.st.copy(night = true)
        sim.values(at(4, 50), more = 0)
        sim.tick(at(5, 0))
        assertEquals("2026-11-01", sim.st.sleepBefore)
        assertTrue(sim.st.morning)
        val f = sim.values(at(6, 30), more = 40, sleepDate = "2026-11-02", score = 78, total = 420)
        assertEquals(Face("custom", "sleep_score_and_level"), f)
        assertEquals(Reason.AWAKE, sim.last?.reason)
        assertNull(sim.values(at(7, 0), more = 20))
        assertEquals(steps, sim.values(at(7, 31), more = 20))
        assertEquals(Reason.MORNING_OVER, sim.last?.reason)
    }

    @Test
    fun wakingBeforeLastNightIsInShowsTheDayFaceThenTheNight() {
        val sim = Sim(start = at(23, 0, 1), watch = WatchFace("time_only", "steps"), stepCount = 0)
        sim.values(at(4, 50))
        sim.tick(at(5, 0))
        assertEquals(steps, sim.values(at(6, 30), more = 40))
        assertTrue(sim.st.sleepWait)
        // The sleep time when the watch gives no score.
        assertEquals(Face("custom", "sleep_time"), sim.values(at(6, 45), more = 10, sleepDate = "2026-11-02", total = 400))
        assertEquals(Reason.LAST_NIGHT, sim.last?.reason)
        assertFalse(sim.st.sleepWait)
    }

    @Test
    fun noStepsByElevenShowsTheDayFace() {
        val sim = Sim(start = at(23, 0, 1), watch = WatchFace("time_only", "steps"), stepCount = 0)
        sim.tick(at(5, 0))
        sim.values(at(10, 0), bpm = 64)
        assertEquals(steps, sim.tick(at(11, 0)))
        assertEquals(Reason.NO_STEPS, sim.last?.reason)
        assertFalse(sim.st.morning)

        val off = Sim(s = on.with(Moment.NO_STEPS, MomentChoice(false, steps)), start = at(23, 0, 1), watch = WatchFace("time_only", "steps"), stepCount = 0)
        off.tick(at(5, 0))
        off.values(at(10, 0), bpm = 64)
        assertNull(off.tick(at(11, 0)))
    }

    @Test
    fun theStepGoalShowsHeartRateOnlyWhileMeasuredAllDay() {
        val sim = Sim(start = at(12, 0), stepCount = 7900)
        assertEquals(hr, sim.values(at(12, 10), more = 200))
        assertEquals(Reason.STEP_GOAL, sim.last?.reason)

        val notMeasured = Sim(start = at(12, 0), stepCount = 7900, hrMode = "activities")
        assertNull(notMeasured.values(at(12, 10), more = 200))
        // Measured all day again: heart rate.
        assertEquals(hr, notMeasured.go(AutoFaceInput.HrMode(at(12, 20), "always")))
        assertEquals(Reason.HR_MEASURED, notMeasured.last?.reason)
        // Not any more: back to steps.
        assertEquals(steps, notMeasured.go(AutoFaceInput.HrMode(at(13, 0), "activities")))
        assertEquals(Reason.HR_NOT_MEASURED, notMeasured.last?.reason)
    }

    @Test
    fun aHeartRateItemGoesWhenItIsNotMeasured() {
        val sim = Sim(start = at(14, 0), watch = WatchFace("custom", "heart_rate"), hrMode = "off")
        assertEquals(steps, sim.values(at(14, 5), more = 10))
        assertEquals(Reason.HR_NOT_MEASURED, sim.last?.reason)
    }

    @Test
    fun theEveningShowsHeartRate() {
        val sim = Sim(start = at(20, 0, 1), stepCount = 3000)
        assertEquals(hr, sim.tick(at(21, 0, 1)))
        assertEquals(Reason.EVENING, sim.last?.reason)
        assertTrue(sim.st.evening)
        // Not measured: stays.
        val off = Sim(start = at(20, 0, 1), stepCount = 3000, hrMode = "activities")
        assertNull(off.tick(at(21, 0, 1)))
        // The evening ends at midnight.
        sim.tick(at(0, 0))
        assertFalse(sim.st.evening)
    }

    @Test
    fun highHeartRateAndBack() {
        val sim = Sim(start = at(15, 0), stepCount = 3000)
        sim.values(at(15, 5), bpm = 100)
        assertEquals(hr, sim.values(at(15, 10), bpm = 125))
        assertEquals(Reason.HR_HIGH, sim.last?.reason)
        assertEquals(125L, sim.last?.bpm)
        assertNull(sim.values(at(15, 15), bpm = 110))
        assertEquals(steps, sim.values(at(15, 20), bpm = 100))
        assertEquals(Reason.HR_BACK, sim.last?.reason)

        val marks = Sim(s = on.copy(hrHigh = 140, hrBack = 90), start = at(15, 0), stepCount = 3000)
        marks.values(at(15, 5), bpm = 100)
        assertNull(marks.values(at(15, 10), bpm = 130))
        assertEquals(hr, marks.values(at(15, 15), bpm = 145))
    }

    @Test
    fun noHighHeartRateWhileDrivingOrAsleep() {
        val sim = Sim(start = at(15, 0), stepCount = 3000)
        sim.values(at(15, 5), bpm = 100)
        sim.go(AutoFaceInput.Driving(at(15, 6), true))
        assertNull(sim.values(at(15, 10), bpm = 125))
    }

    @Test
    fun drivingShowsTimeOnlyThenTheDayFaceWhenTheDriveEnds() {
        val sim = Sim(start = at(16, 0), stepCount = 3000)
        assertEquals(timeOnly, sim.go(AutoFaceInput.Driving(at(16, 1), true)))
        assertEquals(Reason.DRIVING, sim.last?.reason)
        assertEquals(steps, sim.go(AutoFaceInput.Driving(at(16, 30), false)))
        assertEquals(Reason.DRIVE_OVER, sim.last?.reason)
        assertNull(sim.tick(at(16, 33)))
    }

    @Test
    fun aMomentTurnedOffDoesNothing() {
        val sim = Sim(s = on.with(Moment.DRIVING, MomentChoice(false, timeOnly)), start = at(16, 0))
        assertNull(sim.go(AutoFaceInput.Driving(at(16, 1), true)))
    }

    @Test
    fun aPickedFaceIsShown() {
        val sim = Sim(s = on.with(Moment.DRIVING, MomentChoice(true, Face("steps"))), start = at(16, 0))
        assertEquals(Face("steps"), sim.go(AutoFaceInput.Driving(at(16, 1), true)))
    }

    @Test
    fun theTideArea() {
        val sim = Sim(start = at(13, 0), stepCount = 3000)
        assertNull(sim.go(AutoFaceInput.Area(at(13, 1), "Home town", true)))
        assertEquals(Face(Face.TIDE), sim.go(AutoFaceInput.Area(at(13, 2), "Coast", true)))
        assertEquals(Reason.TIDE_IN, sim.last?.reason)
        assertEquals(steps, sim.go(AutoFaceInput.Area(at(14, 30), "Coast", false)))
        assertEquals(Reason.TIDE_OUT, sim.last?.reason)

        val none = Sim(s = on.copy(tideArea = ""), start = at(13, 0))
        assertNull(none.go(AutoFaceInput.Area(at(13, 2), "Coast", true)))
    }

    // Two ports some 40 km apart, and a place 3 km from the first.
    private val portA = TideStation("Port A", 51.23, 2.92, 4, emptyMap())
    private val portB = TideStation("Port B", 51.33, 3.45, 4, emptyMap())
    private val nearA = Place.At(51.25, 2.95)
    private val inland = Place.At(50.85, 4.35)
    private val byPort = AutoFaceSettings(on = true)

    @Test
    fun theTideMomentFollowsThePortsByDefault() {
        assertTrue(AutoFaceSettings().tideByPort)
        assertFalse(on.tideByPort)
    }

    @Test
    fun nearAFixedModePort() {
        val ports = TidePortRule.watchPorts(TideMode.FIXED, listOf(null, portA, null, null), emptyList(), sentName = "Port B", stations = listOf(portA, portB))
        assertEquals(listOf(PortSpot(51.23, 2.92)), ports)
        // A written own point counts too.
        val written = WrittenPoint("h", "2026-11-02", false, 3, 10, 51.33, 3.45)
        assertTrue(TidePortRule.near(Place.At(51.34, 3.44), TidePortRule.watchPorts(TideMode.FIXED, List(4) { null }, listOf(written), null, emptyList()))!!)

        val sim = Sim(s = byPort, start = at(13, 0), stepCount = 3000)
        assertEquals(Face(Face.TIDE), sim.go(AutoFaceInput.Position(at(13, 1), nearA, ports)))
        assertEquals(Reason.TIDE_IN, sim.last?.reason)
        // Still near: nothing again.
        assertNull(sim.go(AutoFaceInput.Position(at(13, 2), nearA, ports)))
        assertEquals(steps, sim.go(AutoFaceInput.Position(at(14, 0), inland, ports)))
        assertEquals(Reason.TIDE_OUT, sim.last?.reason)
    }

    @Test
    fun automaticCountsEveryPort() {
        val ports = TidePortRule.watchPorts(TideMode.AUTOMATIC, listOf(portB, null, null, null), emptyList(), sentName = "Port A", stations = listOf(portA, portB))
        // Automatic follows the phone: the sent port first, then every station.
        assertEquals(PortSpot(51.23, 2.92), ports.first())
        assertEquals(2, ports.size)
        assertEquals(listOf(PortSpot(51.23, 2.92)), TidePortRule.watchPorts(TideMode.AUTOMATIC, emptyList(), emptyList(), null, listOf(portA)))
        val sim = Sim(s = byPort, start = at(13, 0))
        assertEquals(Face(Face.TIDE), sim.go(AutoFaceInput.Position(at(13, 1), nearA, ports)))
    }

    @Test
    fun farFromThePorts() {
        val ports = listOf(PortSpot(portA.latitude, portA.longitude), PortSpot(portB.latitude, portB.longitude))
        assertFalse(TidePortRule.near(inland, ports)!!)
        // About 15 km from port A: out of reach.
        assertFalse(TidePortRule.near(Place.At(51.10, 2.85), ports)!!)
        val sim = Sim(s = byPort, start = at(13, 0))
        assertNull(sim.go(AutoFaceInput.Position(at(13, 1), inland, ports)))
        assertFalse(sim.st.inTide)
        // No ports on the watch: never near.
        assertNull(sim.go(AutoFaceInput.Position(at(13, 2), nearA, emptyList())))
    }

    @Test
    fun withoutLocationPermission() {
        val ports = listOf(PortSpot(portA.latitude, portA.longitude))
        assertEquals(false, TidePortRule.near(Place.NoPermission, ports))
        assertNull(TidePortRule.near(Place.Unknown, ports))
        val sim = Sim(s = byPort, start = at(13, 0), stepCount = 3000)
        assertNull(sim.go(AutoFaceInput.Position(at(13, 1), Place.NoPermission, ports)))
        // In, then the permission is taken away: out.
        sim.go(AutoFaceInput.Position(at(13, 2), nearA, ports))
        assertTrue(sim.st.inTide)
        assertEquals(steps, sim.go(AutoFaceInput.Position(at(13, 3), Place.NoPermission, ports)))
        // A position not known for a while changes nothing.
        sim.go(AutoFaceInput.Position(at(13, 4), nearA, ports))
        assertNull(sim.go(AutoFaceInput.Position(at(13, 5), Place.Unknown, ports)))
        assertTrue(sim.st.inTide)
    }

    @Test
    fun theAreaInsteadOfThePorts() {
        val ports = listOf(PortSpot(portA.latitude, portA.longitude))
        val sim = Sim(start = at(13, 0), stepCount = 3000)
        // With an area picked the position does not count.
        assertNull(sim.go(AutoFaceInput.Position(at(13, 1), nearA, ports)))
        assertEquals(Face(Face.TIDE), sim.go(AutoFaceInput.Area(at(13, 2), "Coast", true)))
        assertNull(sim.go(AutoFaceInput.Position(at(13, 3), inland, ports)))
        assertEquals(steps, sim.go(AutoFaceInput.Area(at(14, 0), "Coast", false)))
        // By port, the areas do not count.
        val port = Sim(s = byPort, start = at(13, 0))
        assertNull(port.go(AutoFaceInput.Area(at(13, 2), "Coast", true)))
    }

    @Test
    fun aWatchWithoutTheTideFace() {
        val s = on.with(Moment.DRIVING, MomentChoice(true, Face(Face.TIDE)))
        val w = AutoFacePlan.forWatch(s, tide = false)
        assertFalse(w.isOn(Moment.TIDE))
        assertEquals(timeOnly, w.face(Moment.DRIVING))
        assertEquals(s, AutoFacePlan.forWatch(s, tide = true))
        val sim = Sim(s = w, start = at(13, 0))
        assertNull(sim.go(AutoFaceInput.Area(at(13, 2), "Coast", true)))
    }

    @Test
    fun aMomentMissedLongAgoChangesTheFlagsOnly() {
        val sim = Sim(start = at(22, 0, 1))
        sim.values(at(22, 30, 1), more = 10)
        assertNull(sim.tick(at(2, 0)))
        assertTrue(sim.st.night)
        // A first run sets the flags from the clock.
        val first = Sim()
        first.st = AutoFaceState()
        assertNull(first.tick(at(6, 0)))
        assertTrue(first.st.morning)
        assertFalse(first.st.night)
    }

    @Test
    fun withTheNightOffWakingStillComesOnce() {
        val sim = Sim(s = on.with(Moment.NIGHT, MomentChoice(false, timeOnly)), start = at(23, 0, 1), stepCount = 0)
        assertNull(sim.tick(at(0, 0)))
        sim.values(at(4, 50))
        sim.tick(at(5, 0))
        assertEquals(Face("custom", "sleep_score_and_level"), sim.values(at(6, 30), more = 40, sleepDate = "2026-11-02", score = 70))
        assertTrue(sim.st.wakeDone)
    }

    @Test
    fun theStoreKeepsSettingsStateAndFace() {
        val mem = object : KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        val store = AutoFaceStore(mem)
        assertEquals(AutoFaceSettings(), store.load())
        val s = on.copy(hrHigh = 130, nightStartMin = 23 * 60).with(Moment.DAY, MomentChoice(false, Face("steps")))
        store.save(s)
        assertEquals(s, store.load())
        store.state = AutoFaceState(tick = 5, asleep = true, sleepDate = "2026-11-02", hrMode = "always")
        assertEquals(AutoFaceState(tick = 5, asleep = true, sleepDate = "2026-11-02", hrMode = "always"), store.state)
        store.watch = WatchFace("custom", "steps")
        assertEquals(WatchFace("custom", "steps"), store.watch)
        store.pending = Face(Face.TIME_ONLY)
        assertEquals(Face(Face.TIME_ONLY), store.pending)
        store.pending = null
        assertNull(store.pending)
    }

    @Test
    fun theKeptStateFollowsWhatThePhoneSaysNow() {
        val st = AutoFaceState(tick = at(9), asleep = true, driving = true, inTide = true)
        // The phone knows nothing (its sources are off): the flags of the events stay, the tide area is left as the phone is in none.
        assertEquals(listOf(AutoFaceInput.Area(at(10), "Coast", false)), AutoFacePlan.reconcile(on, st, PhoneNow(), at(10)))
        // A lost "woke up", "stopped driving" and "left the area": all three made up for.
        assertEquals(
            listOf(AutoFaceInput.Driving(at(10), false), AutoFaceInput.Sleep(at(10), false), AutoFaceInput.Area(at(10), "Coast", false)),
            AutoFacePlan.reconcile(on, st, PhoneNow(driving = false, asleep = false, areas = listOf("Work")), at(10)),
        )
        // In line: nothing.
        assertEquals(emptyList<AutoFaceInput>(), AutoFacePlan.reconcile(on, st, PhoneNow(true, true, listOf("Coast")), at(10)))
        // An area added while inside it: entered.
        assertEquals(listOf(AutoFaceInput.Area(at(10), "Coast", true)), AutoFacePlan.reconcile(on, AutoFaceState(), PhoneNow(areas = listOf("Coast")), at(10)))
        // By port (no area picked) or with the tide moment off, the areas say nothing.
        assertEquals(emptyList<AutoFaceInput>(), AutoFacePlan.reconcile(on.copy(tideArea = ""), AutoFaceState(inTide = true), PhoneNow(), at(10)))
        val tideOff = on.with(Moment.TIDE, MomentChoice(false, Moment.TIDE.default))
        assertEquals(emptyList<AutoFaceInput>(), AutoFacePlan.reconcile(tideOff, AutoFaceState(inTide = true), PhoneNow(), at(10)))
    }

    @Test
    fun aLostWakeUpNoLongerHoldsTheEveningFace() {
        val sim = Sim(start = at(12))
        sim.go(AutoFaceInput.Sleep(at(13), true))
        // The stop was lost; the phone says awake at the next tick.
        AutoFacePlan.reconcile(sim.s, sim.st, PhoneNow(asleep = false), at(14)).forEach { sim.go(it) }
        assertFalse(sim.st.asleep)
        // The day face is back on the watch (set by hand here); only the kept "asleep" could still hold the evening face.
        sim.watch = WatchFace("custom", "steps")
        sim.values(at(20, 30), more = 10)
        assertEquals(sim.s.face(Moment.EVENING), sim.tick(at(21, 1)))
    }

    @Test
    fun aKeptAsleepHoldsTheEveningFaceBack() {
        val sim = Sim(start = at(12))
        sim.go(AutoFaceInput.Sleep(at(13), true))
        sim.watch = WatchFace("custom", "steps")
        sim.values(at(20, 30), more = 10)
        assertNull(sim.tick(at(21, 1)))
        assertTrue(sim.last?.skipped.orEmpty().startsWith("evening moment skipped"))
    }

    @Test
    fun whenThePinEndsTheFaceForTheMomentIsShown() {
        val sim = Sim(start = at(12), watch = WatchFace(Face.TIME_ONLY, null))
        sim.values(at(12, 10), more = 10)
        // By day: the day face (the step goal's once reached), whatever was held back.
        val day = sim.go(AutoFaceInput.Refresh(at(12, 30)))
        assertTrue(day == sim.s.face(Moment.DAY) || day == sim.s.face(Moment.STEP_GOAL))
        assertEquals(Reason.PIN_ENDED, sim.last?.reason)
        // Asleep: the night face.
        sim.go(AutoFaceInput.Sleep(at(13), true))
        sim.watch = WatchFace(Face.TIME_ONLY, null)
        assertEquals(sim.s.face(Moment.NIGHT), sim.go(AutoFaceInput.Refresh(at(13, 5))))
        // Driving goes first.
        sim.go(AutoFaceInput.Driving(at(13, 10), true))
        sim.watch = WatchFace(Face.TIME_ONLY, null)
        assertEquals(sim.s.face(Moment.DRIVING), sim.go(AutoFaceInput.Refresh(at(13, 20))))
        // Not worn: nothing, and the step says why.
        val later = sim.go(AutoFaceInput.Refresh(at(18)))
        assertNull(later)
        assertTrue(sim.last?.skipped.orEmpty().contains("not worn"))
    }

    @Test
    fun aSkippedMomentSaysWhyAndTheFlagChangesAreNamed() {
        val sim = Sim(start = at(12))
        // Not worn since 12:00: the drive at 15:00 changes the flag, not the face.
        assertNull(sim.go(AutoFaceInput.Driving(at(15), true)))
        assertEquals("driving skipped: not worn (no steps or heart rate change for 2 hours)", sim.last?.skipped)
        assertEquals("driving false to true", AutoFacePlan.changes(AutoFaceState(), sim.st.copy(night = false, morning = false, evening = false)))
        assertEquals("", AutoFacePlan.changes(sim.st, sim.st))
        // A face shown: no skip.
        val worn = Sim(start = at(12))
        worn.values(at(12, 5), more = 5)
        worn.go(AutoFaceInput.Driving(at(12, 10), true))
        assertNull(worn.last?.skipped)
        val line = AutoFacePlan.describe(worn.st, worn.watch, Face(Face.TIME_ONLY), at(12, 20))
        assertTrue(line, line.startsWith("driving true, asleep false, in the tide area false"))
        assertTrue(line, line.contains("worn 15 min ago") && line.contains("waiting face " + Face.TIME_ONLY + "/"))
    }

    @Test
    fun theStoreKeepsTheHeldFaceFlagAndTheDayOfTheStateLine() {
        val mem = object : KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        val store = AutoFaceStore(mem)
        assertFalse(store.heldByPin)
        store.heldByPin = true
        assertTrue(store.heldByPin)
        store.heldByPin = false
        assertFalse(store.heldByPin)
        assertNull(store.stateLoggedDay)
        store.stateLoggedDay = "2026-12-01"
        assertEquals("2026-12-01", store.stateLoggedDay)
    }
}
