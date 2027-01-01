package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Run
import io.github.excusemi.pulsesquared.routine.engine.RunEnd
import io.github.excusemi.pulsesquared.routine.engine.StepRecord
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routine.model.ValueType
import org.robolectric.RuntimeEnvironment

/** Routines, a catalog and records made up for the routine pages' tests and pictures, in the language of the run. */
object RoutineFixtures {
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val nl get() = res.configuration.locales[0].language == "nl"

    /** The phone app (made up). */
    val dialer get() = Ref(RefKinds.APP, "com.example.dialer", if (nl) "Telefoon" else "Phone")
    val builtin get() = BuiltinRoutines({ res.getString(it) })

    const val RAIN = "js:weather/precipitation"

    /** A plugin's trigger, as a weather plugin declares it. */
    val rain get() = TriggerDef(RAIN, if (nl) "Regen of sneeuw op komst" else "Rain or snow coming",
        if (nl) "Als {kinds} binnen {before} begint" else "If {kinds} starts within {before}", Group.WEATHER, Shape.MOMENT, lead = "before",
        params = listOf(
            ParamSpec("kinds", if (nl) "Soort" else "Kind", ParamType.Enum(listOf(Option("any", if (nl) "regen of sneeuw" else "rain or snow"),
                Option("rain", if (nl) "regen" else "rain"), Option("snow", if (nl) "sneeuw" else "snow")), multi = true), default = Arg.Ids(listOf("any"))),
            ParamSpec("before", if (nl) "Hoe lang vooraf" else "How early", ParamType.Duration(listOf(15, 30, 60), 5, 360), default = Arg.Scalar("15")),
        ),
        values = listOf(ValueSpec("kind", if (nl) "Soort" else "Kind"), ValueSpec("start", if (nl) "Begin" else "Start", ValueType.TIME)))

