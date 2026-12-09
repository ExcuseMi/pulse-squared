package io.github.excusemi.pulsesquared.suggestions

import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderStore
import io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingStore
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.WatchButton

/**
 * A ready-made routine on the Routines tab: one tap ("Turn on") makes the real thing with sensible defaults, so it shows
 * and changes like anything the person made. Nothing is switched on without that tap. [pick]: it asks which calendar.
 */
enum class Suggestion(val key: String, val pick: Boolean = false) {
    CALENDAR("calendar", pick = true),
    BINS("bins", pick = true),
    FIND_PHONE("find_phone"),
    /**
     * A watch button press sends "On my way home" with the general area, the distance to Home and the arrival time.
     * Asks which way to send and to whom ([Suggestions.onMyWayPick]). Only offered when Home is set.
     */
    ON_MY_WAY("on_my_way", pick = true),
    BATTERY_LOW("battery_low"),
    /** One tap: Normal and Important play Only in the list during Do Not Disturb ([Suggestions.QUIET_PATTERNS]). */
    QUIET_DND("quiet_dnd"),
    /** The routine "Watch light" ([io.github.excusemi.pulsesquared.routines.LightRoutine]) with both its cases: on after dark, off while asleep. */
    LIGHT_USEFUL("light_useful"),
    /**
     * The face's ready-made routines: cases of the routine "Watch face" ([io.github.excusemi.pulsesquared.routines.FaceRoutine]).
     * Where the routine would have no face for the rest of the time, they ask for one first ([Suggestions.asksFallbackFace]).
     */
    FACE_NIGHT("face_night"),
    FACE_DRIVING("face_driving"),
    FACE_WAKING("face_waking"),
    FACE_HR_HIGH("face_hr_high"),
    FACE_TIDE("face_tide"),
    /** A note on the watch an hour before low tide, in the daytime: a routine on the tide fact ([Suggestions.isLowTideWalk]). */
    LOW_TIDE_WALK("low_tide_walk"),
    /**
     * The ready-made routines of the hourly signal, the step reminder, the watch sound and the heart rate sensor: cases
     * of their routines ([io.github.excusemi.pulsesquared.routines.SubjectRoutines]). The key is the template's.
     */
    HOURLY_OFF_ASLEEP("hourly_off_asleep"),
    STEP_WORK_HOURS("step_work_hours"),
    SOUND_QUIET_ASLEEP("sound_quiet_asleep"),
    HR_NIGHT("hr_night"),
    /**
     * Arriving at a place picked (home or an area) sends a message to someone picked: a phone-only routine, the watch
     * told only when it was not sent. Asks where, which way and to whom ([Suggestions.arrivedPick]).
     */
    ARRIVED_SAFELY("arrived_safely", pick = true),
    /**
     * Falling asleep (the phone's sleep detection) turns on a Home Assistant scene or runs a script picked: a phone-only
     * routine. Only offered while Home Assistant is on. Asks which ([Suggestions.haPick]).
     */
    HA_BEDTIME("ha_bedtime", pick = true),
    /**
     * In the evening, once sleep left if going to bed now drops below [Suggestions.BED_MINUTES], one note on the watch
     * ("Bed now: 6 h of sleep until 07:00"): a routine on "Sleep left drops below…", only while awake ([Suggestions.isTimeForBed]).
     */
    TIME_FOR_BED("time_for_bed"),
}

/** What a suggestion needs before it can work; each one says so ("Needs: a calendar") and links where it is set. */
enum class Need { CALENDAR, LOCATION, HOME, DND, PHONE_APPS, SLEEP, DRIVING, HR_ALL_DAY, PLACE }

/**
 * What the person has, read in the background: the shared calendars, the location permission, home set with its status
 * on, the Do Not Disturb status on, phone apps sent to this watch; and what the watch can do ([notifications]: it shows
 * them; [button]: the phone-finder button).
 */
