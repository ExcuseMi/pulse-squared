package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The routine pages' logic: arg paths, edits, a new routine, a suggestion taken, the list's order, the words. */
@RunWith(RobolectricTestRunner::class)
class RoutineEditTest {
    private val f = RoutineFixtures
    private val res get() = org.robolectric.RuntimeEnvironment.getApplication().resources

    @Test fun argPathsReadBack() {
        for (code in listOf("trigger.calendars", "condition.2.places", "step.s3.title")) assertEquals(code, ArgPath.of(code)!!.code)
        assertNull(ArgPath.of("nonsense"))
        assertNull(ArgPath.of("condition.x.y"))
    }

    @Test fun newPlaceComesBackIntoTheArg() {
        val r = f.rainRoutine
        val path = ArgPath(Part.Condition(0), B.PLACES)
        val park = io.github.excusemi.pulsesquared.routine.model.Ref(io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE, "area:p", "Park")
        val all = { k: String -> listOf(f.home, park).filter { it.kind == k } }
        RefReturn.start(r.id, path.code, park.kind, setOf(f.home.id))
        assertNull("another routine does not take it", RefReturn.take(f.calendar, all, f.catalog))
        RefReturn.start(r.id, path.code, park.kind, setOf(f.home.id))
        val back = RefReturn.take(r, all, f.catalog)!!
        assertEquals(listOf(f.home.id, park.id), (RoutineEdit.get(back, path) as Arg.Refs).v.map { it.id })
        assertNull("taken once", RefReturn.take(r, all, f.catalog))
        // Nothing new made: nothing changes.
        RefReturn.start(r.id, path.code, park.kind, setOf(f.home.id, park.id))
        assertNull(RefReturn.take(r, all, f.catalog))
    }

    @Test fun valuesShownByName() {
        val v = listOf(io.github.excusemi.pulsesquared.routine.model.ValueSpec("time", "Start time"), io.github.excusemi.pulsesquared.routine.model.ValueSpec("location", "Location"))
        assertEquals("Start time, Location", ValueTokens.plain("{time}, {location}", v))
        assertEquals("an unknown one stays as typed", "{nope} Location", ValueTokens.plain("{nope} {location}", v))
        // The cursor maps both ways: after a token in the kept text is after its name in the shown one.
        val t = ValueTokens.shown("{time}, x", v, null)
        assertEquals("Start time, x", t.text.text)
        assertEquals(10, t.offsetMapping.originalToTransformed(6))
        assertEquals(6, t.offsetMapping.transformedToOriginal(10))
        assertEquals(0, t.offsetMapping.transformedToOriginal(0))
        // A backspace after a token takes the whole token; other edits stay as they are.
        assertEquals("At " to 3, ValueTokens.edit("At {time}", "At {time", 8, v))
        assertEquals("At {time}!" to 10, ValueTokens.edit("At {time}", "At {time}!", 10, v))
        assertEquals("A {time}" to 1, ValueTokens.edit("At {time}", "A {time}", 1, v))
    }

    @Test fun logLinesNameRoutinesAndRuns() {
        assertEquals(RoutineLogLink("rabcdefghij", "n23456789"), RoutineLogLink.of("Routine rabcdefghij n23456789: held (condition 0: app:sleep/asleep)"))
        assertEquals(RoutineLogLink("rabcdefghij", null), RoutineLogLink.of("Routine rabcdefghij: turned on on its page"))
        assertEquals(RoutineLogLink("rabcdefghij", "n23456789"), RoutineLogLink.of("Routine rabcdefghij n23456789 step s1 app:watch/message: done, sent"))
        assertNull(RoutineLogLink.of("Routine settings changed"))
        assertNull(RoutineLogLink.of("Routine r123: too short"))
    }

