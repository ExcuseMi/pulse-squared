package io.github.excusemi.pulsesquared.setupimport

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionKind
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.DndChoice
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import java.time.DayOfWeek

/**
 * The import file (docs/IMPORT.md): JSON a person or an AI writes, read into the app's places, watch settings routines
 * and alert patterns. Every part is checked in full before anything changes; a part that does not read is left out
 * with the reason, never half taken. Pure.
 */
object SetupFormat {
    /** The key that marks the file, with its format version as value. */
    const val KEY = "pulse_squared_import"
    const val VERSION = 2
    /** The largest file read (characters). */
    const val MAX_CHARS = 256 * 1024

    private val TOP = setOf(KEY, "\$schema", "title", "places", "watch_settings", "routines", ALERT_PATTERNS)

    /** The alerts' choices for Do Not Disturb (docs/IMPORT.md). */
    const val ALERT_PATTERNS = "alert_patterns"

    /** Condition types and the app's kinds. */
    val CONDITIONS: Map<String, ConditionKind> = linkedMapOf(
        "time" to ConditionKind.TIME, "days" to ConditionKind.DAYS, "free_day" to ConditionKind.FREE_DAY, "asleep" to ConditionKind.ASLEEP,
        "driving" to ConditionKind.DRIVING, "in_place" to ConditionKind.IN_AREA, "away" to ConditionKind.AWAY, "dark" to ConditionKind.DARK,
        "dnd" to ConditionKind.DND, "condition" to ConditionKind.PROVIDER_FACT, "night_window" to ConditionKind.NIGHT_WINDOW,
        "after_waking" to ConditionKind.AFTER_WAKING, "step_goal" to ConditionKind.STEP_GOAL, "night_read" to ConditionKind.NIGHT_READ,
        "heart_rate_high" to ConditionKind.HEART_RATE_HIGH, "near_tide_port" to ConditionKind.TIDE_PORT,
    )

