package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.autolight.Place
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** The face the plan last chose, with its [reason] ([bpm] for the heart rate reasons). */
data class AutoFaceChoice(
    val face: Face, val reason: Reason?, val bpm: Long? = null,
    /** The rule that gave it (-1: Otherwise; null: kept before the rules). */
    val rule: Int? = null,
    /** The conditions of that rule that hold ([io.github.excusemi.pulsesquared.conditions.RuleCodec]). */
    val why: String? = null,
) {
    /** [why] as conditions. */
    fun held(): List<io.github.excusemi.pulsesquared.conditions.Condition> =
        io.github.excusemi.pulsesquared.conditions.RuleCodec.decode(why)?.conditions.orEmpty()
}

/** [AutoFaceSettings] on the phone (one for every watch), what the feature keeps between events and the face it last knew. Android-free. */
class AutoFaceStore(private val kv: KeyValueStore) {
    private val gson = com.google.gson.Gson()

    fun load(): AutoFaceSettings {
        val d = AutoFaceSettings()
        val moments = Moment.entries.mapNotNull { m -> kv.get(MOMENT + m.name.lowercase())?.let { m to decode(it, m) } }.toMap()
        return AutoFaceSettings(
            on = kv.get(ON)?.toBooleanStrictOrNull() ?: d.on,
            moments = moments,
            hrHigh = (kv.get(HR_HIGH)?.toIntOrNull() ?: d.hrHigh).coerceIn(AutoFaceSettings.HR_HIGH_RANGE),
            hrBack = (kv.get(HR_BACK)?.toIntOrNull() ?: d.hrBack).coerceIn(AutoFaceSettings.HR_BACK_RANGE),
            tideArea = kv.get(TIDE_AREA) ?: d.tideArea,
            nightStartMin = kv.get(NIGHT_START)?.toIntOrNull()?.takeIf(AutoFaceSettings::nightStartOk) ?: d.nightStartMin,
        )
    }

    fun save(s: AutoFaceSettings) = kv.putAll(mapOf(
        ON to s.on.toString(), HR_HIGH to s.hrHigh.toString(), HR_BACK to s.hrBack.toString(), TIDE_AREA to s.tideArea,
        NIGHT_START to s.nightStartMin.toString(),
    ) + s.moments.map { (m, c) -> MOMENT + m.name.lowercase() to encode(c) })

    var state: AutoFaceState
        get() = kv.get(STATE)?.let { runCatching { gson.fromJson(it, AutoFaceState::class.java) }.getOrNull() } ?: AutoFaceState()
        set(v) = kv.put(STATE, gson.toJson(v))

    /** The face the watch shows as far as the feature knows (its writes and the setting changes it saw). */
    var watch: WatchFace
        get() = WatchFace(kv.get(FACE), kv.get(ITEM))
        set(v) {
            if (v.face == null) kv.delete(FACE) else kv.put(FACE, v.face)
            if (v.item == null) kv.delete(ITEM) else kv.put(ITEM, v.item)
        }

    /** A face not written because the watch was away, or whose write (its own or its item's) failed: written when it is back, or at the next try on the same link. */
    var pending: Face?
        get() = kv.get(PENDING)?.let { decodeFace(it) }
        set(v) { if (v == null) kv.delete(PENDING) else kv.put(PENDING, encodeFace(v)) }

    /** A face was not written because the face was pinned: when the pin ends the face for that moment is set. */
    var heldByPin: Boolean
        get() = kv.get(HELD) == "1"
        set(v) { if (v) kv.put(HELD, "1") else kv.delete(HELD) }