    @Test fun anotherStartKeepsWhatFits() {
        val c = f.catalog
        val r = f.calendar
        // To ntfy: the asleep condition and the message step stay; the calendar's {time} and {location} are flagged.
        val ntfy = RoutineEdit.changeTrigger(r, c.trigger(B.NTFY)!!, c)
        assertEquals(B.NTFY, ntfy.trigger.key)
        assertEquals(r.conditions, ntfy.conditions)
        assertEquals(r.steps, ntfy.steps)
        assertNull(ntfy.otherwise)
        val gone = RoutineHealth.of(ntfy, c, f.refs).problems.filter { it.kind == ProblemKind.VALUE_GONE }.map { it.ref!!.id }
        assertEquals(listOf("time", "location"), gone)
        // To falling asleep: being asleep is no condition of it.
        assertTrue(RoutineEdit.changeTrigger(r, c.trigger(B.FELL_ASLEEP)!!, c).conditions.isEmpty())
        // A forward step needs a phone notification: on another start it goes and a message comes in its place.
        val phone = RoutineEdit.changeTrigger(f.phone, c.trigger(B.NTFY)!!, c)
        assertEquals(listOf(B.MESSAGE), phone.steps.map { it.call.key })
        assertEquals(r, RoutineEdit.changeTrigger(r, c.trigger(B.CAL_EVENT)!!, c))
    }

    @Test fun appChipReplacedOrTakenOut() {
        val path = ArgPath(Part.Trigger, B.APPS)
        val r = f.phone
        val chip = f.signal.copy(opts = mapOf("filter" to "{}"))
        assertEquals(listOf(chip, f.chat), (RoutineEdit.get(RoutineEdit.setRef(r, path, f.signal.id, chip), path) as Arg.Refs).v)
        assertEquals(listOf(f.chat), (RoutineEdit.get(RoutineEdit.setRef(r, path, f.signal.id, null), path) as Arg.Refs).v)
        assertEquals(r, RoutineEdit.setRef(r, ArgPath(Part.Trigger, "none"), "x", null))
    }

    @Test fun setAndGetArgs() {
        val r = f.calendar
        val p = ArgPath(Part.Step("s1"), B.TITLE)
        val changed = RoutineEdit.set(r, p, Arg.Scalar("Soon: {title}"))
        assertEquals(Arg.Scalar("Soon: {title}"), RoutineEdit.get(changed, p))
        assertEquals(r.trigger, changed.trigger)
        val removed = RoutineEdit.set(changed, ArgPath(Part.Trigger, B.BEFORE), null)
        assertNull(RoutineEdit.get(removed, ArgPath(Part.Trigger, B.BEFORE)))
        // A default counts as filled; nothing at all is empty.
        assertFalse(RoutineEdit.empty(removed, ArgPath(Part.Trigger, B.BEFORE), f.catalog))
        assertTrue(RoutineEdit.empty(RoutineEdit.set(r, ArgPath(Part.Trigger, B.CALENDARS), null), ArgPath(Part.Trigger, B.CALENDARS), f.catalog))
    }

    @Test fun conditionsAndStepsAddTurnAndGo() {
        val c = f.catalog
        var r = f.calendar
        r = RoutineEdit.addCondition(r, c.condition(B.DRIVING)!!)
        assertEquals(2, r.conditions.size)
        r = RoutineEdit.turnAround(r, 1)
        assertTrue(r.conditions[1].not)
        r = RoutineEdit.removeCondition(r, 0)
        assertEquals(B.DRIVING, r.conditions.single().call.key)
        r = RoutineEdit.addStep(r, c.step(B.MESSAGE)!!)
        assertEquals(listOf("s1", "s2"), r.steps.map { it.id })
        assertEquals(Arg.Scalar("normal"), r.steps[1].call.arg(B.PATTERN))
        assertEquals(listOf("s2"), RoutineEdit.removeStep(r, "s1").steps.map { it.id })
    }