    val rainSuggestion get() = SuggestionDef("js:weather/rain_soon", if (nl) "Regenwaarschuwing als je weg bent" else "Rain warning when you are out",
        if (nl) "Een bericht op het horloge 15 min voor regen begint, als je niet thuis bent en niet slaapt" else "A message on the watch 15 min before rain starts, when you are not at home and not asleep",
        Group.WEATHER, Routine("suggestion", trigger = Call(RAIN), steps = listOf(StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("{kind} {start}")))))))

    val catalog: RoutineCatalog get() = builtin.let { b ->
        RoutineCatalog.of(b.triggers() + rain, b.conditions(), b.steps(), b.suggestions() + rainSuggestion)
    }

    val work get() = Ref(RefKinds.CALENDAR, "c1", if (nl) "Werk" else "Work")
    val home get() = Ref(RefKinds.PLACE, B.HOME, if (nl) "Thuis" else "Home")
    val signal get() = Ref(RefKinds.APP, "org.signal", "Signal")
    val chat get() = Ref(RefKinds.APP, "com.example.chat", "Chat")
    val refs get() = RefResolver.of(work, home, signal, chat, dialer, Ref(RefKinds.CALENDAR, "c2", if (nl) "Gezin" else "Family"))

    /** What the phone saw of an app's notifications: made-up names. */
    val appNames get() = AppNames(listOf("Ann", "Bob"), listOf(if (nl) "Buren" else "Neighbours"), true, listOf("msg" to (if (nl) "Berichten" else "Messages"), "promo" to (if (nl) "Aanbiedingen" else "Offers")))

    val patterns get() = listOf(Option("list", if (nl) "Alleen in de lijst" else "Only in the list"), Option("normal", if (nl) "Trillen" else "Buzz", was = setOf("important", "urgent")), Option("ring", if (nl) "Overgaan als een oproep" else "Ring like a call"))

    val env get() = env()
    /** [notificationAccess] false: Android's notification access is off. [callsAsk]: Android does not allow all of the calls. */
    fun env(notificationAccess: Boolean = true, callsAsk: Boolean = false, callsHeard: Boolean = true, sourcesOff: Set<io.github.excusemi.pulsesquared.phoneevents.PhoneSource> = emptySet()) = RoutinePageEnv(catalog, refs, { k -> listOf(work, home, Ref(RefKinds.CALENDAR, "c2", if (nl) "Gezin" else "Family")).filter { it.kind == k } },
        patterns, providerName = { if (it == "js:weather") (if (nl) "Weer" else "Weather") else null }, appNames = { appNames }, sourcesOff = sourcesOff, notificationAccess = notificationAccess, callsAsk = callsAsk, callsHeard = callsHeard, dialer = dialer.id)

    /** A calendar reminder: Work, 10 min before, not while asleep, a message. */
    val calendar get() = Routine("rcal", on = true, trigger = Call(B.CAL_EVENT, mapOf(B.CALENDARS to Arg.Refs(listOf(work)), B.BEFORE to Arg.Ids(listOf("10", "60")))),
        conditions = listOf(ConditionCall(Call(B.ASLEEP), not = true)),
        steps = listOf(StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("{title}"), B.TEXT to Arg.Scalar("{time}, {location}"), B.PATTERN to Arg.Scalar("normal"))))))

    /** A rain warning that is off. */
    val rainRoutine get() = Routine("rrain", name = if (nl) "Regen onderweg" else "Rain while out", trigger = Call(RAIN, mapOf("kinds" to Arg.Ids(listOf("rain")), "before" to Arg.Scalar("15"))),
        conditions = listOf(ConditionCall(Call(B.AT, mapOf(B.PLACES to Arg.Refs(listOf(home)))), not = true)),
        steps = listOf(StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("{kind} {start}"))))))

    /** A routine whose calendar is gone: it does not work. */
    /** The calendar reminder just taken from its idea: no calendar picked yet. */
    val newCalendar get() = calendar.copy(id = "rnew", on = false, trigger = calendar.trigger.copy(args = calendar.trigger.args - B.CALENDARS))
    val broken get() = Routine("rgone", on = true, trigger = Call(B.CAL_EVENT, mapOf(B.CALENDARS to Arg.Refs(listOf(Ref(RefKinds.CALENDAR, "old", if (nl) "Oude club" else "Old club"))),
        B.BEFORE to Arg.Ids(listOf("30")))), steps = listOf(StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("{title}"))))))

    /** Phone notifications passed on. */
    val phone get() = Routine("rphone", on = true, trigger = Call(B.NOTIFICATION, mapOf(B.APPS to Arg.Refs(listOf(
        io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.withFilter(signal, io.github.excusemi.pulsesquared.notifications.AppFilter(people = listOf("Ann"), never = listOf("promo"))),
        chat)))),
        steps = listOf(StepCall("s1", Call(B.FORWARD, mapOf(B.PATTERN to Arg.Scalar("normal"), B.CALLS to Arg.Scalar("ring"))))))

    /** Phone calls on the watch, from [who] (null: everyone). */
    fun calls(who: io.github.excusemi.pulsesquared.notifications.AppFilter? = null) = Routine("rcalls", on = true,
        trigger = Call(B.CALL, who?.let { mapOf(B.WHO to io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.callers(it)!!) }.orEmpty()),
        conditions = listOf(ConditionCall(Call(B.ASLEEP), not = true)), steps = listOf(StepCall("s1", Call(B.FORWARD, mapOf(B.CALLS to Arg.Scalar("ring"))))))

    /** A message every morning, on every day. */
    val morning get() = Routine("rmorning", on = true, trigger = Call(B.TIME_AT, mapOf(B.TIME to Arg.Scalar("07:30"), B.DAYS to Arg.Ids(B.DAY_IDS))),
        steps = listOf(StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar(if (nl) "Goedemorgen" else "Good morning"))))))

    fun rows(now: Long): List<RoutineRow> {
        val c = catalog
        val say = RoutineSay(res, true, patterns)
        return listOf(calendar, rainRoutine, broken, phone, morning).map { r ->
            RoutineRow(r, say.title(r, c), RoutineEdit.group(r, c), RoutineHealth.of(r, c, refs), if (r.id == "rcal") now + 42 * 60_000 else null)
        }
    }

    fun run(now: Long) = Run("n1", "rcal", "w1", now - 25 * 60_000, "o1", RunEnd.FIRED,
        steps = listOf(StepRecord("s1", true, "sent", 7)), values = mapOf("title" to "Stand-up", "time" to (now - 15 * 60_000).toString(), "location" to if (nl) "Zaal 2" else "Room 2"))

    fun held(now: Long) = Run("n2", "rcal", "w1", now - 3 * 3_600_000, "o2", RunEnd.HELD, Part.Condition(0), "condition:app:sleep/asleep")

    /** Activity's rows of routine runs. */
    fun ran(now: Long): List<io.github.excusemi.pulsesquared.ui.activity.ActivityEntry.RoutineRan> {
        val say = RoutineSay(res, true, patterns)
        return listOf(run(now), held(now)).map { r -> io.github.excusemi.pulsesquared.ui.activity.ActivityEntry.RoutineRan(r.id, r.routine, r.at, say.title(calendar, catalog), say.run(calendar, r, catalog)) }
    }

    fun message(now: Long) = WatchMessageRecord(7, "rt:o1:s1", "rcal", "n1", "s1", "w1", now - 25 * 60_000, WatchMessageRecord.SENT, "Stand-up",
        "09:30, " + (if (nl) "Zaal 2" else "Room 2"), now)
}
