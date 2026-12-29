package io.github.excusemi.pulsesquared.routine.model

import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The routine model: its JSON, its params, its health, and import matching of references. */
class RoutineModelTest {
    private val cal = TriggerDef("app:calendar/event", "Event", "", Group.AGENDA, Shape.MOMENT, lead = "before", params = listOf(
        ParamSpec("calendars", "Calendars", ParamType.Refs(RefKinds.CALENDAR)),
        ParamSpec("before", "Before", ParamType.Duration(listOf(0, 5, 10), multi = true), default = Arg.Ids(listOf("10"))),
        ParamSpec("kinds", "Kind", ParamType.Enum(listOf(Option("timed", "Timed"), Option("all_day", "All day")), multi = true), required = false),
        ParamSpec("skip", "Skip words", ParamType.Text(50), required = false),
    ), values = listOf(ValueSpec("title", "Title")))
    private val message = StepDef("app:watch/message", "Message", watch = true, params = listOf(
        ParamSpec("title", "Title", ParamType.Text(40, placeholders = true)),
        ParamSpec("pattern", "Pattern", ParamType.AlertPattern, default = Arg.Scalar("normal")),
    ))
    private val forward = StepDef("app:phone/forward", "Forward", watch = true, needs = Shape.MIRROR)
    private val asleep = ConditionDef("app:sleep/asleep", "Asleep", "", fact = "app:sleep/asleep")
    private val cold = ConditionDef("js:weather/colder", "Colder", "", params = listOf(ParamSpec("n", "Degrees", ParamType.Number(-30.0, 30.0))))
    private val catalog = RoutineCatalog.of(listOf(cal), listOf(asleep, cold), listOf(message, forward), off = setOf("js:weather"))

    private val work = Ref(RefKinds.CALENDAR, "c1", "Work")
    private val fam = Ref(RefKinds.CALENDAR, "c2", "Family")

    private fun routine(vararg refs: Ref, conditions: List<ConditionCall> = emptyList(), steps: List<StepCall>? = null) = Routine(
        id = "rabc", on = true,
        trigger = Call(cal.key, mapOf("calendars" to Arg.Refs(refs.toList()), "before" to Arg.Ids(listOf("0", "10")))),
        conditions = conditions,
        steps = steps ?: listOf(StepCall("s1", Call(message.key, mapOf("title" to Arg.Scalar("{title}"))))),
    )

    @Test fun jsonRoundTrip() {
        val r = routine(work, fam.copy(opts = mapOf("words" to "x")), conditions = listOf(ConditionCall(Call(asleep.key), not = true))).copy(
            name = "Mine", otherwise = Otherwise.Wait(30), origin = "app:calendar/reminders", summary = "s",
            steps = listOf(StepCall("s1", Call(message.key, mapOf("title" to Arg.Scalar("{title}"))), stopOnFail = true)))
        val text = RoutineJson.encode(listOf(r, r.copy(id = "r2", on = false, otherwise = Otherwise.Skip, name = null)))
        val back = RoutineJson.decode(text)
        assertEquals(listOf(r, r.copy(id = "r2", on = false, otherwise = Otherwise.Skip, name = null)), back)
    }

    @Test fun otherVersionsAndBadRoutinesAreLeftOut() {
        assertEquals(emptyList<Routine>(), RoutineJson.decode("""{"v":0,"routines":[{"id":"r1","trigger":{"key":"a/b"},"steps":[]}]}"""))
        val two = RoutineJson.decode("""{"v":1,"routines":[{"id":"r1","trigger":{"key":"a/b"}},{"id":"bad id!","trigger":{"key":"a/b"}},{"id":"r3"}]}""")
        assertEquals(listOf("r1"), two.map { it.id })
        assertFalse("a routine is off unless it says on", two[0].on)
    }