    @Test fun forwardingIsOfferedOnlyAfterAPhoneNotification() {
        val c = f.catalog
        assertTrue(RoutineEdit.steps(c, c.trigger(B.NOTIFICATION)).any { it.key == B.FORWARD })
        assertFalse(RoutineEdit.steps(c, c.trigger(B.CAL_EVENT)).any { it.key == B.FORWARD })
    }

    @Test fun otherwiseFollowsTheTriggerUntilChosen() {
        val c = f.catalog
        assertTrue(RoutineEdit.otherwise(f.calendar, c.trigger(B.CAL_EVENT)) is Otherwise.Wait)
        assertEquals(Otherwise.Skip, RoutineEdit.otherwise(f.phone, c.trigger(B.NOTIFICATION)))
        assertEquals(Otherwise.Skip, RoutineEdit.otherwise(f.calendar.copy(otherwise = Otherwise.Skip), c.trigger(B.CAL_EVENT)))
    }

    @Test fun aNewRoutineStartsOffWithAStepThatReachesTheWatch() {
        val c = f.catalog
        val cal = RoutineEdit.new(c.trigger(B.CAL_EVENT)!!, c)
        assertFalse(cal.on)
        assertEquals(B.MESSAGE, cal.steps.single().call.key)
        assertEquals(Arg.Scalar("{title}"), cal.steps.single().call.arg(B.TITLE))
        assertEquals(Arg.Ids(listOf("10")), cal.trigger.arg(B.BEFORE))
        val phone = RoutineEdit.new(c.trigger(B.NOTIFICATION)!!, c)
        assertEquals(B.FORWARD, phone.steps.single().call.key)
        assertTrue(RoutineEdit.new(c.trigger(B.BUTTON)!!, c).steps.isEmpty())
        // Without a calendar it does not work yet, and says which param to pick.
        val h = RoutineHealth.of(cal, c, f.refs)
        assertTrue(h.broken)
        assertEquals(ProblemKind.PARAM_MISSING, h.problems.single().kind)
    }

    @Test fun aSuggestionIsTakenOffWithItsAsksFirst() {
        val c = f.catalog
        val s = c.suggestions().first { it.key == "${B.SUGGEST}/calendar" }
        val r = RoutineEdit.fromSuggestion(s, "rnew")
        assertEquals("rnew", r.id)
        assertFalse(r.on)
        assertEquals(s.key, r.origin)
        assertEquals(listOf("trigger.calendars"), RoutineEdit.openAsks(r, s.asks, c).map { it.code })
        val filled = RoutineEdit.set(r, ArgPath(Part.Trigger, B.CALENDARS), Arg.Refs(listOf(f.work)))
        assertTrue(RoutineEdit.openAsks(filled, s.asks, c).isEmpty())
        assertFalse(RoutineHealth.of(filled, c, f.refs).broken)
    }

    @Test fun everyBuiltinSuggestionWorksOnceAsked() {
        // With the phone's ring, which the app's actions declare.
        val c = io.github.excusemi.pulsesquared.routine.model.RoutineCatalog.of(f.catalog.triggers(), f.catalog.conditions(),
            f.catalog.steps() + io.github.excusemi.pulsesquared.routine.model.StepDef(B.RING, "Ring the phone"))
        for (s in f.builtin.suggestions()) {
            assertTrue(s.key, c.trigger(s.routine.trigger.key) != null)
            val h = RoutineHealth.of(s.routine, c, f.refs)
            // What is broken is only what it asks for.
            assertTrue(s.key + " " + h.problems, h.problems.all { p -> p.kind == ProblemKind.PARAM_MISSING && ArgPath(p.part, p.param!!).code in s.asks })
            assertFalse(s.key, s.routine.on)
        }
    }