data class SuggestionFacts(
    val calendars: List<CalendarInfo> = emptyList(),
    val location: Boolean = false,
    val home: Boolean = false,
    val dnd: Boolean = false,
    val phoneApps: Boolean = false,
    val notifications: Boolean = true,
    val button: Boolean = false,
    /** The calendars whose items are to-dos (a link's VTODOs, each due at its moment: the bin feed's put-out time). */
    val todoCalendars: Set<String> = emptySet(),
    /** The watch's light settings (null: no auto light); [lightNow] their values as last read (as routines keep them). */
    val light: io.github.excusemi.pulsesquared.autolight.LightControls? = null,
    val lightNow: Map<String, String> = emptyMap(),
    /** Sleep under Places and phone is on. */
    val sleep: Boolean = false,
    /** The watch's face can be set ([faceNow]: the face and its item as last read); [tide]: it has the Tide face. */
    val face: Boolean = false,
    val faceNow: Map<String, String> = emptyMap(),
    val tide: Boolean = false,
    /** Driving under Places and phone is on; the watch measures heart rate all day. */
    val driving: Boolean = false,
    val hrAllDay: Boolean = false,
    /** The subjects whose setting the watch has ([io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject] ids); [subjectNow] their values as last read. */
    val subjects: Set<String> = emptySet(),
    val subjectNow: Map<String, String> = emptyMap(),
    /** The areas' names, while arriving and leaving places is on (home is [home]). */
    val places: List<String> = emptyList(),
    /** Home Assistant is on: its actions can be steps. */
    val homeAssistant: Boolean = false,
    /** What this build cannot give at all (a sensing the phone's build lacks): an idea that needs it says so. */
    val notInBuild: Set<Need> = emptySet(),
)

/**
 * One suggestion as the tab shows it: what is still missing (empty: it can be turned on). [notInBuild]: it needs
 * what this build does not have; it says so, without a button, after the others.
 */
data class SuggestionRow(val suggestion: Suggestion, val missing: List<Need>, val notInBuild: Boolean = false)

/** The suggestions: which fit the watch, which are done already, what each needs, and what one tap writes. Android-free. */
object Suggestions {
    /** Fewer than this many things set up (notifications on and routines, the button not counted): the fresh view. */
    const val FEW = 3