    private val DAYS = mapOf("mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY,
        "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY)

    /** A part that does not read: why, and which field or value. */
    private class Bad(val why: SkipWhy, val detail: String = "") : Exception(detail)

    private fun bad(why: SkipWhy, detail: String = ""): Nothing = throw Bad(why, detail)

    /** The steps that stay on the phone and the watch; any other (a message, a plugin's action) may send something to outside. */
    private val LOCAL_STEPS = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.let { b ->
        setOf(b.MESSAGE, b.FORWARD, b.BUZZ, b.SETTINGS, b.RING, b.PHONE_NOTE, b.FLASHLIGHT, b.PLAY_PAUSE, b.NEXT_TRACK, b.PREVIOUS_TRACK, b.PHOTO, b.WAYPOINT)
    }

    /** Whether a step of [r] may send something to outside the phone (the preview says so). Pure. */
    fun sendsOut(r: io.github.excusemi.pulsesquared.routine.model.Routine): Boolean = r.steps.any { it.call.key !in LOCAL_STEPS }

    /**
     * [text] read against [state]: what it would change, or why the whole file is refused. [link]: it came by an
     * import link, which any web page can hold: its routines start off, whatever it says.
     */
    fun read(text: String, state: SetupState, link: Boolean = false): SetupRead {
        if (text.length > MAX_CHARS) return SetupRead.Rejected(RejectWhy.TOO_BIG)
        val o = runCatching { JsonParser.parseString(text) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return SetupRead.Rejected(RejectWhy.NOT_JSON)
        val version = o.get(KEY)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: return SetupRead.Rejected(RejectWhy.NOT_OURS)
        if (version > VERSION) return SetupRead.Rejected(RejectWhy.NEWER, version.toString())
        // Version 1 had routines of the old shape: no migrations, it is read as a file of another app.
        if (version < VERSION) return SetupRead.Rejected(RejectWhy.NOT_OURS)
        return SetupRead.Ok(Planner(state, link).plan(o))
    }

    private class Planner(val state: SetupState, val link: Boolean = false) {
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
            val taken = mutableSetOf<String>()
            list(o, "watch_settings", PartKind.WATCH_SETTINGS) { e, _ -> watchSettings(e, taken) }
            o.get(ALERT_PATTERNS)?.let { e -> part(PartKind.ALERT_PATTERNS, 1, null) { alertPatterns(e) } }
            list(o, "routines", PartKind.ROUTINE) { e, _ -> routine(e) }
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
            } catch (e: Exception) {
                // Any other fault of one part (a value of the wrong JSON type): that part is left out, not the whole file.
                skipped += Skipped(kind, index, name?.trim()?.take(60), SkipWhy.BAD_VALUE, "")
            }
        }

        // ---- routines ----

        /**
         * A routine as the app keeps it ([io.github.excusemi.pulsesquared.routine.model.RoutineJson]). Matched by id,
         * else by its name when exactly one routine has it. A place reference is matched by its label to the places
         * there and those of the file; one that matches none stays as it is (the routine shows it broken).
         */
        private fun routine(e: JsonElement) {
            val o = obj(e)
            val idText = str(o, "id")?.trim()
            if (idText != null && !io.github.excusemi.pulsesquared.routine.model.RoutineIds.ID.matches(idText)) bad(SkipWhy.BAD_VALUE, "id")
            if (o.get("trigger")?.takeIf { it.isJsonObject }?.asJsonObject?.get("key") == null) bad(SkipWhy.MISSING, "trigger.key")
            val copy = o.deepCopy().apply { if (idText == null) addProperty("id", "import") }
            val read = io.github.excusemi.pulsesquared.routine.model.RoutineJson.routine(copy) ?: bad(SkipWhy.BAD_VALUE, "trigger")
            if (changes.any { it is SetupChange.RoutineChange && it.routine.id == read.id && idText != null }) bad(SkipWhy.DUPLICATE, read.id)
            val name = read.name?.trim()?.ifBlank { null }
            val replaces = when {
                idText != null && state.routines.any { it.id == idText } -> idText
                name != null -> state.routines.filter { it.name?.trim().equals(name, ignoreCase = true) }.singleOrNull()?.id
                else -> null
            }
            val needs = mutableSetOf<Int>()
            val matched = io.github.excusemi.pulsesquared.routine.model.RefMatch.routine(placesOf(read, needs), refs)
            val id = replaces ?: idText?.takeIf { i -> state.routines.none { it.id == i } } ?: newRoutineId()
            changes += SetupChange.RoutineChange(next++, matched.routine.copy(id = id, on = matched.routine.on && !link), replaces, needs, matched.unmatched.distinct())
        }

        /** Places: those there and those of the file; every other kind: the app's. */
        private val refs = object : io.github.excusemi.pulsesquared.routine.model.RefResolver {
            private fun places() = placeIds.values.map { (p, _) -> io.github.excusemi.pulsesquared.routine.model.Ref(io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE, p.id, p.name) }
            override fun find(kind: String, id: String) =
                if (kind == io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE) places().firstOrNull { it.id == id }
                else state.refs.let { r -> if (r == null) io.github.excusemi.pulsesquared.routine.model.Ref(kind, id, "") else r.find(kind, id) }
            override fun byLabel(kind: String, label: String) =
                if (kind == io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE) places().filter { it.label.trim().equals(label.trim(), ignoreCase = true) }
                else state.refs?.byLabel(kind, label).orEmpty()
        }

        private fun newRoutineId(): String = state.newRoutineId()

        private fun placesOf(r: io.github.excusemi.pulsesquared.routine.model.Routine, needs: MutableSet<Int>): io.github.excusemi.pulsesquared.routine.model.Routine {
            fun fix(a: io.github.excusemi.pulsesquared.routine.model.Arg): io.github.excusemi.pulsesquared.routine.model.Arg =
                if (a !is io.github.excusemi.pulsesquared.routine.model.Arg.Refs) a else a.copy(v = a.v.map { ref ->
                    if (ref.kind != io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE || ref.id == PhonePlaces.HOME_ID) ref
                    else placeIds[(ref.label.ifBlank { ref.id }).lowercase()]?.let { (p, change) -> change?.let(needs::add); ref.copy(id = p.id, label = p.name) } ?: ref
                })
            fun call(c: io.github.excusemi.pulsesquared.routine.model.Call) = c.copy(args = c.args.mapValues { fix(it.value) })
            // A recipient's name in a file may not be whose address it is: the address alone is shown.
            fun step(c: io.github.excusemi.pulsesquared.routine.model.Call) = c.copy(args = c.args - io.github.excusemi.pulsesquared.messages.MessageStep.TO_NAME)
            return r.copy(trigger = call(r.trigger), conditions = r.conditions.map { it.copy(call = call(it.call)) }, steps = r.steps.map { it.copy(call = step(call(it.call))) })
        }

        // ---- alert patterns ----

        /** {"during_dnd": {"normal": "list"}, "vibrate_only_during_dnd": true}: only what the file names changes. */
        private fun alertPatterns(e: JsonElement) {
            val o = obj(e)
            o.keySet().firstOrNull { it != "during_dnd" && it != "vibrate_only_during_dnd" }?.let { bad(SkipWhy.UNKNOWN_PART, "$ALERT_PATTERNS.$it") }
            val dnd = o.get("during_dnd")?.let { d ->
                if (!d.isJsonObject) DndChoice.named(str(o, "during_dnd")?.trim()?.lowercase()) ?: bad(SkipWhy.BAD_VALUE, "during_dnd")
                else {
                    // A file from before: a choice per pattern.
                    val known = BuzzPattern.BUILT_IN + BuzzPattern.OLD
                    val m = obj(d)
                    m.keySet().associate { k ->
                        (k.trim().lowercase().takeIf { it in known } ?: bad(SkipWhy.BAD_VALUE, "during_dnd.$k")) to
                            (str(m, k)?.trim()?.lowercase()?.takeIf { it in known } ?: bad(SkipWhy.BAD_VALUE, "during_dnd.$k"))
                    }.takeIf { it.isNotEmpty() }?.let(DndChoice::fold)
                }
            }
            val vibrate = bool(o, "vibrate_only_during_dnd")
            if (dnd == null && vibrate == null) return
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
                ConditionKind.SLEEP_LEFT -> bad(SkipWhy.UNKNOWN_CONDITION, type)
            }
        }