    /** Find my phone: the first idea, the watch button that rings the phone, made off and only once. */
    @Test fun findMyPhoneIsTheFirstIdea() {
        val s = f.builtin.suggestions().first()
        assertEquals(B.FIND_PHONE, s.key)
        assertEquals("Find my phone", s.title)
        assertEquals(B.BUTTON, s.routine.trigger.key)
        assertEquals(listOf(B.RING), s.routine.steps.map { it.call.key })
        assertEquals(emptyList<String>(), s.asks)
        val made = RoutineEdit.fromSuggestion(s)
        assertFalse("off until turned on", made.on)
        assertEquals(made.id, RoutineData.made(listOf(made), B.FIND_PHONE))
        assertEquals(s.key, f.catalog.suggestions().sortedBy(::ideaRank).first { it.key !in setOf(B.PHONE_IDEA, B.CALLS_IDEA) }.key)
    }

    /** Phone calls on the watch: on its own start, off, not while asleep, with nothing to fill in. */
    @Test fun theCallsIdeaIsOnAnIncomingCall() {
        val key = "${B.SUGGEST}/calls"
        val s = f.builtin.suggestions().first { it.key == key }
        val r = RoutineEdit.fromSuggestion(s)
        assertFalse(r.on)
        assertEquals(Group.PHONE_NOTIFICATIONS, s.group)
        assertEquals(B.CALL, r.trigger.key)
        assertEquals(listOf(B.FORWARD), r.steps.map { it.call.key })
        assertEquals(listOf(B.ASLEEP to true), r.conditions.map { it.call.key to it.not })
        assertTrue(s.asks.isEmpty())
        assertFalse(RoutineHealth.of(r, f.catalog, f.refs).broken)
    }

    /** An incoming call's step is named for the call and has no app name; the same step of a notification keeps both. */
    @Test fun aCallHasItsOwnShowStep() {
        val c = f.catalog
        val r = RoutineEdit.new(c.trigger(B.CALL)!!, c)
        assertEquals(B.FORWARD, r.steps.single().call.key)
        assertFalse(RoutineHealth.of(r, c, f.refs).broken)
        val step = RoutineEdit.steps(c, c.trigger(B.CALL)).first { it.key == B.FORWARD }
        assertEquals("Show the call on the watch", step.name)
        assertEquals(listOf(B.CALLS), step.params.map { it.id })
        assertEquals("On the watch", step.params.single().label)
        // A new one rings, also the idea; a chat app's calls too, its messages buzz.
        assertEquals(mapOf(B.CALLS to Arg.Scalar("ring")), r.steps.single().call.args)
        val both = mapOf(B.PATTERN to Arg.Scalar("normal"), B.CALLS to Arg.Scalar("ring"))
        assertEquals(both, RoutineEdit.new(c.trigger(B.NOTIFICATION)!!, c).steps.single().call.args)
        assertEquals(listOf(both, mapOf(B.CALLS to Arg.Scalar("ring"))), listOf(B.PHONE_IDEA, B.CALLS_IDEA).map { k -> f.builtin.suggestions().first { it.key == k }.routine.steps.single().call.args })
        assertEquals(null, RoutineEdit.spec(r, ArgPath(Part.Step("s1"), B.APP_NAME), c))
        assertEquals("Show the notification on the watch", RoutineEdit.steps(c, c.trigger(B.NOTIFICATION)).first { it.key == B.FORWARD }.name)
        assertTrue(RoutineEdit.spec(f.phone, ArgPath(Part.Step("s1"), B.APP_NAME), c) != null)
    }

    /** The two ideas people look for stay on the page until a routine starts on them, and come first among the ideas. */
    @Test fun thePhoneIdeasStayUntilThereIsARoutine() {
        val now = 1_000_000L
        val all = f.catalog.suggestions()
        assertEquals(listOf(B.PHONE_IDEA, B.CALLS_IDEA), openPhoneIdeas(all, emptyList()).map { it.key })
        assertEquals("a phone notification routine is there", listOf(B.CALLS_IDEA), openPhoneIdeas(all, f.rows(now)).map { it.key })
        assertEquals(listOf(B.PHONE_IDEA, B.CALLS_IDEA, B.FIND_PHONE), all.sortedBy(::ideaRank).take(3).map { it.key })
    }

