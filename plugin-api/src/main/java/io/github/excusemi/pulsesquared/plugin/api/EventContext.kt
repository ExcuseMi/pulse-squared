package io.github.excusemi.pulsesquared.plugin.api

import java.time.DayOfWeek

// The context: the latest value of every piece of state, built by the host from the state events of the activity log
// (EventKind.isState) and nothing else. Since 0.3.3.

/** Where a piece of state belongs: a watch, the phone or the app. */
enum class ContextScope { WATCH, PHONE, APP }

/**
 * One piece of state: [name] in [scope] (and [watch] for a watch's), its latest [value], and the event that set it
 * ([kind], [eventId], at context [version], [at] its createdAt). Names: README "Context".
 */
data class ContextEntry(
    val scope: ContextScope,
    val watch: WatchId?,
    val name: String,
    val value: EventValue,
    val kind: EventKind,
    val eventId: String,
    val version: Long,
    val at: Long,
)

/**
 * The latest value of every state a plugin may see, at [version]. The version grows by one with each state event;
 * every event carries the version it was made at ([EventRecord.contextVersion]). Made by the host.
 */
data class EventContext(val version: Long, val entries: List<ContextEntry>) {
    /** The watches with state in this context. */
    fun watches(): Set<WatchId> = entries.mapNotNullTo(LinkedHashSet()) { it.watch }

    /** [watch]'s state by name. */
    fun of(watch: WatchId): Map<String, EventValue> = byName(ContextScope.WATCH, watch)

    /** The phone's state by name. */
    fun phone(): Map<String, EventValue> = byName(ContextScope.PHONE, null)

    /** The app's state by name (locale, units, time zone, plugins, ...). */
    fun app(): Map<String, EventValue> = byName(ContextScope.APP, null)

    fun value(scope: ContextScope, name: String, watch: WatchId? = null): EventValue? =
        entries.firstOrNull { it.scope == scope && it.name == name && it.watch == watch }?.value

    /**
     * The locale this context holds (the `locale.*`, `units.*` and `timezone.*` names), over [base] for a part it
     * does not have.
     */
    fun locale(base: PluginLocale = PluginLocale.DEFAULT): PluginLocale {
        val a = app()
        fun s(n: String) = a[n]?.value as? String
        fun b(n: String) = a[n]?.value as? Boolean
        return base.copy(
            languageTags = s(ContextNames.LANGUAGE_TAGS)?.split(',')?.filter { it.isNotBlank() }?.ifEmpty { null } ?: base.languageTags,
            appLanguage = if (ContextNames.APP_LANGUAGE in a) s(ContextNames.APP_LANGUAGE)?.ifEmpty { null } else base.appLanguage,
            region = if (ContextNames.REGION in a) s(ContextNames.REGION)?.ifEmpty { null } else base.region,
            firstDayOfWeek = s(ContextNames.FIRST_DAY)?.let { runCatching { DayOfWeek.valueOf(it) }.getOrNull() } ?: base.firstDayOfWeek,
            hour24 = b(ContextNames.HOUR24) ?: base.hour24,
            measurementSystem = s(ContextNames.MEASUREMENT_SYSTEM)?.let { runCatching { MeasurementSystem.valueOf(it) }.getOrNull() } ?: base.measurementSystem,
            temperatureUnit = s(ContextNames.TEMPERATURE_UNIT)?.let { runCatching { TemperatureUnit.valueOf(it) }.getOrNull() } ?: base.temperatureUnit,
            units = a.filterKeys { it.startsWith(ContextNames.UNIT_PREFIX) }
                .mapNotNull { (k, v) -> (v.value as? String)?.let { k.removePrefix(ContextNames.UNIT_PREFIX) to it } }.toMap()
                .ifEmpty { base.units },
            timeZone = s(ContextNames.TIME_ZONE) ?: base.timeZone,
        )
    }

    // The watches as this context says them (since 0.3.5): what a plugin keeps from the context and the state events
    // instead of asking the app. Identity and connection need nothing; values and settings their kind of data.

    /** The paired watches ([ContextNames.PAIRED] yes), in the order of the context. */
    fun pairedWatches(): List<PairedWatch> = watches().mapNotNull(::pairedWatch)

    /** [watch] while it is paired, with its name, capabilities, connection and model; null otherwise. */
    fun pairedWatch(watch: WatchId): PairedWatch? {
        val s = of(watch)
        if (s[ContextNames.PAIRED]?.value != true) return null
        val caps = (s[ContextNames.CAPABILITIES]?.value as? String).orEmpty().split(',')
            .mapNotNullTo(LinkedHashSet()) { n -> Capability.entries.firstOrNull { it.name == n.trim() } }
        return PairedWatch(
            watch, (s[ContextNames.NAME]?.value as? String).orEmpty(), caps, s[ContextNames.CONNECTED]?.value == true,
            (s[ContextNames.MODEL]?.value as? String).orEmpty(),
        )
    }