    val BIN_RULE = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID)))

    fun fresh(setUp: Int): Boolean = setUp < FEW

    fun needs(s: Suggestion): List<Need> = when (s) {
        Suggestion.CALENDAR -> listOf(Need.CALENDAR)
        Suggestion.BINS -> listOf(Need.CALENDAR, Need.HOME)
        Suggestion.LIGHT_USEFUL, Suggestion.FACE_TIDE, Suggestion.LOW_TIDE_WALK -> listOf(Need.LOCATION)
        Suggestion.BATTERY_LOW, Suggestion.FIND_PHONE, Suggestion.ON_MY_WAY -> emptyList()
        Suggestion.QUIET_DND -> listOf(Need.DND)
        Suggestion.FACE_DRIVING -> listOf(Need.DRIVING)
        Suggestion.FACE_HR_HIGH -> listOf(Need.HR_ALL_DAY)
        Suggestion.FACE_NIGHT -> listOf(Need.SLEEP, Need.LOCATION)
        Suggestion.FACE_WAKING -> emptyList()
        Suggestion.HOURLY_OFF_ASLEEP, Suggestion.SOUND_QUIET_ASLEEP -> listOf(Need.SLEEP)
        Suggestion.STEP_WORK_HOURS, Suggestion.HR_NIGHT -> emptyList()
        Suggestion.ARRIVED_SAFELY -> listOf(Need.PLACE)
        Suggestion.HA_BEDTIME -> listOf(Need.SLEEP)
        Suggestion.TIME_FOR_BED -> emptyList()
    }

    fun met(n: Need, f: SuggestionFacts): Boolean = when (n) {
        Need.CALENDAR -> f.calendars.isNotEmpty()
        Need.LOCATION -> f.location
        Need.HOME -> f.home
        Need.DND -> f.dnd
        Need.PHONE_APPS -> f.phoneApps
        Need.SLEEP -> f.sleep
        Need.DRIVING -> f.driving
        Need.HR_ALL_DAY -> f.hrAllDay
        Need.PLACE -> f.home || f.places.isNotEmpty()
    }

    /** Whether [s] makes sense on this watch at all (no button: no button suggestion; no notifications: none of those). */
    fun fits(s: Suggestion, f: SuggestionFacts): Boolean = when (s) {
        Suggestion.FIND_PHONE -> f.button
        Suggestion.ON_MY_WAY -> f.button && f.home
        Suggestion.LIGHT_USEFUL -> f.light != null
        Suggestion.FACE_TIDE -> f.face && f.tide
        Suggestion.LOW_TIDE_WALK -> f.tide && f.notifications
        Suggestion.FACE_DRIVING, Suggestion.FACE_HR_HIGH, Suggestion.FACE_NIGHT, Suggestion.FACE_WAKING -> f.face
        Suggestion.HOURLY_OFF_ASLEEP, Suggestion.STEP_WORK_HOURS, Suggestion.SOUND_QUIET_ASLEEP, Suggestion.HR_NIGHT -> subjectTemplate(s)!!.subject.id in f.subjects
        // Phone-only: any watch.
        Suggestion.ARRIVED_SAFELY -> true
        Suggestion.HA_BEDTIME -> f.homeAssistant
        else -> f.notifications
    }

    /**
     * The ideas that replaced others, with the templates they replaced: a routine made from one of those counts as this
     * idea made, so it is not offered again (the routine itself stays as it is).
     */
    private val REPLACED: Map<Suggestion, List<io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template>> = mapOf(
        Suggestion.HOURLY_OFF_ASLEEP to listOf(io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.HOURLY_DAYTIME),
        Suggestion.STEP_WORK_HOURS to listOf(io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.STEP_DAYTIME),
    )

    /** Whether what [s] makes is there already (made by the tap or by hand, or by an idea it replaced): then it is not suggested. */
    fun done(s: Suggestion, store: WatchStore, watch: String, light: io.github.excusemi.pulsesquared.autolight.LightControls? = null): Boolean = runCatching {
        when (s) {
            Suggestion.CALENDAR -> ReminderStore(store).setups(watch).values.any { it.on && !binsLike(it) }
            Suggestion.BINS -> ReminderStore(store).setups(watch).values.any { it.on && binsLike(it) }
            Suggestion.BATTERY_LOW -> SourceStore(store).saved(batteryKey, watch)?.on == true
            Suggestion.FIND_PHONE -> ButtonStep.Ring in plan(store, watch).steps
            Suggestion.ON_MY_WAY -> plan(store, watch).steps.any(::isOnMyWay)
            Suggestion.QUIET_DND -> quietPatterns(store) || quietOnDnd(WhenStore(store).saved(watch, WhenFeature.NOTIFICATIONS)) ||
                subjectDone(io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.SOUND_QUIET_DND, store, watch) ||
                (io.github.excusemi.pulsesquared.conditions.WatchSound.on(store, watch) &&
                    !io.github.excusemi.pulsesquared.routines.WhileStore(store).movedAway(watch, io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.SOUND.id))
            // Either case there (as the two light ideas of before made them): the light has its routine.
            Suggestion.LIGHT_USEFUL -> light != null && io.github.excusemi.pulsesquared.routines.WhileStore(store).all(watch).let { all ->
                io.github.excusemi.pulsesquared.routines.LightRoutine.Template.entries.any { io.github.excusemi.pulsesquared.routines.LightRoutine.done(it, all, light) }
            }
            Suggestion.LOW_TIDE_WALK -> BindingStore(store).all().any(::isLowTideWalk)
            Suggestion.FACE_DRIVING, Suggestion.FACE_HR_HIGH, Suggestion.FACE_TIDE, Suggestion.FACE_NIGHT, Suggestion.FACE_WAKING ->
                io.github.excusemi.pulsesquared.routines.FaceRoutine.done(faceTemplate(s)!!, io.github.excusemi.pulsesquared.routines.WhileStore(store).all(watch))
            Suggestion.HOURLY_OFF_ASLEEP, Suggestion.STEP_WORK_HOURS, Suggestion.SOUND_QUIET_ASLEEP, Suggestion.HR_NIGHT ->
                (listOf(subjectTemplate(s)!!) + REPLACED[s].orEmpty()).any { subjectDone(it, store, watch) }
            Suggestion.ARRIVED_SAFELY -> BindingStore(store).all().any(::isArrivedSafely)
            Suggestion.HA_BEDTIME -> BindingStore(store).all().any(::isHaBedtime)
            Suggestion.TIME_FOR_BED -> BindingStore(store).all().any(::isTimeForBed)
        }
    }.getOrDefault(false)

    /** The face's template of [s]; null for the others. */
    fun faceTemplate(s: Suggestion): io.github.excusemi.pulsesquared.routines.FaceRoutine.Template? =
        io.github.excusemi.pulsesquared.routines.FaceRoutine.Template.entries.firstOrNull { it.key == s.key }

    /** The template of the hourly signal, the step reminder, the watch sound or the heart rate sensor of [s]; null for the others. */
    fun subjectTemplate(s: Suggestion): io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template? =
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.of(s.key)

    private fun subjectDone(t: io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template, store: WatchStore, watch: String) =
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.done(t, io.github.excusemi.pulsesquared.routines.WhileStore(store).all(watch))

    /** [s] is a case of a While routine (the light's, the face's or another subject's), made by [applyRoutine]. */
    fun routineTemplate(s: Suggestion): Boolean = lightTemplates(s).isNotEmpty() || faceTemplate(s) != null || subjectTemplate(s) != null

    /**
     * The light's or the face's template [s] turned on: [applyLight] or [applyFace] with the routine's name of [names]
     * (light, face). [pick]: the face for the rest of the time ([FaceRules.encode][io.github.excusemi.pulsesquared.autoface.FaceRules.encode]),
     * where a face idea asked for one. [subjectNames]: the other subjects' routine names by subject id ("hourly" to
     * "Hourly signal"). [Suggestion.QUIET_DND] under the sound's settings: its quiet way, the routine "Watch sound".
     */
    fun applyRoutine(s: Suggestion, store: WatchStore, watch: String, f: SuggestionFacts, names: Pair<String, String>, pick: String? = null,
        subjectNames: Map<String, String> = emptyMap()): String? = when {
        lightTemplates(s).isNotEmpty() -> applyLight(s, store, watch, f, names.first)
        faceTemplate(s) != null -> applyFace(s, store, watch, f, names.second, pick)
        else -> subjectTemplate(s)?.let { t -> applySubject(t, store, watch, f.subjectNow, subjectNames[t.subject.id] ?: t.subject.id) }
    }

    /** A template of the other subjects turned on for [watch]: the routine made or its cases added, kept in [store]; the App log line. */
    fun applySubject(t: io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template, store: WatchStore, watch: String, now: Map<String, String>, name: String): String {
        val st = io.github.excusemi.pulsesquared.routines.WhileStore(store)
        val a = io.github.excusemi.pulsesquared.routines.SubjectRoutines.apply(t, st.all(watch), now, name)
        st.put(watch, a.routine)
        return "Routines: template ${t.key} turned on ($watch): " + if (a.new)
            "new routine \"${a.routine.name}\", otherwise ${io.github.excusemi.pulsesquared.routines.SettingValue.group(a.routine.values(-1))}"
        else caseAdded(a.routine, a.case)
    }

    /**
     * Whether a face idea asks for the face of the rest of the time first: the routine "Watch face" would have none (a
     * new one while the face shown now is not read, or one whose Otherwise leaves the face as it is).
     */
    fun asksFallbackFace(store: WatchStore, watch: String, f: SuggestionFacts): Boolean = f.face && runCatching {
        val o = io.github.excusemi.pulsesquared.routines.FaceRoutine.owner(io.github.excusemi.pulsesquared.routines.WhileStore(store).all(watch))
        io.github.excusemi.pulsesquared.routines.FaceRoutine.face(o?.cases?.otherwise ?: f.faceNow) == io.github.excusemi.pulsesquared.autoface.FaceRules.KEEP
    }.getOrDefault(false)

    /**
     * A face template turned on for [watch]: the routine "Watch face" made or its case added, kept in [store]; the App
     * log line. [pick]: the face for the rest of the time, set as its Otherwise as well.
     */
    fun applyFace(s: Suggestion, store: WatchStore, watch: String, f: SuggestionFacts, name: String, pick: String? = null): String? {
        val t = faceTemplate(s) ?: return null
        if (!f.face) return null
        val st = io.github.excusemi.pulsesquared.routines.WhileStore(store)
        val a = io.github.excusemi.pulsesquared.routines.FaceRoutine.apply(t, st.all(watch), f.faceNow, name)
        val day = pick?.let(io.github.excusemi.pulsesquared.autoface.FaceRules::decode)
        // The face of the rest of the time: the Otherwise of the routine just made or changed.
        val r = day?.let { d -> io.github.excusemi.pulsesquared.routines.FaceRoutine.apply(io.github.excusemi.pulsesquared.routines.FaceRoutine.Template.DAY,
            listOf(a.routine), f.faceNow, name, d).routine } ?: a.routine
        st.put(watch, r)
        val line = "Routines: template ${t.key} turned on ($watch): " +
            if (a.new) "new routine \"${r.name}\", otherwise ${io.github.excusemi.pulsesquared.routines.SettingValue.group(r.values(-1))}"
            else caseAdded(r, a.case) + (day?.let { ", otherwise set to ${io.github.excusemi.pulsesquared.routines.SettingValue.group(r.values(-1))}" } ?: "")
        return line
    }

    /** The light's templates of [s], in the order they are added; empty for the others. */
    fun lightTemplates(s: Suggestion): List<io.github.excusemi.pulsesquared.routines.LightRoutine.Template> =
        if (s == Suggestion.LIGHT_USEFUL) listOf(io.github.excusemi.pulsesquared.routines.LightRoutine.Template.AFTER_DARK,
            io.github.excusemi.pulsesquared.routines.LightRoutine.Template.OFF_ASLEEP) else emptyList()

    /**
     * The light templates of [s] turned on for [watch]: the routine made and the cases it lacks added
     * ([io.github.excusemi.pulsesquared.routines.LightRoutine.apply]), kept in [store]; the App log line. Null when the
     * watch has no auto light.
     */
    fun applyLight(s: Suggestion, store: WatchStore, watch: String, f: SuggestionFacts, name: String): String? {
        val ts = lightTemplates(s).ifEmpty { return null }
        val c = f.light ?: return null
        val st = io.github.excusemi.pulsesquared.routines.WhileStore(store)
        val others = st.all(watch)
        var all = others
        val parts = ArrayList<String>()
        var made: io.github.excusemi.pulsesquared.routines.WhileRoutine? = null
        for (t in ts) {
            if (io.github.excusemi.pulsesquared.routines.LightRoutine.done(t, all, c)) continue
            val a = io.github.excusemi.pulsesquared.routines.LightRoutine.apply(t, all, c, f.lightNow, name)
            parts += if (a.new) "new routine \"${a.routine.name}\", otherwise ${io.github.excusemi.pulsesquared.routines.SettingValue.group(a.routine.values(-1))}"
                else caseAdded(a.routine, a.case)
            made = a.routine
            all = others.filter { it.id != a.routine.id } + a.routine
        }
        val r = made ?: return null
        st.put(watch, r)
        return "Routines: template ${s.key} turned on ($watch): " + parts.joinToString("; ")
    }

    /** "case 1 (asleep) added to "Watch light"": its place and its own name or its conditions, for the App log. */
    private fun caseAdded(r: io.github.excusemi.pulsesquared.routines.WhileRoutine, case: Int): String {
        val c = r.cases.rules.getOrNull(case)
        val name = (c?.name?.let { "\"$it\"" } ?: c?.rule?.let(io.github.excusemi.pulsesquared.conditions.WhenRunner::describe))?.let { " ($it)" }.orEmpty()
        return "case ${case + 1}$name added to \"${r.name}\""
    }

    /** The suggestions for this watch, in order: those that fit and are not done, each with what it still needs. */
    fun rows(store: WatchStore, watch: String, f: SuggestionFacts): List<SuggestionRow> =
        Suggestion.entries.filter { fits(it, f) && !done(it, store, watch, f.light) }
            .map { s -> SuggestionRow(s, needs(s).filter { !met(it, f) }, needs(s).any { it in f.notInBuild }) }
            .sortedBy { it.notInBuild }

    /** The needs a build without [missing] sources cannot meet. */
    fun notInBuild(missing: Set<io.github.excusemi.pulsesquared.phoneevents.PhoneSource>): Set<Need> = missing.flatMapTo(LinkedHashSet()) {
        when (it) {
            io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP -> listOf(Need.SLEEP)
            io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DRIVING -> listOf(Need.DRIVING)
            io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME -> listOf(Need.HOME, Need.PLACE)
            io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DND -> listOf(Need.DND)
            io.github.excusemi.pulsesquared.phoneevents.PhoneSource.CHARGING -> emptyList()
        }
    }

    /** The calendars [s] may be turned on for: each shared one without reminders on this watch. */
    fun calendars(store: WatchStore, watch: String, f: SuggestionFacts): List<CalendarInfo> {
        val on = runCatching { ReminderStore(store).setups(watch).filterValues { it.on }.keys }.getOrDefault(emptySet())
        return f.calendars.filter { it.id !in on }
    }

    /** A calendar set up as the bins one: the evening before, or earlier when arriving home. */
    private fun binsLike(s: CalendarSetup) = s.eveningBefore || s.earlyHomeMinutes > 0

    /**
     * Makes what [s] stands for on [watch] (a calendar's id in [pick] where it asks for one). Only what the person could
     * set by hand, with the same keys: a source turned on, a calendar's setup and rule, a routine, a rule's condition.
     * [todo]: the picked calendar's items are to-dos, due at their moment (the bins: at the put-out time, else the evening
     * before at 19:00 for a feed of collection days; either way also right when
     * arriving home up to 2 h before; any calendar: waiting until 07:00 the next morning, as "the event starts" never waits).
     */
    /**
     * [messageText]: the text of On my way home's message, in the app's language; [tideNote]: the low tide note's title
     * and text; [arrivedText]: Arrived safely's message.
     */
    fun apply(s: Suggestion, store: WatchStore, watch: String, pick: String? = null, todo: Boolean = false, messageText: String = ON_MY_WAY_TEXT, tideNote: Pair<String, String> = LOW_TIDE_NOTE,
        arrivedText: String = ARRIVED_TEXT, bedNote: Pair<String, String> = BED_NOTE) {
        when (s) {
            Suggestion.CALENDAR -> {
                val id = requireNotNull(pick) { "a calendar to pick" }
                ReminderStore(store).saveSetup(watch, id, CalendarSetup(on = true, waitUntil = if (todo) WaitUntil.NEXT_MORNING else WaitUntil.START))
            }
            Suggestion.BINS -> {
                val id = requireNotNull(pick) { "a calendar to pick" }
                val reminders = ReminderStore(store)
                reminders.saveSetup(watch, id, if (todo) ReminderStore.BINS_TODOS else ReminderStore.BINS_EVENTS)
                WhenStore(store).saveChoice(reminders.sources.scopeOf(CalendarProvider.key(id), watch), WhenFeature.CALENDAR_REMINDERS, WhenChoice(on = true, custom = BIN_RULE), id)
            }
            Suggestion.BATTERY_LOW -> turnOn(store, watch, batteryKey, batterySpec)
            Suggestion.FIND_PHONE -> {
                val p = plan(store, watch)
                store.put(watch, WatchButton.KEY, ButtonPlan(listOf<ButtonStep>(ButtonStep.Ring) + p.steps.filter { it != ButtonStep.Ring }, p.removed).encode())
            }
            Suggestion.ON_MY_WAY -> {
                val (channel, to) = requireNotNull(pick?.let(::onMyWayOf)) { "a way to send and a recipient" }
                val p = plan(store, watch)
                val step = io.github.excusemi.pulsesquared.providers.core.ActionStep(AutomationsProvider.key(AutomationsProvider.SEND), mapOf(
                    AutomationsProvider.F_CHANNEL to channel, AutomationsProvider.F_TO to to, AutomationsProvider.F_TEXT to messageText,
                    AutomationsProvider.F_LOCATION to "false", AutomationsProvider.F_SENT_PATTERN to io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE,
                    AutomationsProvider.F_FAILED_PATTERN to io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT))
                store.put(watch, WatchButton.KEY, ButtonPlan(p.steps + ButtonStep.Action(step), p.removed).encode())
            }
            // App-wide: the alert patterns are the same for every watch.
            Suggestion.QUIET_DND -> io.github.excusemi.pulsesquared.notifications.BuzzPatterns(store.kv).let { p -> QUIET_PATTERNS.forEach { p.setDnd(it, BuzzPattern.LIST) } }
            Suggestion.LOW_TIDE_WALK -> {
                val b = BindingStore(store)
                val id = b.newId()
                b.put(Binding(id, Trigger(TriggerKind.FACT_TRUE, LOW_TIDE_FACT), listOf(ActionStep(AutomationsProvider.key(AutomationsProvider.MESSAGE),
                    mapOf(AutomationsProvider.F_TITLE to tideNote.first, AutomationsProvider.F_TEXT to tideNote.second)))))
                WhenStore(store).saveChoice(io.github.excusemi.pulsesquared.providers.core.SourceStore.ALL, WhenFeature.BINDING, WhenChoice(on = true, custom = LOW_TIDE_RULE), Binding.scopeOf(id))
            }
            Suggestion.ARRIVED_SAFELY -> {
                val (trigger, channel, to) = requireNotNull(pick?.let(::arrivedOf)) { "a place, a way to send and a recipient" }
                val b = BindingStore(store)
                b.put(Binding(b.newId(), trigger, listOf(ActionStep(AutomationsProvider.key(AutomationsProvider.SEND), mapOf(
                    AutomationsProvider.F_CHANNEL to channel, AutomationsProvider.F_TO to to, AutomationsProvider.F_TEXT to arrivedText,
                    AutomationsProvider.F_LOCATION to "false", AutomationsProvider.F_SENT_PATTERN to io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE,
                    AutomationsProvider.F_FAILED_PATTERN to io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT)))))
            }
            Suggestion.HA_BEDTIME -> {
                val (action, entity) = requireNotNull(pick?.let(::haOf)) { "a scene or script" }
                val b = BindingStore(store)
                b.put(Binding(b.newId(), Trigger(TriggerKind.FELL_ASLEEP), listOf(ActionStep(action, mapOf(HA_ENTITY to entity)))))
            }
            Suggestion.TIME_FOR_BED -> {
                val b = BindingStore(store)
                val id = b.newId()
                b.put(Binding(id, Trigger(TriggerKind.SLEEP_LEFT, BED_MINUTES.toString()), listOf(ActionStep(AutomationsProvider.key(AutomationsProvider.MESSAGE),
                    mapOf(AutomationsProvider.F_TITLE to bedNote.first, AutomationsProvider.F_TEXT to bedNote.second)))))
                // Only while awake: a note that waited for the watch never comes in the night.
                WhenStore(store).saveChoice(SourceStore.ALL, WhenFeature.BINDING, WhenChoice(on = true, preset = "awake"), Binding.scopeOf(id))
            }
            // Made by [applyRoutine]: they need the watch's settings as read.
            Suggestion.LIGHT_USEFUL, Suggestion.FACE_DRIVING, Suggestion.FACE_HR_HIGH, Suggestion.FACE_TIDE, Suggestion.FACE_NIGHT, Suggestion.FACE_WAKING,
            Suggestion.HOURLY_OFF_ASLEEP, Suggestion.STEP_WORK_HOURS, Suggestion.SOUND_QUIET_ASLEEP, Suggestion.HR_NIGHT ->
                error("a routine's template is made by applyRoutine")
        }
    }

    /** On my way home's text in English (the app gives it in its language). */
    const val ON_MY_WAY_TEXT = "On my way home, {near}, about {distance} away."

    /** On my way home's pick: the way to send and the recipient, as one text. */
    fun onMyWayPick(channel: String, to: String): String = channel + "\n" + to.trim()

    fun onMyWayOf(pick: String): Pair<String, String>? =
        pick.substringBefore('\n').takeIf { '\n' in pick && it.isNotBlank() }?.let { it to pick.substringAfter('\n') }

    /** A "Send a message" step of the watch button whose text has a place in it: On my way home, made here or by hand. */
    fun isOnMyWay(step: ButtonStep): Boolean = step is ButtonStep.Action && step.step.action == AutomationsProvider.key(AutomationsProvider.SEND) &&
        io.github.excusemi.pulsesquared.messages.MessagePlaceholders.uses(step.step.params[AutomationsProvider.F_TEXT])

    /** Arrived safely's text in English (the app gives it in its language). */
    const val ARRIVED_TEXT = "Arrived safely."

    /** The places Arrived safely offers, as triggers: home first where it is set, then each area. */
    fun arrivePlaces(f: SuggestionFacts): List<Trigger> =
        (if (f.home) listOf(Trigger(TriggerKind.HOME_ENTERED)) else emptyList()) + f.places.map { Trigger(TriggerKind.AREA_ENTERED, it) }

    /** Arrived safely's pick: the place's trigger, the way to send and the recipient, as one text. */
    fun arrivedPick(place: Trigger, channel: String, to: String): String = place.key + "\n" + channel + "\n" + to.trim()

    fun arrivedOf(pick: String): Triple<Trigger, String, String>? {
        val parts = pick.split('\n', limit = 3).takeIf { it.size == 3 } ?: return null
        val t = Trigger.of(parts[0])?.takeIf { it.kind == TriggerKind.HOME_ENTERED || it.kind == TriggerKind.AREA_ENTERED } ?: return null
        return Triple(t, parts[1].takeIf { it.isNotBlank() } ?: return null, parts[2].takeIf { it.isNotBlank() } ?: return null)
    }

    /** Arrived safely, made here or by hand: arriving somewhere, and a message sent. */
    fun isArrivedSafely(b: Binding): Boolean = (b.trigger.kind == TriggerKind.HOME_ENTERED || b.trigger.kind == TriggerKind.AREA_ENTERED) &&
        b.actions.any { it.action == AutomationsProvider.key(AutomationsProvider.SEND) }

    /** Home Assistant's scene and script actions, and their entity field. */
    val HA_SCENE = io.github.excusemi.pulsesquared.providers.core.BindingRules.HOME_ASSISTANT + "/scene_on"
    val HA_SCRIPT = io.github.excusemi.pulsesquared.providers.core.BindingRules.HOME_ASSISTANT + "/script_run"
    const val HA_ENTITY = "entity"

    /** Home Assistant at bedtime's pick: the action (scene or script) and the entity, as one text. */
    fun haPick(action: String, entity: String): String = action + "\n" + entity.trim()

    fun haOf(pick: String): Pair<String, String>? {
        val action = pick.substringBefore('\n').takeIf { '\n' in pick && (it == HA_SCENE || it == HA_SCRIPT) } ?: return null
        return pick.substringAfter('\n').trim().takeIf { it.isNotEmpty() }?.let { action to it }
    }

    /** Home Assistant at bedtime, made here or by hand: falling asleep, and a Home Assistant action. */
    fun isHaBedtime(b: Binding): Boolean = b.trigger.kind == TriggerKind.FELL_ASLEEP &&
        b.actions.any { it.action.substringBefore('/') == io.github.excusemi.pulsesquared.providers.core.BindingRules.HOME_ASSISTANT }

    /** Time for bed's threshold: the sleep goal where there is one; the app has none, so 7 hours. */
    const val BED_MINUTES = io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.DEFAULT_MINUTES
    /** Time for bed's note in English (the app gives it in its language); its placeholders are the trigger's. */
    val BED_NOTE = "Time for bed" to "Bed now: {sleep_left} of sleep until {wake}"

    /** Time for bed, made here or by hand: sleep left dropping below some hours, and a note on the watch. */
    fun isTimeForBed(b: Binding): Boolean = b.trigger.kind == TriggerKind.SLEEP_LEFT &&
        b.actions.any { it.action == AutomationsProvider.key(AutomationsProvider.MESSAGE) }

    /** The low tide walk: the tide fact "Low tide within 1 h", in the daytime (a routine's rule cannot ask for daylight). */
    val LOW_TIDE_FACT: String = io.github.excusemi.pulsesquared.providers.core.SourceKeys.of(
        io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.TIDE, io.github.excusemi.pulsesquared.providers.builtin.content.TideFacts.LOW)
    const val LOW_TIDE_FROM = 8 * 60
    const val LOW_TIDE_UNTIL = 20 * 60
    val LOW_TIDE_RULE = Rule(listOf(Condition.TimeWindow(LOW_TIDE_FROM, LOW_TIDE_UNTIL)))
    /** The low tide note in English (the app gives it in its language). */
    val LOW_TIDE_NOTE = "Low tide in 1 hour" to "Time for a walk on the beach"

    /** The low tide walk, made here or by hand: the low tide fact turning yes, and a note on the watch. */
    fun isLowTideWalk(b: Binding): Boolean = b.trigger == Trigger(TriggerKind.FACT_TRUE, LOW_TIDE_FACT) &&
        b.actions.any { it.action == AutomationsProvider.key(AutomationsProvider.MESSAGE) }

    /** The patterns that play Only in the list during Do Not Disturb when Quiet watch on Do Not Disturb is turned on. */
    val QUIET_PATTERNS = listOf(BuzzPattern.NORMAL, BuzzPattern.IMPORTANT)

    /** Normal and Important are only in the list during Do Not Disturb already. */
    fun quietPatterns(store: WatchStore): Boolean =
        io.github.excusemi.pulsesquared.notifications.BuzzPatterns(store.kv).dndChoices().let { m -> QUIET_PATTERNS.all { m[it] == BuzzPattern.LIST } }

    /** Whether [c] keeps phone apps off the watch while the phone is on Do Not Disturb (in every alternative). */
    fun quietOnDnd(c: WhenChoice?): Boolean =
        c?.rule(WhenFeature.NOTIFICATIONS)?.groups?.all { g -> g.any { it is Condition.Dnd && it.mode == Mode.NOT_WHEN } } == true

    val batteryKey: String = HealthSupplier.key(io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignalKind.BATTERY_LOW)
    private val batterySpec: SourceSpec get() = HealthSupplier.specs(null).first { it.id == io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignalKind.BATTERY_LOW.id }

    private fun plan(store: WatchStore, watch: String) = ButtonPlan.decode(store.get(watch, WatchButton.KEY)?.value)

    private fun turnOn(store: WatchStore, watch: String, key: String, spec: SourceSpec) {
        val src = SourceStore(store)
        src.save(key, watch, (src.saved(key, watch) ?: SourceSetup.defaults(spec, showsNotifications = true)).copy(on = true))
    }
}

/**
 * A [KeyValueStore] that remembers the value each key had before its first change through it, so a suggestion turned on
 * by mistake is undone exactly ([undo]): every key it wrote gets its old value back, or goes when it had none.
 */
class UndoStore(private val inner: KeyValueStore) : KeyValueStore {
    private val before = LinkedHashMap<String, String?>()

    @Synchronized private fun note(key: String) { if (key !in before) before[key] = inner.get(key) }

    override fun get(key: String): String? = inner.get(key)
    override fun put(key: String, value: String) { note(key); inner.put(key, value) }
    override fun delete(key: String) { note(key); inner.delete(key) }
    override fun keys(): Set<String> = inner.keys()
    override fun putAll(values: Map<String, String?>) { values.keys.forEach(::note); inner.putAll(values) }

    /** The keys changed so far and their values before. */
    fun changes(): Map<String, String?> = synchronized(this) { LinkedHashMap(before) }

    /** Puts every changed key back as it was. */
    fun undo() = inner.putAll(changes())
}
