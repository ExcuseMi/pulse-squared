package io.github.excusemi.pulsesquared.suggestions

import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.notifications.PhoneAppsRule
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderStore
import io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.BindingStore
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.WatchButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ready-made routines: each writes exactly what the person could set by hand, nothing else, and undoes exactly. */
class SuggestionsTest {
    private class MapStore(val map: MutableMap<String, String> = sortedMapOf()) : KeyValueStore {
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    private val w = "watch1"
    private val home = CalendarInfo("phone:1", "Personal", CalendarSource.PHONE)
    private val bins = CalendarInfo("link:bins", "Afval", CalendarSource.LINK)
    private val all = SuggestionFacts(listOf(home, bins), location = true, home = true, dnd = true, phoneApps = true, notifications = true, button = true,
        light = io.github.excusemi.pulsesquared.autolight.LightControls("auto_light", "light_duration", listOf("short", "long")), sleep = true,
        face = true, tide = true, driving = true, hrAllDay = true,
        subjects = io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.entries.map { it.id }.toSet(),
        places = listOf("Work"), homeAssistant = true)

    /** Turns [s] on through an [UndoStore] over a fresh store; the store's values before, after, and the undo. */
    private fun made(s: Suggestion, pick: String? = null, todo: Boolean = false, seed: (WatchStore) -> Unit = {}): Triple<Map<String, String>, MapStore, UndoStore> {
        val kv = MapStore()
        seed(WatchStore(kv))
        val before = kv.map.toMap()
        val undo = UndoStore(kv)
        Suggestions.apply(s, WatchStore(undo), w, pick, todo)
        return Triple(before, kv, undo)
    }