    /** The paired watch connected now; null for none. */
    fun connectedWatch(): WatchId? = pairedWatches().firstOrNull { it.connected }?.id

    /** The connected watch, else the paired one whose connection changed last; null before the first connection. */
    fun currentWatch(): WatchId? = connectedWatch() ?: entries
        .filter { it.scope == ContextScope.WATCH && it.name == ContextNames.CONNECTED && it.watch != null && pairedWatch(it.watch) != null }
        .maxByOrNull { it.version }?.watch

    /** The name the context last said for [watch] (also while it is not paired); null for none. */
    fun watchName(watch: WatchId): String? = (of(watch)[ContextNames.NAME]?.value as? String)?.takeIf { it.isNotBlank() }

    /** [watch]'s values ([EventKind.WATCH_VALUES_CHANGED]) by value key, each with when it was set. */
    fun values(watch: WatchId): WatchValues {
        val e = entries.filter { it.scope == ContextScope.WATCH && it.watch == watch && it.kind == EventKind.WATCH_VALUES_CHANGED }
        return WatchValues(watch, e.associate { it.name to it.value.value }, e.associate { it.name to it.at })
    }

    /**
     * [values] with each [ValueType.LIST] value of [catalog] ([PluginHost.valueCatalog]) a list again: an event holds a
     * list as its JSON text. A list of numbers, booleans and nulls comes back (whole numbers Long); any other text stays.
     */
    fun values(watch: WatchId, catalog: List<ValueInfo>): WatchValues {
        val v = values(watch)
        val lists = catalog.filter { it.type == ValueType.LIST }.mapTo(HashSet()) { it.key }
        if (lists.isEmpty()) return v
        return v.copy(values = v.values.mapValues { (k, x) -> if (k in lists && x is String) flatList(x) ?: x else x })
    }

    /** [watch]'s settings ([EventKind.WATCH_SETTING_CHANGED]) by [SettingInfo.key]; read at the newest of them. */
    fun settings(watch: WatchId): SettingsSnapshot {
        val e = entries.filter {
            it.scope == ContextScope.WATCH && it.watch == watch && it.kind == EventKind.WATCH_SETTING_CHANGED && it.name.startsWith(ContextNames.SETTING_PREFIX)
        }
        return SettingsSnapshot(watch, e.associate { it.name.removePrefix(ContextNames.SETTING_PREFIX) to it.value.value }, e.maxOfOrNull { it.at })
    }

    private fun byName(scope: ContextScope, watch: WatchId?): Map<String, EventValue> =
        entries.filter { it.scope == scope && it.watch == watch }.associate { it.name to it.value }