        private fun clock(o: JsonObject, key: String, type: String): Int {
            val m = CLOCK.matchEntire(str(o, key)?.trim() ?: bad(SkipWhy.MISSING, "$type.$key")) ?: bad(SkipWhy.BAD_VALUE, "$type.$key")
            return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
        }

        /** [v] as the routine keeps it for setting [id]; [leave]: "leave" may be given. */
        fun settingValue(id: String, v: JsonElement, leave: Boolean): String {
            val s = settable(id)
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

        private fun settable(id: String): CatalogSetting = SETTABLE[id] ?: bad(SkipWhy.UNKNOWN_SETTING, id)

        // ---- watch settings ----

        private fun watchSettings(e: JsonElement, taken: MutableSet<String>) {
            val o = obj(e)
            val name = str(o, "name")?.trim()?.take(60)?.ifBlank { null } ?: bad(SkipWhy.NO_NAME)
            state.watch ?: bad(SkipWhy.NO_WATCH)
            val sets = (arr(o, "settings") ?: bad(SkipWhy.MISSING, "settings")).map { (it as? JsonPrimitive)?.asString?.trim() ?: bad(SkipWhy.BAD_VALUE, "settings") }.distinct()
            if (sets.isEmpty()) bad(SkipWhy.MISSING, "settings")
            sets.forEach { settable(it) }
            sets.firstOrNull { it in taken }?.let { bad(SkipWhy.SETTING_TAKEN, it) }
            val feature = if (FaceRoutine.FACE in sets) WhenFeature.ROUTINE_FACE else WhenFeature.ROUTINE
            val needs = mutableSetOf<Int>()
            val cases = (arr(o, "cases") ?: bad(SkipWhy.MISSING, "cases")).mapIndexed { i, c ->
                val co = obj(c)
                val rule = rule(co, feature, needs) ?: bad(SkipWhy.MISSING, "cases[${i + 1}].only_when")
                val vo = co.get("values")?.takeIf { it.isJsonObject }?.asJsonObject ?: bad(SkipWhy.MISSING, "cases[${i + 1}].values")
                vo.keySet().firstOrNull { it !in sets }?.let { bad(SkipWhy.BAD_VALUE, "cases[${i + 1}].values.$it") }
                val values = sets.associateWith { id -> settingValue(id, vo.get(id) ?: bad(SkipWhy.MISSING, "cases[${i + 1}].values.$id"), leave = false) }
                ValueRule(values, rule)
            }
            if (cases.isEmpty()) bad(SkipWhy.MISSING, "cases")
            val ow = o.get("otherwise")?.let { if (it.isJsonObject) it.asJsonObject else bad(SkipWhy.BAD_VALUE, "otherwise") }
            ow?.keySet()?.firstOrNull { it !in sets }?.let { bad(SkipWhy.BAD_VALUE, "otherwise.$it") }
            val otherwise = sets.associateWith { id -> ow?.get(id)?.let { settingValue(id, it, leave = true) } ?: SettingValue.LEAVE }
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
    /** A condition's key: "<provider>/<condition>" ("js:weather/rain_within_30"). */
    private val FACT = Regex("^[a-z]+:[A-Za-z0-9_.-]+/[A-Za-z0-9_.:-]+$")

    /**
     * Every setting a watch settings routine may set (on a watch that has it), by id: the rows' choices and the
     * settings of the app's own subject routines no row offers (the watch sound pair, the heart rate sensor).
     */
    val SETTABLE: Map<String, CatalogSetting> by lazy {
        (SettingChoices.any().map { it.setting } + SubjectRoutines.Subject.entries.flatMap { it.sets }.mapNotNull { SettingsCatalog.find(it) })
            .associateBy { it.id }
    }
}