    @Test fun numbersAndSwitchesReadAsText() {
        val r = RoutineJson.decode("""{"v":1,"routines":[{"id":"r1","trigger":{"key":"a/b","args":{"n":5,"x":1.5,"on":true,"d":[0,10]}}}]}""")[0]
        assertEquals(Arg.Scalar("5"), r.trigger.arg("n"))
        assertEquals(Arg.Scalar("1.5"), r.trigger.arg("x"))
        assertEquals(Arg.Scalar("true"), r.trigger.arg("on"))
        assertEquals(Arg.Ids(listOf("0", "10")), r.trigger.arg("d"))
    }

    @Test fun params() {
        assertTrue(Params.valid(ParamType.Duration(listOf(15), 5, 180), Arg.Scalar("15")))
        assertFalse(Params.valid(ParamType.Duration(listOf(15), 5, 180), Arg.Scalar("2")))
        assertFalse("one only", Params.valid(ParamType.Duration(listOf(15), 0, 180), Arg.Ids(listOf("5", "10"))))
        assertTrue(Params.valid(ParamType.Time, Arg.Scalar("07:30")))
        assertFalse(Params.valid(ParamType.Time, Arg.Scalar("24:00")))
        assertEquals(450, Params.clock(Arg.Scalar("7:30")))
        assertFalse("an option not declared", Params.valid(ParamType.Enum(listOf(Option("a", "A"))), Arg.Ids(listOf("b"))))
        assertTrue(Params.valid(ParamType.Number(-30.0, 30.0), Arg.Scalar("-2,5")))
        assertFalse(Params.valid(ParamType.Refs(RefKinds.CALENDAR), Arg.Refs(listOf(Ref(RefKinds.PLACE, "p", "Home")))))
    }

    @Test fun healthOkDegradedBroken() {
        val refs = RefResolver.of(work)
        assertEquals(Health.Ok, RoutineHealth.of(routine(work), catalog, refs))
        val degraded = RoutineHealth.of(routine(work, fam), catalog, refs)
        assertTrue(degraded is Health.Degraded)
        assertEquals(listOf(Problem(Part.Trigger, ProblemKind.REF_GONE, "calendars", fam)), degraded.problems)
        val broken = RoutineHealth.of(routine(fam), catalog, refs)
        assertTrue("every calendar gone", broken.broken)
        assertEquals("trigger ref_gone:calendar", broken.problems.single().code)
    }

    @Test fun aKindNotReadyWaitsInsteadOfGone() {
        val notOpen = object : RefResolver {
            override fun find(kind: String, id: String): Ref? = null
            override fun byLabel(kind: String, label: String) = emptyList<Ref>()
            override fun ready(kind: String) = kind != RefKinds.CALENDAR
        }
        assertEquals(Health.Waiting, RoutineHealth.of(routine(work, fam), catalog, notOpen))
        assertFalse(RoutineHealth.of(routine(work), catalog, notOpen).broken)
        assertTrue("other problems still break it", RoutineHealth.of(routine(work, steps = emptyList()), catalog, notOpen).broken)
        assertEquals("ready: as before", "trigger ref_gone:calendar", RoutineHealth.of(routine(fam), catalog, RefResolver.of(work)).problems.single().code)
    }

    @Test fun calendarsCountAsReadyOnceOpenOrAfterTheirWait() {
        val grace = io.github.excusemi.pulsesquared.routine.live.AppRefs.CALENDAR_GRACE_MS
        assertFalse(io.github.excusemi.pulsesquared.routine.live.AppRefs.calendarReady(false, 1_000))
        assertTrue(io.github.excusemi.pulsesquared.routine.live.AppRefs.calendarReady(true, 1_000))
        assertTrue("never opened: checked as before", io.github.excusemi.pulsesquared.routine.live.AppRefs.calendarReady(false, grace))
    }