    /**
     * The face the plan last chose and why (the Watch tab's Automatic row reads it): kept at each step that picks a
     * face, written or not; null before the first.
     */
    var last: AutoFaceChoice?
        get() = kv.get(LAST)?.split('|', limit = 6)?.takeIf { it.size >= 4 }?.let { p ->
            val face = p[0].takeIf { it.isNotBlank() } ?: return null
            AutoFaceChoice(Face(face, p[1].ifBlank { null }), runCatching { Reason.valueOf(p[2]) }.getOrNull(), p[3].toLongOrNull(),
                p.getOrNull(4)?.toIntOrNull(), p.getOrNull(5)?.ifBlank { null })
        }
        set(v) {
            if (v == null) kv.delete(LAST)
            else kv.put(LAST, (listOf(v.face.face, v.face.item.orEmpty(), v.reason?.name.orEmpty(), v.bpm?.toString().orEmpty()) +
                (if (v.rule != null) listOf(v.rule.toString(), v.why.orEmpty()) else emptyList())).joinToString("|"))
        }

    /** The face rules ([FaceRules]); null before they were made from the moments, or when the kept ones do not read ([rulesKept]). */
    var rules: io.github.excusemi.pulsesquared.conditions.ValueRules<Face>?
        get() = io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.read(kv, RULES, FaceRules::decode)
        set(v) { if (v == null) kv.delete(RULES) else kv.put(RULES, FaceRules.save(v)) }

    /** Rules are kept (read or not): they are never made again from the moments over them. */
    val rulesKept: Boolean get() = io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.kept(kv, RULES)

    /** The feature was ever switched on or off (its key is kept). */
    val touched: Boolean get() = kv.get(ON) != null

    /** On as the runner last saw the routine "Watch face" (null: not seen yet), to tell a change of it. */
    var routineOn: Boolean
        get() = kv.get(ROUTINE_ON) == "1"
        set(v) = kv.put(ROUTINE_ON, if (v) "1" else "0")

    /** The day (ISO date) the state line was last logged. */
    var stateLoggedDay: String?
        get() = kv.get(STATE_LOGGED)
        set(v) { if (v == null) kv.delete(STATE_LOGGED) else kv.put(STATE_LOGGED, v) }

    /** The last place the phone gave, for the tide moment while it gives none for a while (in the background). */
    var place: Place.At?
        get() = kv.get(PLACE)?.split(',')?.takeIf { it.size == 2 }?.let { (a, b) ->
            val lat = a.toDoubleOrNull() ?: return null
            val lon = b.toDoubleOrNull() ?: return null
            Place.At(lat, lon)
        }
        set(v) { if (v == null) kv.delete(PLACE) else kv.put(PLACE, "${v.lat},${v.lon}") }

    companion object {
        const val ON = "auto_face.on"
        const val PLACE = "auto_face.place"
        const val HR_HIGH = "auto_face.hr_high"
        const val HR_BACK = "auto_face.hr_back"
        const val TIDE_AREA = "auto_face.tide_area"
        const val NIGHT_START = "auto_face.night_start"
        const val MOMENT = "auto_face.moment."
        const val STATE = "auto_face.state"
        const val FACE = "auto_face.watch_face"
        const val ITEM = "auto_face.watch_item"
        const val PENDING = "auto_face.pending"
        const val HELD = "auto_face.held_by_pin"
        const val STATE_LOGGED = "auto_face.state_logged"
        const val LAST = "auto_face.last"
        const val RULES = "auto_face.rules"
        const val ROUTINE_ON = "auto_face.routine_on"

        /** "1|custom|steps": on, the face, the item (empty for none). */
        fun encode(c: MomentChoice) = (if (c.on) "1|" else "0|") + encodeFace(c.face)

        fun decode(v: String, m: Moment): MomentChoice {
            val on = v.substringBefore('|') == "1"
            return MomentChoice(on, decodeFace(v.substringAfter('|')) ?: m.default)
        }

        private fun encodeFace(f: Face) = f.face + "|" + f.item.orEmpty()

        private fun decodeFace(v: String): Face? {
            val face = v.substringBefore('|').takeIf { it.isNotBlank() } ?: return null
            return Face(face, v.substringAfter('|', "").ifBlank { null })
        }
    }
}