    /** A bin feed of to-dos (each due at the put-out time): at the time, or right on arriving home up to 2 h before; until 07:00. */
    @Test fun binsOfToDosAtThePutOutTimeOrOnArrivingHome() {
        val (before, kv, undo) = made(Suggestion.BINS, bins.id, todo = true)
        val store = WatchStore(kv)
        val reminders = ReminderStore(store)
        val s = reminders.setup(w, bins.id)
        assertTrue(s.on)
        assertFalse(s.eveningBefore)
        assertEquals(0, s.leads.single())
        assertEquals(120, s.earlyHomeMinutes)
        assertEquals(WaitUntil.NEXT_MORNING, s.waitUntil)
        val scope = reminders.sources.scopeOf(CalendarProvider.key(bins.id), w)
        assertEquals(WhenChoice(on = true, custom = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID)))), WhenStore(store).saved(scope, WhenFeature.CALENDAR_REMINDERS, bins.id))
        assertTrue(Suggestions.done(Suggestion.BINS, store, w))
        assertFalse(Suggestions.done(Suggestion.CALENDAR, store, w))
        assertUndone(before, kv, undo)
    }

    /** Calendar reminders for a calendar of to-dos wait until 07:00 the next morning: "the event starts" would never wait. */
    @Test fun calendarRemindersOfToDosWaitUntilTheMorning() {
        val (_, kv, _) = made(Suggestion.CALENDAR, bins.id, todo = true)
        assertEquals(CalendarSetup(on = true, waitUntil = WaitUntil.NEXT_MORNING), ReminderStore(WatchStore(kv)).setup(w, bins.id))
    }

    private fun names(before: Map<String, String>, after: Map<String, String>): Set<String> =
        (before.keys + after.keys).filter { before[it] != after[it] }.map { it.substringBefore('@') }.toSet()

    private fun assertUndone(before: Map<String, String>, kv: MapStore, undo: UndoStore) {
        undo.undo()
        assertEquals(before, kv.map.toMap())
    }

    @Test fun nothingIsOnBeforeTheTap() {
        val store = WatchStore(MapStore())
        // The watch button rings the phone until the person changes it: nothing to suggest there.
        val open = Suggestion.entries - Suggestion.FIND_PHONE
        assertEquals(open, Suggestions.rows(store, w, all).map { it.suggestion })
        open.forEach { assertFalse(it.name, Suggestions.done(it, store, w)) }
    }

    /** On my way home: a Send a message step at the end of the watch button's list, with the way and recipient picked; only with Home set. */
    @Test fun onMyWayHomeAddsAMessageStepToTheButton() {
        val pick = Suggestions.onMyWayPick("sms", " +32 470 12 34 56 ")
        val (before, kv, undo) = made(Suggestion.ON_MY_WAY, pick)
        val store = WatchStore(kv)
        val steps = ButtonPlan.decode(store.get(w, WatchButton.KEY)?.value).steps
        assertEquals(ButtonStep.Ring, steps.first())
        val send = (steps.last() as ButtonStep.Action).step
        assertEquals(AutomationsProvider.key(AutomationsProvider.SEND), send.action)
        assertEquals("sms", send.params[AutomationsProvider.F_CHANNEL])
        assertEquals("+32 470 12 34 56", send.params[AutomationsProvider.F_TO])
        assertEquals("On my way home, {near}, about {distance} away.", send.params[AutomationsProvider.F_TEXT])
        // Silent when sent, the watch told when not.
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE, send.params[AutomationsProvider.F_SENT_PATTERN])
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT, send.params[AutomationsProvider.F_FAILED_PATTERN])
        assertTrue(Suggestions.done(Suggestion.ON_MY_WAY, store, w))
        assertFalse(Suggestion.ON_MY_WAY in Suggestions.rows(store, w, all).map { it.suggestion })
        assertUndone(before, kv, undo)
        // Without Home (or a watch button) it is not offered at all.
        assertFalse(Suggestion.ON_MY_WAY in Suggestions.rows(WatchStore(MapStore()), w, all.copy(home = false)).map { it.suggestion })
        assertFalse(Suggestion.ON_MY_WAY in Suggestions.rows(WatchStore(MapStore()), w, all.copy(button = false)).map { it.suggestion })
        assertEquals("sms" to "x", Suggestions.onMyWayOf(Suggestions.onMyWayPick("sms", "x")))
        assertNull(Suggestions.onMyWayOf("no recipient"))
    }

    /** Arrived safely: a phone-only routine on arriving at the place picked, a message to the person picked, the watch told only when it failed. */
    @Test fun arrivedSafelySendsAMessageOnArriving() {
        val pick = Suggestions.arrivedPick(Trigger(TriggerKind.AREA_ENTERED, "Work"), "sms", " +32 470 12 34 56 ")
        val (before, kv, undo) = made(Suggestion.ARRIVED_SAFELY, pick)
        val store = WatchStore(kv)
        val b = BindingStore(store).all().single()
        assertEquals(Trigger(TriggerKind.AREA_ENTERED, "Work"), b.trigger)
        assertTrue(b.on)
        val send = b.actions.single()
        assertEquals(AutomationsProvider.key(AutomationsProvider.SEND), send.action)
        assertEquals("+32 470 12 34 56", send.params[AutomationsProvider.F_TO])
        assertEquals(Suggestions.ARRIVED_TEXT, send.params[AutomationsProvider.F_TEXT])
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE, send.params[AutomationsProvider.F_SENT_PATTERN])
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT, send.params[AutomationsProvider.F_FAILED_PATTERN])
        assertNull(io.github.excusemi.pulsesquared.providers.core.BindingRules.problem(b) { null })
        assertTrue(Suggestions.done(Suggestion.ARRIVED_SAFELY, store, w))
        assertUndone(before, kv, undo)
        // Offered on any watch; it needs a place: home or an area.
        val none = all.copy(home = false, places = emptyList(), notifications = false)
        assertEquals(listOf(Need.PLACE), Suggestions.rows(WatchStore(MapStore()), w, none).single { it.suggestion == Suggestion.ARRIVED_SAFELY }.missing)
        assertEquals(listOf(Trigger(TriggerKind.HOME_ENTERED), Trigger(TriggerKind.AREA_ENTERED, "Work")), Suggestions.arrivePlaces(all))
        assertNull(Suggestions.arrivedOf("home_entered\nsms"))
        assertNull(Suggestions.arrivedOf("fell_asleep\nsms\nx"))
    }

    /** Home Assistant at bedtime: falling asleep turns on the scene picked; only offered while Home Assistant is on, needs Sleep. */
    @Test fun homeAssistantAtBedtime() {
        val (before, kv, undo) = made(Suggestion.HA_BEDTIME, Suggestions.haPick(Suggestions.HA_SCRIPT, " script.goodnight "))
        val store = WatchStore(kv)
        val b = BindingStore(store).all().single()
        assertEquals(Trigger(TriggerKind.FELL_ASLEEP), b.trigger)
        assertEquals(ActionStep(Suggestions.HA_SCRIPT, mapOf(Suggestions.HA_ENTITY to "script.goodnight")), b.actions.single())
        assertNull(io.github.excusemi.pulsesquared.providers.core.BindingRules.problem(b) { null })
        assertTrue(Suggestions.done(Suggestion.HA_BEDTIME, store, w))
        assertUndone(before, kv, undo)
        assertFalse(Suggestion.HA_BEDTIME in Suggestions.rows(WatchStore(MapStore()), w, all.copy(homeAssistant = false)).map { it.suggestion })
        assertEquals(listOf(Need.SLEEP), Suggestions.rows(WatchStore(MapStore()), w, all.copy(sleep = false)).single { it.suggestion == Suggestion.HA_BEDTIME }.missing)
        assertNull(Suggestions.haOf(Suggestions.haPick("plugin:tasker/run", "x")))
        assertNull(Suggestions.haOf(Suggestions.haPick(Suggestions.HA_SCENE, " ")))
    }

    @Test fun calendarReminders() {
        val (before, kv, undo) = made(Suggestion.CALENDAR, home.id)
        val store = WatchStore(kv)
        val setup = ReminderStore(store).setup(w, home.id)
        assertEquals(CalendarSetup(on = true), setup)
        assertEquals(10, setup.leads.single())
        // Only the calendar's setup and its source setup.
        assertEquals(setOf(ReminderStore.SETUPS, SourceStore.setupName(CalendarProvider.key(home.id))), names(before, kv.map))
        assertTrue(Suggestions.done(Suggestion.CALENDAR, store, w))
        assertFalse(Suggestions.done(Suggestion.BINS, store, w))
        // The calendar on is not offered again for the other suggestion.
        assertEquals(listOf(bins), Suggestions.calendars(store, w, all))
        assertUndone(before, kv, undo)
        assertFalse(Suggestions.done(Suggestion.CALENDAR, WatchStore(kv), w))
    }

    @Test fun binsTheEveningBeforeWhenHome() {
        val (before, kv, undo) = made(Suggestion.BINS, bins.id)
        val store = WatchStore(kv)
        val reminders = ReminderStore(store)
        val s = reminders.setup(w, bins.id)
        assertTrue(s.on)
        assertTrue(s.eveningBefore)
        assertEquals(19 * 60, s.eveningMinutes)
        assertEquals(120, s.earlyHomeMinutes)
        assertEquals(WaitUntil.NEXT_MORNING, s.waitUntil)
        val scope = reminders.sources.scopeOf(CalendarProvider.key(bins.id), w)
        val rule = WhenStore(store).saved(scope, WhenFeature.CALENDAR_REMINDERS, bins.id)
        assertEquals(WhenChoice(on = true, custom = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID)))), rule)
        assertTrue(Suggestions.done(Suggestion.BINS, store, w))
        assertFalse(Suggestions.done(Suggestion.CALENDAR, store, w))
        assertUndone(before, kv, undo)
    }

    @Test fun batteryLowTurnsOnItsSourceOnly() {
        for ((s, key) in listOf(Suggestion.BATTERY_LOW to Suggestions.batteryKey)) {
            val (before, kv, undo) = made(s)
            val src = SourceStore(WatchStore(kv)).saved(key, w)
            assertTrue(s.name, src?.on == true)
            assertEquals(s.name, setOf(SourceStore.setupName(key)), names(before, kv.map))
            assertTrue(Suggestions.done(s, WatchStore(kv), w))
            assertUndone(before, kv, undo)
            assertNull(SourceStore(WatchStore(kv)).saved(key, w))
        }
    }

    @Test fun findMyPhonePutsTheRingFirstAndKeepsTheRest() {
        val other = ButtonStep.Action(ActionStep(AutomationsProvider.key(AutomationsProvider.BUZZ)))
        val (before, kv, undo) = made(Suggestion.FIND_PHONE) { it.put(w, WatchButton.KEY, ButtonPlan(listOf(other)).encode()) }
        assertEquals(listOf(ButtonStep.Ring, other), ButtonPlan.decode(WatchStore(kv).get(w, WatchButton.KEY)?.value).steps)
        assertEquals(setOf(WatchButton.KEY), names(before, kv.map))
        assertUndone(before, kv, undo)
        // Never set: the ring is the button's default, nothing to suggest.
        assertTrue(Suggestions.done(Suggestion.FIND_PHONE, WatchStore(MapStore()), w))
    }

    /** One tap: Normal and Important only in the list during Do Not Disturb, app-wide; no routine, no rule. */
    @Test fun quietWatchOnDndSetsNormalAndImportantToOnlyInTheListDuringDnd() {
        val (before, kv, undo) = made(Suggestion.QUIET_DND)
        val p = io.github.excusemi.pulsesquared.notifications.BuzzPatterns(kv)
        assertEquals(mapOf(BuzzPattern.NORMAL to BuzzPattern.LIST, BuzzPattern.IMPORTANT to BuzzPattern.LIST), p.dndChoices())
        assertEquals(BuzzPattern.URGENT, p.get(BuzzPattern.URGENT).dnd)
        val store = WatchStore(kv)
        assertTrue(io.github.excusemi.pulsesquared.routines.WhileStore(store).all(w).isEmpty())
        assertNull(WhenStore(store).saved(w, WhenFeature.NOTIFICATIONS))
        assertTrue(Suggestions.done(Suggestion.QUIET_DND, store, w))
        assertUndone(before, kv, undo)
        // The rule or routine of before still counts as done: nobody is asked again.
        val old = MapStore()
        WhenStore(WatchStore(old)).saveChoice(w, WhenFeature.NOTIFICATIONS, WhenChoice(on = true, custom = Rule(listOf(Condition.Dnd(Mode.NOT_WHEN)))))
        assertTrue(Suggestions.done(Suggestion.QUIET_DND, WatchStore(old), w))
    }

    @Test fun phoneSilentHoldsPhoneAppsBackWhileDoNotDisturb() {
        val c = WhenChoice(on = true, custom = Rule(listOf(Condition.Dnd(Mode.NOT_WHEN))))
        val at = java.time.LocalDateTime.of(2026, 12, 2, 14, 0)
        val snap = ConditionsSnapshot(at, null, asleep = false, driving = false, areas = emptySet(), dark = false, dnd = true, worn = true)
        assertTrue(PhoneAppsRule.heldBack(c, snap) != null)
        assertNull(PhoneAppsRule.heldBack(c, snap.copy(dnd = false)))
        // No rule, the default Always: nothing held.
        assertNull(PhoneAppsRule.heldBack(null, snap))
        assertNull(PhoneAppsRule.heldBack(WhenChoice.first(WhenFeature.NOTIFICATIONS).copy(on = true), snap))
    }

    /** The low tide walk: a note on the watch when low tide is an hour away, in the daytime; only on a watch with tide. */
    @Test fun lowTideWalkNotesOnTheWatchInTheDaytime() {
        val (before, kv, undo) = made(Suggestion.LOW_TIDE_WALK)
        val store = WatchStore(kv)
        val b = BindingStore(store).all().single()
        assertEquals(Trigger(TriggerKind.FACT_TRUE, "app:tide/low_within_1h"), b.trigger)
        assertEquals(listOf(ActionStep("app:automations/message", mapOf("title" to "Low tide in 1 hour", "text" to "Time for a walk on the beach"))), b.actions)
        assertEquals(WhenChoice(on = true, custom = Rule(listOf(Condition.TimeWindow(8 * 60, 20 * 60)))),
            WhenStore(store).saved(SourceStore.ALL, WhenFeature.BINDING, b.scope))
        assertTrue(Suggestions.done(Suggestion.LOW_TIDE_WALK, store, w))
        assertUndone(before, kv, undo)
        assertFalse(Suggestion.LOW_TIDE_WALK in Suggestions.rows(WatchStore(MapStore()), w, all.copy(tide = false)).map { it.suggestion })
    }

    /** Time for bed: one note on the watch once sleep left drops below 7 h, only while awake; nothing is on before the tap. */
    @Test fun timeForBedNotesOnTheWatchWhileAwake() {
        assertFalse(Suggestions.done(Suggestion.TIME_FOR_BED, WatchStore(MapStore()), w))
        assertTrue(Suggestion.TIME_FOR_BED in Suggestions.rows(WatchStore(MapStore()), w, all).map { it.suggestion })
        val (before, kv, undo) = made(Suggestion.TIME_FOR_BED)
        val store = WatchStore(kv)
        val b = BindingStore(store).all().single()
        assertEquals(Trigger(TriggerKind.SLEEP_LEFT, "420"), b.trigger)
        assertEquals(listOf(ActionStep("app:automations/message", mapOf("title" to "Time for bed", "text" to "Bed now: {sleep_left} of sleep until {wake}"))), b.actions)
        assertTrue(b.on)
        assertEquals(WhenChoice(on = true, preset = "awake"), WhenStore(store).saved(SourceStore.ALL, WhenFeature.BINDING, b.scope))
        assertEquals(Rule(listOf(Condition.Asleep(Mode.NOT_WHEN))), WhenStore(store).saved(SourceStore.ALL, WhenFeature.BINDING, b.scope)!!.rule(WhenFeature.BINDING))
        assertTrue(Suggestions.done(Suggestion.TIME_FOR_BED, store, w))
        assertFalse(Suggestion.TIME_FOR_BED in Suggestions.rows(store, w, all).map { it.suggestion })
        assertUndone(before, kv, undo)
    }

    @Test fun unmetNeedsAreSaid() {
        val none = SuggestionFacts(notifications = true, button = true)
        val rows = Suggestions.rows(WatchStore(MapStore()), w, none).associate { it.suggestion to it.missing }
        assertEquals(listOf(Need.CALENDAR), rows[Suggestion.CALENDAR])
        assertEquals(listOf(Need.CALENDAR, Need.HOME), rows[Suggestion.BINS])
        // The quiet watch needs no phone notifications.
        assertEquals(listOf(Need.DND), rows[Suggestion.QUIET_DND])
        assertEquals(emptyList<Need>(), rows[Suggestion.BATTERY_LOW])
    }

    @Test fun whatTheWatchCannotDoIsNotSuggested() {
        val classic = SuggestionFacts(notifications = false, button = false, location = true)
        // Only the phone-only idea, which needs nothing of the watch.
        assertEquals(listOf(Suggestion.ARRIVED_SAFELY), Suggestions.rows(WatchStore(MapStore()), w, classic).map { it.suggestion })
    }

    /** Light only when it's useful: the routine "Watch light" with both cases, asleep first, then dark. */
    @Test fun theLightIdeaMakesTheRoutineWatchLightWithBothCases() {
        val store = WatchStore(MapStore())
        val line = Suggestions.applyLight(Suggestion.LIGHT_USEFUL, store, w, all, "Watch light")
        assertEquals("Routines: template light_useful turned on ($w): new routine \"Watch light\", otherwise auto_light off, light_duration short; " +
            "case 1 (asleep) added to \"Watch light\"", line)
        val r = io.github.excusemi.pulsesquared.routines.WhileStore(store).get(w, io.github.excusemi.pulsesquared.routines.WhileRoutine.LIGHT)!!
        assertEquals(listOf(Rule(listOf(Condition.Asleep())), Rule(listOf(Condition.Dark()))), r.cases.rules.map { it.rule })
        assertTrue(Suggestions.done(Suggestion.LIGHT_USEFUL, store, w, all.light))
        // Sleep is not needed: without it only the dark case acts.
        assertEquals(listOf(Need.LOCATION), Suggestions.rows(WatchStore(MapStore()), w, all.copy(sleep = false, location = false)).first { it.suggestion == Suggestion.LIGHT_USEFUL }.missing)
        // No auto light on the watch: no light idea.
        assertTrue(Suggestions.rows(WatchStore(MapStore()), w, all.copy(light = null)).none { it.suggestion == Suggestion.LIGHT_USEFUL })
    }

    /** A face idea with the face of the rest of the time picked: its case and that face as Otherwise. */
    @Test fun theFaceIdeasMakeTheRoutineWatchFace() {
        val store = WatchStore(MapStore())
        val f = all.copy(faceNow = mapOf("watch_face" to "custom", "custom_slot" to "steps"))
        // The face shown now is known: it is the rest of the time, nothing to ask.
        assertFalse(Suggestions.asksFallbackFace(store, w, f))
        assertEquals("Routines: template face_night turned on ($w): new routine \"Watch face\", otherwise watch_face custom, custom_slot steps",
            Suggestions.applyFace(Suggestion.FACE_NIGHT, store, w, f, "Watch face"))
        assertEquals("Routines: template face_driving turned on ($w): case 1 (driving) added to \"Watch face\"", Suggestions.applyFace(Suggestion.FACE_DRIVING, store, w, f, "Watch face"))
        assertTrue(Suggestions.done(Suggestion.FACE_NIGHT, store, w))
        assertFalse(Suggestions.done(Suggestion.FACE_TIDE, store, w))
        assertEquals(listOf(Need.DRIVING), Suggestions.rows(WatchStore(MapStore()), w, all.copy(driving = false)).first { it.suggestion == Suggestion.FACE_DRIVING }.missing)
        assertTrue(Suggestions.rows(WatchStore(MapStore()), w, all.copy(tide = false)).none { it.suggestion == Suggestion.FACE_TIDE })
    }

    /** The face shown now not read: a face idea asks for the rest of the time, and sets it as the routine's Otherwise. */
    @Test fun aFaceIdeaAddsTheFaceOfTheRestOfTheTime() {
        val store = WatchStore(MapStore())
        assertTrue(Suggestions.asksFallbackFace(store, w, all))
        val pick = io.github.excusemi.pulsesquared.autoface.FaceRules.encode(io.github.excusemi.pulsesquared.autoface.Face.CUSTOM_STEPS)
        Suggestions.applyFace(Suggestion.FACE_NIGHT, store, w, all, "Watch face", pick)
        val r = io.github.excusemi.pulsesquared.routines.FaceRoutine.owner(io.github.excusemi.pulsesquared.routines.WhileStore(store).all(w))!!
        assertEquals(io.github.excusemi.pulsesquared.autoface.Face.CUSTOM_STEPS, io.github.excusemi.pulsesquared.routines.FaceRoutine.face(r.cases.otherwise))
        assertEquals(1, r.cases.rules.size)
        assertFalse(Suggestions.asksFallbackFace(store, w, all))
    }

    /** The ideas merged into one: the old ones are gone, and a routine made from an old one counts as the new idea made. */
    @Test fun mergedIdeasReplaceTheOldOnes() {
        val keys = Suggestion.entries.map { it.key }
        listOf("rain_buzz", "light_after_dark", "light_off_asleep", "face_day", "face_evening", "hourly_daytime", "step_daytime", "sound_quiet_dnd")
            .forEach { assertFalse(it, it in keys) }
        for ((old, merged) in listOf(io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.HOURLY_DAYTIME to Suggestion.HOURLY_OFF_ASLEEP, io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.STEP_DAYTIME to Suggestion.STEP_WORK_HOURS)) {
            val store = WatchStore(MapStore())
            val before = Suggestions.applySubject(old, store, w, emptyMap(), "x")
            val r = io.github.excusemi.pulsesquared.routines.WhileStore(store).all(w).single()
            assertTrue(before, Suggestions.done(merged, store, w))
            // The old routine stays as it was: nothing rewrites it.
            assertEquals(r, io.github.excusemi.pulsesquared.routines.WhileStore(store).all(w).single())
        }
        // The light's old "after dark" alone: the light idea is made.
        val store = WatchStore(MapStore())
        val light = all.light!!
        io.github.excusemi.pulsesquared.routines.WhileStore(store).put(w,
            io.github.excusemi.pulsesquared.routines.LightRoutine.apply(io.github.excusemi.pulsesquared.routines.LightRoutine.Template.AFTER_DARK, emptyList(), light, emptyMap(), "Watch light").routine)
        assertTrue(Suggestions.done(Suggestion.LIGHT_USEFUL, store, w, light))
        // Hourly signal only while awake: on the rest of the time.
        val hourly = WatchStore(MapStore())
        Suggestions.applySubject(io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.HOURLY_OFF_ASLEEP, hourly, w, mapOf("hourly_signal" to "off"), "Hourly signal")
        assertEquals(mapOf("hourly_signal" to "on"), io.github.excusemi.pulsesquared.routines.WhileStore(hourly).all(w).single().cases.otherwise)
    }

    /** Every idea, turned on with what it asks, writes a routine or setting that can run (a routine with nothing on the watch is refused). */
    @Test fun everyIdeaBuildsAValidRoutine() {
        val words = object : AutomationsProvider.Words { override fun t(key: String) = key }
        val actions = AutomationsProvider.provider(words).actions.associateBy { AutomationsProvider.key(it.id) }
        val picks = mapOf(Suggestion.CALENDAR to home.id, Suggestion.BINS to bins.id,
            Suggestion.ON_MY_WAY to Suggestions.onMyWayPick("sms", "+32 470 12 34 56"), Suggestion.ARRIVED_SAFELY to Suggestions.arrivedPick(Trigger(TriggerKind.HOME_ENTERED), "sms", "+32 470 12 34 56"),
            Suggestion.HA_BEDTIME to Suggestions.haPick(Suggestions.HA_SCENE, "scene.night"))
        for (s in Suggestion.entries) {
            val kv = MapStore()
            val store = WatchStore(kv)
            if (s == Suggestion.FIND_PHONE) store.put(w, WatchButton.KEY, ButtonPlan(emptyList()).encode())
            val before = kv.map.toMap()
            if (Suggestions.routineTemplate(s)) assertTrue(s.name, Suggestions.applyRoutine(s, store, w, all, "Watch light" to "Watch face", null) != null)
            else Suggestions.apply(s, store, w, picks[s])
            assertTrue(s.name, kv.map != before)
            assertTrue(s.name, Suggestions.done(s, store, w, all.light))
            BindingStore(store).all().forEach { b -> assertNull(s.name, io.github.excusemi.pulsesquared.providers.core.BindingRules.problem(b) { actions[it] }) }
            io.github.excusemi.pulsesquared.routines.WhileStore(store).all(w).forEach { r -> assertTrue(s.name, r.on && r.cases.rules.isNotEmpty()) }
        }
    }

    @Test fun freshUntilThreeThingsAreSetUp() {
        assertTrue(Suggestions.fresh(0))
        assertTrue(Suggestions.fresh(2))
        assertFalse(Suggestions.fresh(3))
    }
}