    /** Only the starts and the ideas put the watch first: the Routines page and the conditions keep their order. */
    @Test fun theWatchFirstIsOnlyForStartsAndIdeas() {
        assertTrue(startRank("watch") < startRank(TIME_GROUP))
        assertEquals(Group.WATCH.ordinal, groupRank("watch"))
        for (g in Group.entries.filter { it != Group.WATCH }) assertEquals(groupRank(g.id), startRank(g.id))
    }

    @Test fun theListGroupsAndPutsOffLast() {
        val now = 1_000_000L
        val groups = RoutineListing.groups(f.rows(now))
        assertEquals(listOf(Group.AGENDA, Group.WEATHER, Group.PHONE_NOTIFICATIONS, Group.OTHER), groups.map { it.group })
        assertEquals(1, groups[0].broken)
        // Off sorts last within its group; the search finds by title.
        val agenda = RoutineListing.groups(f.rows(now).map { if (it.routine.id == "rcal") it.copy(routine = it.routine.copy(on = false)) else it })[0]
        assertEquals("rcal", agenda.rows.last().routine.id)
        assertEquals(listOf("rphone"), RoutineListing.groups(f.rows(now), "signal").flatMap { g -> g.rows.map { it.routine.id } })
    }

    @Test fun sentencesSplitAndLoseTheirOwnIf() {
        assertEquals(listOf(Piece.Words("If "), Piece.Param("kinds"), Piece.Words(" starts")), Sentence.pieces("If {kinds} starts"))
        assertEquals("{kinds} starts", Sentence.clause("If {kinds} starts"))
        assertEquals("{kinds} begint", Sentence.clause("Als {kinds} begint"))
        assertEquals(setOf("a", "b"), Sentence.params("{a} or {b}"))
    }

    @Test fun routinesInEnglishWords() {
        val say = RoutineSay(res, true, f.patterns)
        val c = f.catalog
        assertEquals("When an event in Work starts (10 min and 1 h before)", say.trigger(f.calendar, c))
        assertEquals("you're not asleep or resting", say.condition(f.calendar.conditions[0], c))
        assertEquals("When rain starts within 15 min", say.trigger(f.rainRoutine, c))
        assertEquals("Rain while out", say.title(f.rainRoutine, c))
        assertEquals("Work or Family", say.or(listOf("Work", "Family")))
        assertEquals(RoutineFixtures.RAIN.substringBeforeLast('/'), "js:weather")
        assertEquals("Weather is off", say.problem(f.rainRoutine, io.github.excusemi.pulsesquared.routine.model.Problem(Part.Trigger, ProblemKind.PROVIDER_OFF), c, f.env.providerName))
        assertEquals("Waiting until you're not asleep or resting", say.run(f.calendar, f.held(0), c))
        assertEquals("Sent to the watch, Kept for the next connection", say.stepCode("sent+queued_for_link"))
        assertEquals("a phone notification with no watch connected", "Kept for the next connection", say.stepCode("waits_for_watch"))
    }

    /** A trigger, condition or step whose plugin does not run: a readable name, never the bare key. */
    @Test fun aMissingProvidersPartIsNamedInWords() {
        val say = RoutineSay(res, true, f.patterns)
        assertEquals("Tides: high water", say.missing("js:tides/high_water"))
        assertEquals("Harbour: high water", say.missing("js:tides/high_water") { p -> "Harbour".takeIf { p == "js:tides" } })
        assertEquals("Door bell: rang", say.missing("plugin:door_bell/rang"))
        assertEquals("rang", say.missing("rang"))
    }

