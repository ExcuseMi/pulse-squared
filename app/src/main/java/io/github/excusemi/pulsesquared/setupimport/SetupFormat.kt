package io.github.excusemi.pulsesquared.setupimport

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.Source
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionKind
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.WebSend
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep
import io.github.excusemi.pulsesquared.providers.core.ActionSpec
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingProblem
import io.github.excusemi.pulsesquared.providers.core.BindingRules
import io.github.excusemi.pulsesquared.providers.core.OnFail
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.core.TriggerParam
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import java.time.DayOfWeek

/**
 * The import file (docs/IMPORT.md): JSON a person or an AI writes, read into the app's own routines, places and watch
 * button list. Every part is checked in full before anything changes; a part that does not read is left out with the
 * reason, never half taken. Secrets are never read from it: a step that needs a login is flagged instead. Pure.
 */
object SetupFormat {
    /** The key that marks the file, with its format version as value. */
    const val KEY = "pulse_squared_import"
    const val VERSION = 1
    /** The largest file read (characters). */
    const val MAX_CHARS = 256 * 1024

    private val TOP = setOf(KEY, "\$schema", "title", "places", "routines", "watch_settings", "watch_button", ALERT_PATTERNS)

    /** The alert patterns' choices for Do Not Disturb (docs/IMPORT.md). */
    const val ALERT_PATTERNS = "alert_patterns"

    /** The trigger types a file may use: the app's own keys. */
    val TRIGGERS: List<String> = TriggerKind.PICKABLE.map { it.key }

    val STEPS = listOf(BUZZ, WATCH_MESSAGE, SET_SETTINGS, RING, PHONE_NOTE, SEND, HA_SCENE, HA_SCRIPT)
    const val BUZZ = "buzz_watch"
    const val WATCH_MESSAGE = "watch_message"
    const val SET_SETTINGS = "set_watch_settings"
    const val RING = "ring_phone"
    const val PHONE_NOTE = "phone_notification"
    const val SEND = "send_message"
    const val HA_SCENE = "home_assistant_scene"
    const val HA_SCRIPT = "home_assistant_script"

    /** Condition types and the app's kinds. */
    val CONDITIONS: Map<String, ConditionKind> = linkedMapOf(
        "time" to ConditionKind.TIME, "days" to ConditionKind.DAYS, "free_day" to ConditionKind.FREE_DAY, "asleep" to ConditionKind.ASLEEP,
        "driving" to ConditionKind.DRIVING, "in_place" to ConditionKind.IN_AREA, "away" to ConditionKind.AWAY, "dark" to ConditionKind.DARK,
        "dnd" to ConditionKind.DND, "condition" to ConditionKind.PROVIDER_FACT, "night_window" to ConditionKind.NIGHT_WINDOW,
        "after_waking" to ConditionKind.AFTER_WAKING, "step_goal" to ConditionKind.STEP_GOAL, "night_read" to ConditionKind.NIGHT_READ,
        "heart_rate_high" to ConditionKind.HEART_RATE_HIGH, "near_tide_port" to ConditionKind.TIDE_PORT, "sleep_left" to ConditionKind.SLEEP_LEFT,
    )