    @Test fun healthNamesEachPart() {
        val refs = RefResolver.of(work)
        val h = RoutineHealth.of(routine(work, conditions = listOf(ConditionCall(Call(cold.key))), steps = listOf(
            StepCall("s1", Call(message.key)), StepCall("s2", Call(forward.key)), StepCall("s3", Call("js:gone/step")))), catalog, refs)
        assertEquals(listOf(
            Problem(Part.Condition(0), ProblemKind.PROVIDER_OFF),
            Problem(Part.Step("s2"), ProblemKind.STEP_SHAPE),
            Problem(Part.Step("s3"), ProblemKind.PROVIDER_MISSING),
            // Last: it alone would not break it.
            Problem(Part.Step("s1"), ProblemKind.PARAM_MISSING, "title"),
        ), h.problems)
        assertTrue(RoutineHealth.of(routine(work, steps = emptyList()), catalog, refs).broken)
    }

    @Test fun partCodes() {
        listOf(Part.Trigger, Part.Condition(2), Part.Step("s3")).forEach { assertEquals(it, Part.of(it.code)) }
    }

    @Test fun labelsFollowARename() {
        val r = RoutineHealth.refreshLabels(routine(work, fam), RefResolver.of(work.copy(label = "Job")))
        assertEquals(listOf("Job", "Family"), (r.trigger.arg("calendars") as Arg.Refs).v.map { it.label })
    }

    @Test fun importMatchesByIdThenByOneLabel() {
        val here = RefResolver.of(Ref(RefKinds.CALENDAR, "x1", "Work"), Ref(RefKinds.CALENDAR, "x2", "Sport"), Ref(RefKinds.CALENDAR, "x3", "sport "),
            Ref(RefKinds.CALENDAR, "c9", "Nine"))
        val m = RefMatch.routine(routine(Ref(RefKinds.CALENDAR, "c9", "old"), Ref(RefKinds.CALENDAR, "zz", " work"), Ref(RefKinds.CALENDAR, "yy", "Sport"),
            Ref(RefKinds.CALENDAR, "ww", "Gone")), here)
        assertEquals(listOf(RefMatch.How.ID, RefMatch.How.LABEL, RefMatch.How.NONE, RefMatch.How.NONE), m.matches.map { it.second })
        assertEquals(listOf("c9", "x1", "yy", "ww"), (m.routine.trigger.arg("calendars") as Arg.Refs).v.map { it.id })
        assertEquals("nothing is dropped", 4, (m.routine.trigger.arg("calendars") as Arg.Refs).v.size)
        assertEquals(listOf("Sport", "Gone"), m.unmatched.map { it.label })
    }

    @Test fun storeWritesWholeAndReads() {
        val dir: File = Files.createTempDirectory("rt").toFile()
        val f = File(dir, RoutineStore.FILE)
        val s = RoutineStore(f)
        s.put(routine(work))
        s.put(routine(work).copy(id = "r2"))
        s.update("rabc") { it.copy(on = false) }
        assertEquals(listOf("rabc" to false, "r2" to true), RoutineStore(f).all.value.map { it.id to it.on })
        s.remove("rabc")
        assertEquals(listOf("r2"), RoutineStore(f).all.value.map { it.id })
        assertFalse(File(dir, RoutineStore.FILE + ".tmp").exists())
        dir.deleteRecursively()
    }

    // A routines file that does not read is kept aside before a save writes over it.
    @Test fun anUnreadableFileIsKeptAside() {
        val dir: File = Files.createTempDirectory("rt").toFile()
        val f = File(dir, RoutineStore.FILE)
        f.writeText("{ not json")
        val s = RoutineStore(f)
        assertEquals(emptyList<Routine>(), s.all.value)
        s.put(routine(work))
        assertEquals("{ not json", File(dir, RoutineStore.FILE + RoutineStore.UNREADABLE).readText())
        assertEquals(listOf("rabc"), RoutineStore(f).all.value.map { it.id })
        dir.deleteRecursively()
    }

    @Test fun ids() {
        val a = RoutineIds.routine()
        assertTrue(a.matches(Regex("r[a-z2-9]{10}")))
        assertTrue(RoutineIds.run().matches(Regex("n[a-z2-9]{8}")))
        assertEquals("s3", RoutineIds.step(listOf("s1", "s2")))
    }
}
