package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import io.github.excusemi.pulsesquared.plugin.api.WatchValues
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * `context()` for JS plugins: the app's state now, as its events built it ([EventContext]): every paired watch with
 * its name, model and whether it is connected (every plugin sees those), and its values of the kinds listed in the
 * manifest's `permissions.reads` and approved by the person (`read:<KIND>`). Never a read of the watch itself.
 */
object JsState {
    const val NAME = "context"
    const val PREFIX = "read:"

    /**
     * The kinds a JS plugin may read: the watch's and the phone's basics and the phone's coarse location (about 1 km,
     * `phone.location`, each behind the person's OK); not the activity log.
     */
    val USES: Set<DataUse> = DataUse.WATCH + setOf(DataUse.PHONE, DataUse.PHONE_BATTERY, DataUse.PHONE_LOCATION, DataUse.PHONE_STATE, DataUse.CALENDAR)

    /** The health kinds: the host reads the watch's health log for a plugin that has one. */
    val HEALTH: Set<DataUse> = setOf(DataUse.STEPS, DataUse.HEART_RATE, DataUse.SLEEP, DataUse.BLOOD_OXYGEN, DataUse.WORKOUTS)

    fun use(name: String): DataUse? = USES.firstOrNull { it.name == name }

    /** The context names of holiday mode (the pair HOLIDAY_STARTED / HOLIDAY_ENDED). */
    const val HOLIDAY = "holiday"
    const val HOLIDAY_UNTIL = "holiday.until"

    private val gson = Gson()

    /** The body profile's watch settings and their names in `profile` (height cm, weight kg, birth date "YYYY-MM-DD", sex "male" or "female"). */
    val PROFILE = linkedMapOf("profile_height_cm" to "heightCm", "profile_weight_kg" to "weightKg", "profile_birth_date" to "birthDate", "profile_sex" to "sex")

    /**
     * [ctx] as the plugin with [uses] sees it: `{watches: [{id, name, model, connected, values: {key: value}}]}`, each
     * watch with `settings: {key: value}` too ([EventContext.settings]) when [uses] has [DataUse.WATCH_SETTINGS].
     * [conditions]: the app's "When" facts now (given whether the plugin may read the location), added to `phone`.
     */
    fun json(
        ctx: EventContext, catalog: List<ValueInfo>, uses: Set<DataUse>, conditions: ((location: Boolean) -> Map<String, Any?>)? = null,
        /** The phone's date now: the health values of today of an earlier day's read are left out ([ofToday]). Null: all kept. */
        today: LocalDate? = null,
    ): String {
        val allowed = catalog.filter { it.use in uses }
        val keys = allowed.mapTo(HashSet()) { it.key }
        val maps = allowed.filter { it.type == ValueType.MAP }.mapTo(HashSet()) { it.key }
        val watches = ctx.pairedWatches().map { w ->
            val read = ctx.values(w.id, allowed)
            val values = ofToday(read, today).filterKeys { it in keys }.filterValues { it != null }
                .mapValues { (k, v) -> if (k in maps && v is String) objectOf(v) ?: v else v }
                .let { v ->
                    // When the health values were read (plugin interface 0.4.28): with any of them, whichever kind they are of.
                    val at = read.values[ContextNames.HEALTH_RECORDED_AT]
                    if (at != null && v.keys.any { it.startsWith(HEALTH_PREFIX) }) v + (ContextNames.HEALTH_RECORDED_AT to at) else v
                }
            linkedMapOf<String, Any>("id" to w.id.key, "name" to w.name, "model" to w.model, "connected" to w.connected, "values" to values.toSortedMap()).apply {
                if (DataUse.WATCH_SETTINGS in uses) put("settings", ctx.settings(w.id).values.filterValues { it != null }.toSortedMap())
                // BODY_PROFILE (plugin interface 0.4.27): the body profile on the watch, for a resting energy estimate.
                if (DataUse.BODY_PROFILE in uses) {
                    val s = ctx.settings(w.id).values
                    val profile = PROFILE.mapNotNull { (key, name) -> s[key]?.let { name to (if (it is Number || it is Boolean) it else it.toString()) } }.toMap()
                    if (profile.isNotEmpty()) put("profile", profile)
                }
            }
        }
        val out = linkedMapOf<String, Any>("watches" to watches)
        // PHONE_STATE: holiday mode, from the phone's context (`holiday`, `holiday.until`); `holidayUntil` only when an end day is set.
        // Then the app's "When" facts (time, free day, asleep, driving, dark, DND, worn; the areas with PHONE_LOCATION):
        // a fact that is not known is left out. The old `holiday` stays as it was.
        if (DataUse.PHONE_STATE in uses) {
            val phone = ctx.phone()
            val until = (phone[HOLIDAY_UNTIL]?.value as? String)?.takeIf { phone[HOLIDAY]?.value == true }
            out["phone"] = linkedMapOf<String, Any>("holiday" to (phone[HOLIDAY]?.value == true)).apply {
                until?.let { put("holidayUntil", it) }
                runCatching { conditions?.invoke(DataUse.PHONE_LOCATION in uses) }.getOrNull()?.forEach { (k, v) -> if (v != null && k !in this) put(k, v) }
            }
        }
        return gson.toJson(out)
    }

    private const val HEALTH_PREFIX = "health."

    /**
     * [read]'s values without the health values of today ([ContextNames.HEALTH_TODAY]) when they are of a read of an
     * earlier day than [today]: the context keeps a value until it changes, so yesterday's energy would stand as
     * today's after midnight until the first read of the day. The read's day is `health.recorded_at`'s (watch local
     * time), which every health read gives; without it nothing is left out.
     */
    fun ofToday(read: WatchValues, today: LocalDate?): Map<String, Any?> {
        val day = (read.values[ContextNames.HEALTH_RECORDED_AT] as? String)?.let { runCatching { LocalDateTime.parse(it).toLocalDate() }.getOrNull() }
        if (today == null || day == null || !day.isBefore(today)) return read.values
        return read.values.filterKeys { it !in ContextNames.HEALTH_TODAY }
    }

    /** A map value ([ValueType.MAP], such as `phone.location`) that an event holds as its JSON text, as an object again. */
    private fun objectOf(text: String): Map<*, *>? = runCatching { gson.fromJson(text, Map::class.java) }.getOrNull()
}