    companion object {
        val EMPTY = EventContext(0, emptyList())

        /**
         * The context a host builds from the state events of [watches] (identity and connection), [values] and
         * [settings] (by [SettingInfo.key]), with values as an event holds them: whole numbers Long, fractions Double,
         * a list or map its JSON text. For a plugin's tests and a host without an event store. Since 0.3.5.
         */
        fun of(
            watches: List<PairedWatch>,
            values: Map<WatchId, Map<String, Any?>> = emptyMap(),
            settings: Map<WatchId, Map<String, Any?>> = emptyMap(),
        ): EventContext {
            val out = ArrayList<ContextEntry>()
            fun add(w: WatchId, name: String, value: Any?, kind: EventKind) {
                val v = field(value) ?: return
                val n = out.size + 1L
                out += ContextEntry(ContextScope.WATCH, w, name, EventValue(v), kind, "e$n", n, 1_000L + n)
            }
            for (pw in watches) {
                add(pw.id, ContextNames.CONNECTED, pw.connected, EventKind.WATCH_CONNECTION_CHANGED)
                add(pw.id, ContextNames.PAIRED, true, EventKind.WATCH_INFO_CHANGED)
                add(pw.id, ContextNames.NAME, pw.name.ifBlank { null }, EventKind.WATCH_INFO_CHANGED)
                if (pw.capabilities.isNotEmpty()) add(pw.id, ContextNames.CAPABILITIES, pw.capabilities.map { it.name }.sorted().joinToString(","), EventKind.WATCH_INFO_CHANGED)
                add(pw.id, ContextNames.MODEL, pw.model.ifBlank { null }, EventKind.WATCH_INFO_CHANGED)
                values[pw.id].orEmpty().forEach { (k, x) -> add(pw.id, k, x, EventKind.WATCH_VALUES_CHANGED) }
                settings[pw.id].orEmpty().forEach { (k, x) -> add(pw.id, ContextNames.setting(k), x, EventKind.WATCH_SETTING_CHANGED) }
            }
            return EventContext(out.size.toLong(), out)
        }

        /** `[1,2.5,null,true]` as a list; null for text that is not a flat list of numbers, booleans and nulls. */
        internal fun flatList(text: String): List<Any?>? {
            val t = text.trim()
            if (!t.startsWith('[') || !t.endsWith(']')) return null
            val inner = t.substring(1, t.length - 1).trim()
            if (inner.isEmpty()) return emptyList()
            return inner.split(',').map { p ->
                when (val e = p.trim()) {
                    "null" -> null
                    "true" -> true
                    "false" -> false
                    else -> e.toLongOrNull() ?: e.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
                }
            }
        }

        private fun field(x: Any?): Any? = when (x) {
            null -> null
            is Int, is Long, is Short, is Byte -> (x as Number).toLong()
            is Number -> x.toDouble().let { d -> if (d == Math.floor(d) && !d.isInfinite() && kotlin.math.abs(d) < 1e15) d.toLong() else d }
            is String, is Boolean -> x
            is Enum<*> -> x.name
            is Collection<*>, is Map<*, *> -> StringBuilder().also { json(it, x) }.toString()
            else -> null
        }

        /** JSON as the host writes a list or map value (numbers as they are, Long without ".0"). */
        private fun json(sb: StringBuilder, x: Any?) {
            when (x) {
                null -> sb.append("null")
                is Boolean, is Int, is Long, is Short, is Byte, is Double, is Float -> sb.append(x.toString())
                is Collection<*> -> { sb.append('['); x.forEachIndexed { i, e -> if (i > 0) sb.append(','); json(sb, e) }; sb.append(']') }
                is Map<*, *> -> {
                    sb.append('{')
                    x.entries.forEachIndexed { i, (k, v) -> if (i > 0) sb.append(','); json(sb, k.toString()); sb.append(':'); json(sb, v) }
                    sb.append('}')
                }
                else -> {
                    sb.append('"')
                    x.toString().forEach { c ->
                        when {
                            c == '"' || c == '\\' -> sb.append('\\').append(c)
                            c < ' ' -> sb.append("\\u%04x".format(c.code))
                            else -> sb.append(c)
                        }
                    }
                    sb.append('"')
                }
            }
        }
    }
}

/** Names of the context that a plugin reads by constant (README "Context" has them all). */
object ContextNames {
    /** A watch's: connected (yes/no). */
    const val CONNECTED = "connected"
    /** A watch's: paired in the app (yes/no), its name and capabilities (comma separated [Capability] names). */
    const val PAIRED = "info.paired"
    const val NAME = "info.name"
    const val CAPABILITIES = "info.capabilities"
    /** A watch's picked model and variant ([EventKind.WATCH_MODEL_CHANGED]). */
    const val MODEL = "info.model"
    const val VARIANT = "info.variant"
    /** A watch's setting: `setting.<SettingInfo.key>`. A value: its value key as it is (`health.steps_today`). */
    const val SETTING_PREFIX = "setting."

    const val LANGUAGE_TAGS = "locale.language_tags"
    const val APP_LANGUAGE = "locale.app_language"
    const val REGION = "locale.region"
    const val FIRST_DAY = "locale.first_day_of_week"
    const val HOUR24 = "units.hour24"
    const val MEASUREMENT_SYSTEM = "units.measurement_system"
    const val TEMPERATURE_UNIT = "units.temperature_unit"
    /** The app's own unit choices: `units.unit.<name>` ("units.unit.distance" to "km"). */
    const val UNIT_PREFIX = "units.unit."
    const val TIME_ZONE = "timezone.time_zone"

    fun setting(key: String) = SETTING_PREFIX + key

    /**
     * A watch's value: when its last health log read was recorded, watch local time, ISO 8601 without offset
     * ("2026-12-09T08:15:00"). Every `health.*` value is of that read. Since 0.4.28.
     */
    const val HEALTH_RECORDED_AT = "health.recorded_at"

    /**
     * The `health.*` values that count today. Of a read recorded on an earlier day ([HEALTH_RECORDED_AT]) they are not
     * today's: the host gives none of them until the first read of today. Since 0.4.28.
     */
    val HEALTH_TODAY: Set<String> = setOf(
        "health.steps_today", "health.kcal_today", "health.distance_m", "health.steps_by_hour",
        "health.active_seconds", "health.active_minutes", "health.walk_seconds", "health.run_seconds", "health.cycle_seconds",
        "health.sitting_seconds", "health.other_seconds",
        "health.hr_rest", "health.hr_min", "health.hr_max",
        "health.hr_by_slot", "health.hr_max_at", "health.hr_min_at", "health.hr_curve_max", "health.hr_curve_min",
    )
}