    @Config(qualifiers = "nl")
    @Test fun routinesInDutchWords() {
        val say = RoutineSay(res, true, f.patterns)
        val c = f.catalog
        assertEquals("Als een afspraak in Werk begint (10 min en 1 u vooraf)", say.trigger(f.calendar, c))
        assertEquals("Wacht tot je niet slaapt of rust", say.run(f.calendar, f.held(0), c))
        assertEquals(Shape.MOMENT, c.trigger(RoutineFixtures.RAIN)!!.shape)
    }

    private fun timeAt(days: List<String>) = io.github.excusemi.pulsesquared.routine.model.Routine("t", trigger = io.github.excusemi.pulsesquared.routine.model.Call(B.TIME_AT,
        mapOf(B.TIME to Arg.Scalar("07:30"), B.DAYS to Arg.Ids(days))))

    private fun daysCondition(days: List<String>, not: Boolean = false) =
        io.github.excusemi.pulsesquared.routine.model.ConditionCall(io.github.excusemi.pulsesquared.routine.model.Call(B.DAYS_C, mapOf(B.DAYS to Arg.Ids(days))), not)

    /** A time routine says every day, weekdays and the weekend as such; other days by name. */
    @Test fun daysInEnglishWords() {
        val say = RoutineSay(res, true, f.patterns)
        val c = f.catalog
        assertEquals("When it is 07:30 every day", say.trigger(timeAt(B.DAY_IDS), c))
        assertEquals("When it is 07:30 on weekdays", say.trigger(timeAt(B.DAY_IDS.take(5)), c))
        assertEquals("When it is 07:30 at the weekend", say.trigger(timeAt(listOf("sun", "sat")), c))
        assertEquals("When it is 07:30 on monday or friday", say.trigger(timeAt(listOf("fri", "mon")), c))
        assertEquals("it is Monday to Friday", say.condition(daysCondition(B.DAY_IDS.take(5)), c))
        assertEquals("It is not the weekend", say.conditionLine(daysCondition(B.DAY_IDS.drop(5), not = true), c))
    }

    @Config(qualifiers = "nl")
    @Test fun daysInDutchWords() {
        val say = RoutineSay(res, true, f.patterns)
        val c = f.catalog
        assertEquals("Als het 07:30 is, elke dag", say.trigger(timeAt(B.DAY_IDS), c))
        assertEquals("Als het 07:30 is, op werkdagen", say.trigger(timeAt(B.DAY_IDS.take(5)), c))
        assertEquals("Als het 07:30 is, in het weekend", say.trigger(timeAt(B.DAY_IDS.drop(5)), c))
        assertEquals("Als het 07:30 is, op monday of friday", say.trigger(timeAt(listOf("mon", "fri")), c))
        assertEquals("het weekend is", say.condition(daysCondition(B.DAY_IDS.drop(5)), c))
    }

    /**
     * Every built-in condition reads well standing alone (a row, the why-page) and after "Only if" (the sentence):
     * Dutch puts the verb second in the one and last in the other.
     */
    @Config(qualifiers = "nl")
    @Test fun conditionsInDutchStandAloneAndAfterOnlyIf() {
        val say = RoutineSay(res, true, f.patterns)
        val c = f.catalog
        val asleep = io.github.excusemi.pulsesquared.routine.model.ConditionCall(io.github.excusemi.pulsesquared.routine.model.Call(B.ASLEEP), not = true)
        assertEquals("je niet slaapt of rust", say.condition(asleep, c))
        assertEquals("Je slaapt niet en rust niet", say.conditionLine(asleep, c))
        val driving = io.github.excusemi.pulsesquared.routine.model.ConditionCall(io.github.excusemi.pulsesquared.routine.model.Call(B.DRIVING), not = true)
        assertEquals("Je rijdt niet", say.conditionLine(driving, c))
        for (d in f.builtin.conditions()) for (not in listOf(false, true)) {
            val line = d.line(not)
            assertTrue("${d.key} $not: $line", line.first().isUpperCase())
            // Standing alone the verb comes second: the line does not end on the verb the sentence ends on.
            val sentence = if (not) d.notSentence else d.sentence
            // "Je slaapt of rust" has no word after its verb: both ways read the same.
            if (d.key == B.ASLEEP && !not) continue
            assertFalse("${d.key} $not has its own line", line.equals(sentence, ignoreCase = true) && sentence.split(' ').size > 2)
        }
    }

