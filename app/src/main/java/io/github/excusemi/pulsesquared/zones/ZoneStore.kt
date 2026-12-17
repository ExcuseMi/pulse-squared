package io.github.excusemi.pulsesquared.zones

import android.content.Context
import io.github.excusemi.pulsesquared.history.HistoryDb
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * The zone settings, the watch's profile values they are made from (kept from the last read, so the zones work while
 * the watch is away) and whether the watch has a live heart rate (the standard heart rate service). Phone only.
 */
class ZoneStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("heart_zones", Context.MODE_PRIVATE)

    var settings: ZoneSettings
        get() = ZoneSettings(
            method = runCatching { ZoneMethod.valueOf(prefs.getString(METHOD, null) ?: "") }.getOrDefault(ZoneMethod.PERCENT_MAX),
            // The highest heart rate has one home, Profile and goals (the watch's own or the person's number there): no
            // second number of the zones' own.
            ownMax = null,
            targets = decodeTargets(prefs.getString(TARGETS, null)),
        )
        set(v) {
            prefs.edit().putString(METHOD, v.method.name).putInt(OWN_MAX, v.ownMax ?: 0).putString(TARGETS, encodeTargets(v.targets)).apply()
            changes.value++
        }

    /** The watch's profile as last read: birth date, highest and resting heart rate. */
    var profile: ZoneFacts
        get() = ZoneFacts(
            birth = prefs.getString(BIRTH, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            watchMax = prefs.getInt(WATCH_MAX, 0).takeIf { it > 0 },
            rest = prefs.getInt(WATCH_REST, 0).takeIf { it > 0 },
        )
        set(v) {
            prefs.edit().putString(BIRTH, v.birth?.toString()).putInt(WATCH_MAX, v.watchMax ?: 0).putInt(WATCH_REST, v.rest ?: 0).apply()
            changes.value++
        }

    /** Values read from the watch's profile go in; a value not read keeps the one kept before. */
    fun mergeProfile(birth: LocalDate?, max: Int?, rest: Int?) {
        if (birth == null && max == null && rest == null) return
        val before = profile
        val after = merge(before, birth, max, rest)
        if (after != before) profile = after
    }

    /** True when the watch last connected had the standard heart rate service; false when it had not; null before any connection. */
    var liveHeartRate: Boolean?
        get() = if (prefs.contains(LIVE)) prefs.getBoolean(LIVE, false) else null
        set(v) {
            if (v == null) prefs.edit().remove(LIVE).apply() else prefs.edit().putBoolean(LIVE, v).apply()
            changes.value++
        }

    /**
     * What the zones are made from: the profile's birth date and highest heart rate, and as resting heart rate the
     * median of recent days' (the watch's daily value), else the profile's. A watch whose resting heart rate is set by hand
     * ([io.github.excusemi.pulsesquared.history.RestHrSources]): the profile's, the number chosen.
     */
    suspend fun facts(context: Context, watch: String): ZoneFacts {
        val p = profile
        val days = withContext(Dispatchers.IO) { runCatching { HistoryDb.forWatch(context, watch).dao().allDays() }.getOrDefault(emptyList()) }
        return factsOf(p, io.github.excusemi.pulsesquared.history.RestHrSources.of(context, watch), days)
    }

    /** The zones as set now; null while no highest heart rate is known. */
    suspend fun zones(context: Context, watch: String, today: LocalDate = LocalDate.now()): Zones? = HeartZones.of(settings, facts(context, watch), today)

    companion object {
        private const val METHOD = "method"
        private const val OWN_MAX = "own_max"
        private const val TARGETS = "targets"
        private const val BIRTH = "birth"
        private const val WATCH_MAX = "watch_max"
        private const val WATCH_REST = "watch_rest"
        private const val LIVE = "live_hr"

        /** The profile's settings ([ZoneFacts] is made from), by their catalogue keys. */
        val PROFILE_KEYS = listOf("profile_birth_date", "max_heart_rate", "resting_heart_rate")

        /** [p] with the resting heart rate the zones use: [p]'s own while set by hand, else the median of the last 30 [days] that hold. Pure. */
        fun factsOf(p: ZoneFacts, rest: io.github.excusemi.pulsesquared.history.RestHr.Source, days: List<io.github.excusemi.pulsesquared.history.DayRow>): ZoneFacts {
            if (rest.byHand == true) return p
            val values = io.github.excusemi.pulsesquared.history.RestHr.cleaned(days).takeLast(30).map { it.hrRest }
            return p.copy(rest = HeartZones.restFromDays(values) ?: p.rest)
        }

        /** [before] with what was read over it. Pure. */
        fun merge(before: ZoneFacts, birth: LocalDate?, max: Int?, rest: Int?): ZoneFacts =
            ZoneFacts(birth = birth ?: before.birth, watchMax = max ?: before.watchMax, rest = rest ?: before.rest)

        /** A birth date as a setting reads it (an ISO date, or a date). Pure. */
        fun birthOf(v: Any?): LocalDate? = v as? LocalDate ?: (v as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

        /**
         * The profile values in a setting read's [frame] (code first): birth date, highest and resting heart rate; null
         * when the frame holds none of them. Pure.
         */
        fun profileOf(frame: ByteArray): Triple<LocalDate?, Int?, Int?>? {
            val code = frame.firstOrNull()?.toInt()?.and(0xFF) ?: return null
            val settings = PROFILE_KEYS.mapNotNull { io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.find(it) }.filter { it.code == code }
            if (settings.isEmpty()) return null
            fun value(key: String) = settings.firstOrNull { it.key == key }?.let { s -> runCatching { s.read(frame) }.getOrNull() }
            return Triple(birthOf(value("profile_birth_date")), value("max_heart_rate") as? Int, value("resting_heart_rate") as? Int)
                .takeIf { it.first != null || it.second != null || it.third != null }
        }

        /** Bumped on every change: screens that show zones read again. */
        val changes = MutableStateFlow(0)
        val changed: StateFlow<Int> = changes

        /** "3:2,7:4": activity code to target zone. Pure. */
        fun encodeTargets(t: Map<Int, Int>): String = t.entries.filter { it.value in 1..HeartZones.COUNT }.joinToString(",") { "${it.key}:${it.value}" }

        fun decodeTargets(s: String?): Map<Int, Int> = s.orEmpty().split(',').mapNotNull { p ->
            val (k, v) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            val code = k.toIntOrNull() ?: return@mapNotNull null
            val zone = v.toIntOrNull()?.takeIf { it in 1..HeartZones.COUNT } ?: return@mapNotNull null
            code to zone
        }.toMap()
    }
}