    private val DAYS = mapOf("mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY,
        "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY)

    /** The Home Assistant connection's actions. */
    const val HA_SCENE_ACTION = BindingRules.HOME_ASSISTANT + "/scene_on"
    const val HA_SCRIPT_ACTION = BindingRules.HOME_ASSISTANT + "/script_run"
    const val HA_ENTITY = "entity"

    /** The app's actions that end on the watch: a routine with one of them involves the watch. */
    private val WATCH_ACTIONS = setOf(AutomationsProvider.BUZZ, AutomationsProvider.MESSAGE, AutomationsProvider.SETTING).map(AutomationsProvider::key).toSet()

    /** A part that does not read: why, and which field or value. */
    private class Bad(val why: SkipWhy, val detail: String = "") : Exception(detail)

    private fun bad(why: SkipWhy, detail: String = ""): Nothing = throw Bad(why, detail)

    /** [text] read against [state]: what it would change, or why the whole file is refused. */
    fun read(text: String, state: SetupState): SetupRead {
        if (text.length > MAX_CHARS) return SetupRead.Rejected(RejectWhy.TOO_BIG)
        val o = runCatching { JsonParser.parseString(text) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return SetupRead.Rejected(RejectWhy.NOT_JSON)
        val version = o.get(KEY)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: return SetupRead.Rejected(RejectWhy.NOT_OURS)
        if (version > VERSION) return SetupRead.Rejected(RejectWhy.NEWER, version.toString())
        if (version < 1) return SetupRead.Rejected(RejectWhy.NOT_OURS)
        return SetupRead.Ok(Planner(state).plan(o))
    }

    private class Planner(val state: SetupState) {
        val changes = mutableListOf<SetupChange>()
        val skipped = mutableListOf<Skipped>()
        var next = 1
        /** Places by lower-case name: those there and those of the file, with the change that makes a new one. */
        val placeIds = LinkedHashMap<String, Pair<Place, Int?>>()

        fun plan(o: JsonObject): SetupPlan {
            state.places.forEach { placeIds[it.name.lowercase()] = it to null }
            o.keySet().filter { it !in TOP }.forEach { skipped += Skipped(PartKind.FILE, 0, it, SkipWhy.UNKNOWN_PART, it) }
            val title = o.get("title")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.take(80)?.ifBlank { null }
            list(o, "places", PartKind.PLACE) { e, i -> place(e, i) }
            list(o, "routines", PartKind.ROUTINE) { e, _ -> routine(e) }
            val taken = mutableSetOf<String>()
            list(o, "watch_settings", PartKind.WATCH_SETTINGS) { e, _ -> watchSettings(e, taken) }
            o.get("watch_button")?.let { e ->
                part(PartKind.WATCH_BUTTON, 1, null) { button(e) }
            }
            o.get(ALERT_PATTERNS)?.let { e -> part(PartKind.ALERT_PATTERNS, 1, null) { alertPatterns(e) } }
            return SetupPlan(title, state.watch, changes, skipped)
        }

        private fun list(o: JsonObject, key: String, kind: PartKind, each: (JsonElement, Int) -> Unit) {
            val e = o.get(key) ?: return
            if (!e.isJsonArray) { skipped += Skipped(kind, 0, key, SkipWhy.BAD_VALUE, key); return }
            e.asJsonArray.forEachIndexed { i, x ->
                val name = (x as? JsonObject)?.get("name")?.takeIf { it.isJsonPrimitive }?.asString
                part(kind, i + 1, name) { each(x, i + 1) }
            }
        }

        private fun part(kind: PartKind, index: Int, name: String?, block: () -> Unit) {
            try {
                block()
            } catch (b: Bad) {
                skipped += Skipped(kind, index, name?.trim()?.take(60), b.why, b.detail)
            }
        }

        // ---- alert patterns ----

        /** {"during_dnd": {"normal": "list"}, "vibrate_only_during_dnd": true}: only what the file names changes. */
        private fun alertPatterns(e: JsonElement) {
            val o = obj(e)
            o.keySet().firstOrNull { it != "during_dnd" && it != "vibrate_only_during_dnd" }?.let { bad(SkipWhy.UNKNOWN_PART, "$ALERT_PATTERNS.$it") }
            val dnd = o.get("during_dnd")?.let { d ->
                val m = obj(d)
                m.keySet().associate { k ->
                    val from = k.trim().lowercase().takeIf { it in BuzzPattern.BUILT_IN } ?: bad(SkipWhy.BAD_VALUE, "during_dnd.$k")
                    from to (str(m, k)?.trim()?.lowercase()?.takeIf { it in BuzzPattern.BUILT_IN } ?: bad(SkipWhy.BAD_VALUE, "during_dnd.$k"))
                }
            }.orEmpty()
            val vibrate = bool(o, "vibrate_only_during_dnd")
            if (dnd.isEmpty() && vibrate == null) return
            changes += SetupChange.AlertPatterns(next++, dnd, vibrate)
        }

        // ---- places ----

        private fun place(e: JsonElement, index: Int) {
            val o = obj(e)
            val home = bool(o, "home") ?: false
            val name = if (home) "Home" else str(o, "name")?.trim()?.take(PhonePlaces.MAX_NAME)?.ifBlank { null } ?: bad(SkipWhy.NO_NAME)
            val lat = num(o, "lat") ?: bad(SkipWhy.MISSING, "lat")
            val lon = num(o, "lon") ?: bad(SkipWhy.MISSING, "lon")
            if (lat !in -90.0..90.0) bad(SkipWhy.BAD_VALUE, "lat")
            if (lon !in -180.0..180.0) bad(SkipWhy.BAD_VALUE, "lon")
            val radius = int(o, "radius_m") ?: PhonePlaces.DEFAULT_RADIUS
            if (radius !in PhonePlaces.MIN_RADIUS..PhonePlaces.MAX_RADIUS) bad(SkipWhy.BAD_VALUE, "radius_m")
            val key = if (home) PhonePlaces.HOME_ID else name.lowercase()
            val there = if (home) state.places.firstOrNull { it.id == PhonePlaces.HOME_ID } else state.places.firstOrNull { it.id != PhonePlaces.HOME_ID && it.name.equals(name, ignoreCase = true) }
            if (changes.any { it is SetupChange.PlaceChange && (if (home) it.place.id == PhonePlaces.HOME_ID else it.place.id != PhonePlaces.HOME_ID && it.place.name.equals(name, true)) })
                bad(SkipWhy.DUPLICATE, name)
            val p = Place(there?.id ?: if (home) PhonePlaces.HOME_ID else state.newPlaceId(), there?.name ?: name, lat, lon, radius)
            // A place already as the file says: nothing to change.
            if (there != null && there == p) return
            val id = next++
            changes += SetupChange.PlaceChange(id, p, there == null)
            placeIds[if (home) p.name.lowercase() else key] = p to (if (there == null) id else null)
        }

        /** The place named [name]: its id and the change that makes it (null: there already). */
        private fun placeNamed(name: String): Pair<Place, Int?> =
            placeIds[name.trim().lowercase()] ?: bad(SkipWhy.UNKNOWN_PLACE, name)

        // ---- routines ----

        private fun routine(e: JsonElement) {
            val o = obj(e)
            val name = str(o, "name")?.trim()?.take(60)?.ifBlank { null }
            val needs = mutableSetOf<Int>()
            val trigger = trigger(o.get("trigger") ?: bad(SkipWhy.MISSING, "trigger"), needs)
            val rule = rule(o, WhenFeature.BINDING, needs)
            val steps = arr(o, "steps") ?: bad(SkipWhy.NO_STEPS)
            if (steps.size() == 0) bad(SkipWhy.NO_STEPS)
            var login = false
            val actions = steps.mapIndexed { i, s ->
                val so = obj(s)
                if (so.has("only_when") || so.has("or_when")) bad(SkipWhy.CONDITION_NOT_HERE, "steps[${i + 1}].only_when")
                val (a, l) = action(so, i + 1, needs)
                login = login || l
                a
            }
            val b = Binding("", trigger, actions, SourceStore.ALL, on = bool(o, "on") ?: false)
            when (BindingRules.problem(b) { k -> ActionSpec(k.substringAfter('/'), k, watch = k in WATCH_ACTIONS) }) {
                BindingProblem.NO_WATCH -> bad(SkipWhy.NOTHING_ON_WATCH)
                BindingProblem.NO_ACTIONS -> bad(SkipWhy.NO_STEPS)
                BindingProblem.NO_PARAM -> bad(SkipWhy.MISSING, "trigger")
                null -> Unit
            }
            changes += SetupChange.Routine(next++, name, b, rule, login, needs)
        }

        private fun trigger(e: JsonElement, needs: MutableSet<Int>): Trigger {
            val o = obj(e)
            val type = str(o, "type") ?: bad(SkipWhy.MISSING, "trigger.type")
            val kind = TriggerKind.of(type)?.takeIf { it in TriggerKind.PICKABLE } ?: bad(SkipWhy.UNKNOWN_TRIGGER, type)
            val param = when (kind.param) {
                TriggerParam.NONE -> ""
                TriggerParam.AREA -> {
                    val (p, made) = placeNamed(str(o, "place") ?: bad(SkipWhy.MISSING, "trigger.place"))
                    made?.let(needs::add)
                    p.name
                }
                TriggerParam.MINUTES -> (int(o, "minutes") ?: bad(SkipWhy.MISSING, "trigger.minutes")).takeIf { it in 1..720 }?.toString() ?: bad(SkipWhy.BAD_VALUE, "trigger.minutes")
                TriggerParam.FACT -> factKey(str(o, "condition") ?: bad(SkipWhy.MISSING, "trigger.condition"))
                TriggerParam.PROVIDER -> bad(SkipWhy.UNKNOWN_TRIGGER, type)
            }
            return Trigger.of(if (param.isEmpty()) kind.key else "${kind.key}:$param") ?: bad(SkipWhy.BAD_VALUE, "trigger")
        }

        private fun factKey(k: String): String = k.trim().takeIf { FACT.matches(it) } ?: bad(SkipWhy.BAD_VALUE, k)

        /** "only_when" (all hold) and "or_when" (other groups, one of which may hold instead); null when there is none. */
        private fun rule(o: JsonObject, feature: WhenFeature, needs: MutableSet<Int>): Rule? {
            val first = arr(o, "only_when")?.map { condition(it, feature, needs) }.orEmpty()
            val or = arr(o, "or_when")?.map { g -> (g as? JsonArray ?: bad(SkipWhy.BAD_VALUE, "or_when")).map { condition(it, feature, needs) } }.orEmpty().filter { it.isNotEmpty() }
            if (first.isEmpty() && or.isEmpty()) return null
            if (first.isEmpty()) return Rule(or.first(), or = or.drop(1))
            return Rule(first, or = or)
        }

        private fun condition(e: JsonElement, feature: WhenFeature, needs: MutableSet<Int>): Condition {
            val o = obj(e)
            val type = str(o, "type") ?: bad(SkipWhy.MISSING, "only_when.type")
            val kind = CONDITIONS[type] ?: bad(SkipWhy.UNKNOWN_CONDITION, type)
            if (kind !in feature.allowed) bad(SkipWhy.CONDITION_NOT_HERE, type)
            val mode = if (bool(o, "not") == true) Mode.NOT_WHEN else Mode.ONLY_WHEN
            fun minutes(key: String, default: Int, range: IntRange): Int = (int(o, key) ?: default).takeIf { it in range } ?: bad(SkipWhy.BAD_VALUE, "$type.$key")
            return when (kind) {
                ConditionKind.TIME -> Condition.TimeWindow(clock(o, "from", type), clock(o, "to", type), mode)
                ConditionKind.DAYS -> {
                    val days = (arr(o, "days") ?: bad(SkipWhy.MISSING, "days.days")).map { d ->
                        DAYS[(d as? JsonPrimitive)?.asString?.trim()?.lowercase()?.take(3)] ?: bad(SkipWhy.BAD_VALUE, "days: $d")
                    }.toSet()
                    if (days.isEmpty()) bad(SkipWhy.MISSING, "days.days")
                    Condition.Days(days, mode)
                }
                ConditionKind.FREE_DAY -> Condition.FreeDay(mode)
                ConditionKind.ASLEEP -> Condition.Asleep(mode)
                ConditionKind.DRIVING -> Condition.Driving(mode)
                ConditionKind.IN_AREA -> {
                    val (p, made) = placeNamed(str(o, "place") ?: bad(SkipWhy.MISSING, "in_place.place"))
                    made?.let(needs::add)
                    Condition.InArea(p.id, mode)
                }
                ConditionKind.AWAY -> Condition.Away(mode)
                ConditionKind.DARK -> Condition.Dark(mode, minutes("offset_min", 0, -180..180))
                ConditionKind.DND -> Condition.Dnd(mode)
                ConditionKind.PROVIDER_FACT -> Condition.Fact(factKey(str(o, "key") ?: bad(SkipWhy.MISSING, "condition.key")), mode)
                ConditionKind.NIGHT_WINDOW -> Condition.NightWindow(minutes("before_min", 0, 0..240), minutes("after_min", 0, 0..240), mode)
                ConditionKind.AFTER_WAKING -> Condition.AfterWaking(minutes("minutes", 60, 0..720), mode)
                ConditionKind.STEP_GOAL -> Condition.StepGoal(mode)
                ConditionKind.NIGHT_READ -> Condition.NightRead(mode)
                ConditionKind.HEART_RATE_HIGH -> {
                    val high = minutes("high", 120, 60..220)
                    val back = minutes("back", high - 15, 40..220)
                    if (back >= high) bad(SkipWhy.BAD_VALUE, "heart_rate_high.back")
                    Condition.HeartRateHigh(high, back, mode, minutes("recent_min", 0, 0..120))
                }
                ConditionKind.TIDE_PORT -> Condition.NearTidePort(mode)
                ConditionKind.SLEEP_LEFT -> Condition.SleepLeft(minutes("minutes", io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.DEFAULT_MINUTES, 1..720), mode)
            }
        }

        private fun clock(o: JsonObject, key: String, type: String): Int {
            val m = CLOCK.matchEntire(str(o, key)?.trim() ?: bad(SkipWhy.MISSING, "$type.$key")) ?: bad(SkipWhy.BAD_VALUE, "$type.$key")
            return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
        }

        /** One step as the app keeps it, and whether it needs a login the file cannot hold. */
        private fun action(o: JsonObject, index: Int, needs: MutableSet<Int>): Pair<ActionStep, Boolean> {
            val type = str(o, "type") ?: bad(SkipWhy.MISSING, "steps[$index].type")
            val stop = if (bool(o, "stop_on_fail") == true) OnFail.STOP else OnFail.CONTINUE
            fun text(key: String, max: Int = 500) = str(o, key)?.take(max).orEmpty()
            fun pattern(key: String, default: String): String {
                val p = str(o, key)?.trim()?.lowercase() ?: return default
                return p.takeIf { it in BuzzPattern.BUILT_IN } ?: bad(SkipWhy.BAD_VALUE, "$type.$key")
            }
            fun app(id: String, params: Map<String, String> = emptyMap()) = ActionStep(AutomationsProvider.key(id), params, stop)
            return when (type) {
                BUZZ -> app(AutomationsProvider.BUZZ, mapOf(AutomationsProvider.F_PATTERN to pattern("pattern", BuzzPattern.IMPORTANT))) to false
                WATCH_MESSAGE -> app(AutomationsProvider.MESSAGE, mapOf(AutomationsProvider.F_TITLE to text("title", 60),
                    AutomationsProvider.F_TEXT to (str(o, "text")?.take(500) ?: bad(SkipWhy.MISSING, "$type.text")))) to false
                PHONE_NOTE -> app(AutomationsProvider.PHONE, mapOf(AutomationsProvider.F_TITLE to text("title", 60),
                    AutomationsProvider.F_TEXT to (str(o, "text")?.take(500) ?: bad(SkipWhy.MISSING, "$type.text")))) to false
                RING -> app(AutomationsProvider.RING) to false
                SET_SETTINGS -> {
                    val s = o.get("settings")?.takeIf { it.isJsonObject }?.asJsonObject ?: bad(SkipWhy.MISSING, "$type.settings")
                    if (s.size() == 0) bad(SkipWhy.MISSING, "$type.settings")
                    val values = LinkedHashMap<String, String>()
                    s.entrySet().forEach { (id, v) -> values[id] = settingValue(id, v, coded = true, leave = false) }
                    SettingsStep.with(app(AutomationsProvider.SETTING), values) to false
                }
                SEND -> send(o, type, stop)
                HA_SCENE, HA_SCRIPT -> {
                    val domain = if (type == HA_SCENE) "scene" else "script"
                    val raw = str(o, "entity")?.trim()?.lowercase() ?: bad(SkipWhy.MISSING, "$type.entity")
                    val entity = if (raw.startsWith("$domain.")) raw else "$domain.$raw"
                    if (!ENTITY.matches(entity)) bad(SkipWhy.BAD_VALUE, "$type.entity")
                    ActionStep(if (type == HA_SCENE) HA_SCENE_ACTION else HA_SCRIPT_ACTION, mapOf(HA_ENTITY to entity), stop) to !state.homeAssistantReady
                }
                else -> bad(SkipWhy.UNKNOWN_STEP, type)
            }
        }

        private fun send(o: JsonObject, type: String, stop: OnFail): Pair<ActionStep, Boolean> {
            val wayRaw = str(o, "way")?.trim()?.lowercase() ?: bad(SkipWhy.MISSING, "$type.way")
            val kind = ChannelKind.of(wayRaw.substringBefore(':')) ?: bad(SkipWhy.BAD_VALUE, "$type.way: $wayRaw")
            // Email is by account ("email:<account>"): "email" alone is the first account set up.
            val way = if (kind == ChannelKind.EMAIL && ':' !in wayRaw) state.ways.keys.firstOrNull { it.startsWith("email:") } ?: wayRaw else wayRaw
            val to = str(o, "to")?.trim() ?: bad(SkipWhy.MISSING, "$type.to")
            val recipients = kind.recipients(to)
            if (recipients.isEmpty() || recipients.any { !kind.valid(it) }) bad(SkipWhy.BAD_VALUE, "$type.to")
            val method = str(o, "method")?.trim()?.uppercase()?.also { if (it != WebSend.GET && it != WebSend.POST) bad(SkipWhy.BAD_VALUE, "$type.method") }
            fun flag(key: String, default: Boolean) = (bool(o, key) ?: default).toString()
            fun pattern(key: String, default: String): String {
                val p = str(o, key)?.trim()?.lowercase() ?: return default
                return p.takeIf { it in BuzzPattern.BUILT_IN } ?: bad(SkipWhy.BAD_VALUE, "$type.$key")
            }
            val params = linkedMapOf(
                MessageStep.CHANNEL to way, MessageStep.TO to to.take(500), MessageStep.SUBJECT to str(o, "subject")?.take(120).orEmpty(),
                AutomationsProvider.F_TEXT to (str(o, "text")?.take(1000) ?: bad(SkipWhy.MISSING, "$type.text")),
                MessageStep.LOCATION to flag("share_location", false),
                MessageStep.TELL_SENT to flag("tell_watch_sent", false), MessageStep.TELL_FAILED to flag("tell_watch_failed", true),
                MessageStep.SENT_PATTERN to pattern("sent_pattern", BuzzPattern.NORMAL), MessageStep.FAILED_PATTERN to pattern("failed_pattern", BuzzPattern.IMPORTANT),
            )
            if (kind == ChannelKind.WEB) {
                params[MessageStep.METHOD] = method ?: WebSend.POST
                str(o, "body")?.let { params[MessageStep.BODY] = it.take(1000) }
            }
            // The login lives in the app (an account, a token): a way that is not set up needs it.
            return ActionStep(AutomationsProvider.key(AutomationsProvider.SEND), params, stop) to (state.ways[way] != true)
        }

        /** [v] as the routine keeps it for setting [id]; [leave]: "leave" may be given. */
        fun settingValue(id: String, v: JsonElement, coded: Boolean, leave: Boolean): String {
            val s = settable(id, coded)
            val raw = when {
                v.isJsonPrimitive && v.asJsonPrimitive.isBoolean -> if (v.asBoolean) "on" else "off"
                v.isJsonPrimitive && v.asJsonPrimitive.isNumber -> v.asNumber.toInt().toString()
                v.isJsonPrimitive -> v.asString.trim()
                else -> bad(SkipWhy.BAD_VALUE, id)
            }
            if (leave && raw.equals("leave", ignoreCase = true)) return SettingValue.LEAVE
            val decoded = SettingValue.decode(s, raw) ?: bad(SkipWhy.BAD_VALUE, "$id: $raw")
            return SettingValue.encode(decoded)
        }

        private fun settable(id: String, coded: Boolean): CatalogSetting =
            (if (coded) CODED else SETTABLE)[id] ?: bad(SkipWhy.UNKNOWN_SETTING, id)

        // ---- watch settings ----

        private fun watchSettings(e: JsonElement, taken: MutableSet<String>) {
            val o = obj(e)
            val name = str(o, "name")?.trim()?.take(60)?.ifBlank { null } ?: bad(SkipWhy.NO_NAME)
            state.watch ?: bad(SkipWhy.NO_WATCH)
            val sets = (arr(o, "settings") ?: bad(SkipWhy.MISSING, "settings")).map { (it as? JsonPrimitive)?.asString?.trim() ?: bad(SkipWhy.BAD_VALUE, "settings") }.distinct()
            if (sets.isEmpty()) bad(SkipWhy.MISSING, "settings")
            sets.forEach { settable(it, coded = false) }
            sets.firstOrNull { it in taken }?.let { bad(SkipWhy.SETTING_TAKEN, it) }
            val feature = if (FaceRoutine.FACE in sets) WhenFeature.ROUTINE_FACE else WhenFeature.ROUTINE
            val needs = mutableSetOf<Int>()
            val cases = (arr(o, "cases") ?: bad(SkipWhy.MISSING, "cases")).mapIndexed { i, c ->
                val co = obj(c)
                val rule = rule(co, feature, needs) ?: bad(SkipWhy.MISSING, "cases[${i + 1}].only_when")
                val vo = co.get("values")?.takeIf { it.isJsonObject }?.asJsonObject ?: bad(SkipWhy.MISSING, "cases[${i + 1}].values")
                vo.keySet().firstOrNull { it !in sets }?.let { bad(SkipWhy.BAD_VALUE, "cases[${i + 1}].values.$it") }
                val values = sets.associateWith { id -> settingValue(id, vo.get(id) ?: bad(SkipWhy.MISSING, "cases[${i + 1}].values.$id"), coded = false, leave = false) }
                ValueRule(values, rule)
            }
            if (cases.isEmpty()) bad(SkipWhy.MISSING, "cases")
            val ow = o.get("otherwise")?.let { if (it.isJsonObject) it.asJsonObject else bad(SkipWhy.BAD_VALUE, "otherwise") }
            ow?.keySet()?.firstOrNull { it !in sets }?.let { bad(SkipWhy.BAD_VALUE, "otherwise.$it") }
            val otherwise = sets.associateWith { id -> ow?.get(id)?.let { settingValue(id, it, coded = false, leave = true) } ?: SettingValue.LEAVE }
            // The routine it changes: the one of that name, else the one that sets these settings already.
            val named = state.watchRoutines.firstOrNull { it.name.equals(name, ignoreCase = true) }
            val owners = state.watchRoutines.filter { r -> r.sets.any { it in sets } }.filter { it.id != named?.id }
            if (named == null && owners.size > 1) bad(SkipWhy.SETTING_TAKEN, owners.flatMap { it.sets }.filter { it in sets }.distinct().joinToString(", "))
            if (named != null && owners.isNotEmpty()) bad(SkipWhy.SETTING_TAKEN, owners.flatMap { it.sets }.filter { it in sets }.distinct().joinToString(", "))
            val old = named ?: owners.firstOrNull()
            if (changes.any { it is SetupChange.WatchSettings && old != null && it.replaces == old.id }) bad(SkipWhy.DUPLICATE, name)
            taken += sets
            // New things start off: on only when the file says so; a routine changed keeps its switch unless it says.
            val on = bool(o, "on") ?: old?.on ?: false
            val r = WhileRoutine(old?.id ?: "", name, sets, ValueRules(cases, otherwise), on, bool(o, "only_worn") ?: old?.onlyWorn ?: true)
            changes += SetupChange.WatchSettings(next++, r, old?.id, needs)
        }

        // ---- the watch button ----

        private fun button(e: JsonElement) {
            val o = obj(e)
            state.watch ?: bad(SkipWhy.NO_WATCH)
            val replace = when (val m = str(o, "mode")?.trim()?.lowercase() ?: "replace") {
                "replace" -> true
                "add" -> false
                else -> bad(SkipWhy.BAD_VALUE, "mode: $m")
            }
            val list = arr(o, "steps") ?: bad(SkipWhy.NO_STEPS)
            if (list.size() == 0 && !replace) bad(SkipWhy.NO_STEPS)
            val needs = mutableSetOf<Int>()
            var login = false
            val rules = LinkedHashMap<ButtonStep, Rule>()
            val steps = list.mapIndexed { i, s ->
                val so = obj(s)
                val step = if (str(so, "type") == RING && bool(so, "stop_on_fail") != true) ButtonStep.Ring else {
                    val (a, l) = action(so, i + 1, needs)
                    login = login || l
                    ButtonStep.Action(a)
                }
                rule(so, WhenFeature.BUTTON_STEP, needs)?.let { rules[step] = it }
                step
            }.distinct()
            changes += SetupChange.WatchButton(next++, steps, rules, replace, login, needs)
        }

        // ---- JSON ----

        private fun obj(e: JsonElement): JsonObject = e.takeIf { it.isJsonObject }?.asJsonObject ?: bad(SkipWhy.NOT_AN_OBJECT)
        private fun str(o: JsonObject, k: String): String? = o.get(k)?.takeIf { !it.isJsonNull }?.let { if (it.isJsonPrimitive) it.asString else bad(SkipWhy.BAD_VALUE, k) }
        private fun bool(o: JsonObject, k: String): Boolean? = o.get(k)?.takeIf { !it.isJsonNull }?.let {
            if (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) it.asBoolean else bad(SkipWhy.BAD_VALUE, k)
        }
        private fun num(o: JsonObject, k: String): Double? = o.get(k)?.takeIf { !it.isJsonNull }?.let {
            if (it.isJsonPrimitive && it.asJsonPrimitive.isNumber) it.asDouble.takeIf(Double::isFinite) ?: bad(SkipWhy.BAD_VALUE, k) else bad(SkipWhy.BAD_VALUE, k)
        }
        private fun int(o: JsonObject, k: String): Int? = num(o, k)?.let { d -> d.toInt().takeIf { it.toDouble() == d } ?: bad(SkipWhy.BAD_VALUE, k) }
        private fun arr(o: JsonObject, k: String): JsonArray? = o.get(k)?.takeIf { !it.isJsonNull }?.let { if (it.isJsonArray) it.asJsonArray else bad(SkipWhy.BAD_VALUE, k) }
    }

    private val CLOCK = Regex("^([01]?[0-9]|2[0-3]):([0-5][0-9])$")
    private val ENTITY = Regex("^(scene|script)\\.[a-z0-9_]{1,100}$")
    /** A condition's key: "<provider>/<condition>" ("js:weather/rain_within_30"). */
    private val FACT = Regex("^[a-z]+:[A-Za-z0-9_.-]+/[A-Za-z0-9_.:-]+$")

    /** Every setting a watch settings routine may set (on a watch that has it), by id. */
    val SETTABLE: Map<String, CatalogSetting> by lazy { SettingChoices.any().associate { it.setting.id to it.setting } }
    /** Every setting "set_watch_settings" may set. */
    val CODED: Map<String, CatalogSetting> by lazy { SETTABLE.filterValues { it.source is Source.Coded } }
}