    @Test fun conditionsInEnglishStandAlone() {
        for (d in f.builtin.conditions()) for (not in listOf(false, true)) {
            val sentence = if (not) d.notSentence else d.sentence
            assertEquals(d.key, sentence.replaceFirstChar { it.uppercase() }, d.line(not))
        }
    }

    /** A condition read from a Phone events source that is off says so on the page (it would never hold back). */
    @Test fun conditionShowsItsSourceOff() {
        val dnd = io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DND
        val env = RoutinePageEnv(f.catalog, sourcesOff = setOf(dnd))
        assertEquals(dnd, sourceOff(B.DND, env))
        assertNull("its source is on", sourceOff(B.ASLEEP, env))
        assertNull("the clock needs no source", sourceOff(B.WINDOW, env))
        assertEquals(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME,
            sourceOff(B.AWAY, RoutinePageEnv(f.catalog, sourcesOff = setOf(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME))))
    }

    /** The trigger list reads a place without a default as "...", never as the editor's "pick". */
    @Config(qualifiers = "nl")
    @Test fun triggerListHasNoPickWord() {
        val say = RoutineSay(res, true, f.patterns)
        val items = triggerItems(f.env, say)
        val arrived = items.first { it.id == B.ARRIVED }
        assertEquals("Als je bij $UNSET aankomt", arrived.subtitle)
        // Phone Finder's own line says what to choose on the watch.
        assertTrue(items.none { it.id != B.BUTTON && it.subtitle.orEmpty().split(' ').contains(res.getString(io.github.excusemi.pulsesquared.R.string.rp_pick)) })
    }

    /** "Otherwise": OK on Wait keeps a Wait's limit; a switch to Wait takes the trigger's own Wait; Skip is Skip. */
    @Test fun theOtherwiseDialogKeepsTheWaitLimit() {
        val r = f.rainRoutine.copy(otherwise = Otherwise.Wait(maxMinutes = 30))
        assertEquals(Otherwise.Wait(maxMinutes = 30), RoutineEdit.pickOtherwise(r, f.rain, wait = true))
        assertEquals(Otherwise.Skip, RoutineEdit.pickOtherwise(r, f.rain, wait = false))
        val trigger = f.rain.copy(defaultOtherwise = Otherwise.Wait(maxMinutes = 90))
        val skipping = f.rainRoutine.copy(otherwise = Otherwise.Skip)
        assertEquals(Otherwise.Wait(maxMinutes = 90), RoutineEdit.pickOtherwise(skipping, trigger, wait = true))
        assertEquals(Otherwise.Wait(), RoutineEdit.pickOtherwise(skipping, f.rain.copy(defaultOtherwise = Otherwise.Skip), wait = true))
    }

    /** A suggestion's asks go to the first page of the routine made from it, once. */
    @Test fun aSuggestionsAsksAreTakenOnce() {
        RoutineData.putAsks("rasks", listOf("trigger.calendars"))
        assertEquals(listOf("trigger.calendars"), RoutineData.takeAsks("rasks"))
        assertEquals(emptyList<String>(), RoutineData.takeAsks("rasks"))
    }

    /** A value chip that does not fit whole is not put in: no half "{token" at the end of a text near its limit. */
    @Test fun aValueThatDoesNotFitIsNotInserted() {
        assertEquals("Hi {name}!", ValueTokens.insert("Hi !", 3, 3, "{name}", 20))
        assertEquals("{name}", ValueTokens.insert("abc", 0, 3, "{name}", 6))
        assertNull(ValueTokens.insert("Hello there", 11, 11, "{name}", 14))
    }
}
