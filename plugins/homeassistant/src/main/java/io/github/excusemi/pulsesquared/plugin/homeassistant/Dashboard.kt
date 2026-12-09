package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SettingType
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.security.MessageDigest

/**
 * The Home Assistant dashboard of one watch: one sections view (Today, Heart rate, Sleep, Activities, Watch, Status),
 * built only from the entities that watch has (object id to entity id) and only with Home Assistant's own cards.
 * Pure: no network. The config carries a marker so the plugin only ever changes or removes a dashboard it made.
 */
object Dashboard {
    const val MARKER_KEY = ExternalIds.DASHBOARD_MARKER
    const val MARKER_VERSION = 2L
    const val DEFAULT_STEP_GOAL = 8000

    /** The languages a dashboard can be made in: the plugin's text table. */
    val LANGUAGES: Set<String> = HaTexts.TABLE.keys

    /** The dashboard's address: [ExternalIds.DASHBOARD_PREFIX], "-" and the watch id without its "gshock-". */
    fun urlPath(watch: WatchId): String = urlPath(ExternalIds.DASHBOARD_PREFIX, watch)

    /** The address the version before the rename gave it ([ExternalIds.OLD_DASHBOARD_PREFIX]); read only. */
    fun oldUrlPath(watch: WatchId): String = urlPath(ExternalIds.OLD_DASHBOARD_PREFIX, watch)

    private fun urlPath(prefix: String, watch: WatchId): String =
        prefix + "-" + watch.key.lowercase().removePrefix("gshock-").map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("").trim('-').ifEmpty { "watch" }

    /** True only for a config this plugin wrote for [watch] (also under the marker of the version before the rename). */
    fun isOurs(config: Any?, watch: WatchId): Boolean {
        val m = config as? Map<*, *> ?: return false
        val marker = (m[MARKER_KEY] ?: m[ExternalIds.OLD_DASHBOARD_MARKER]) as? Map<*, *> ?: return false
        return marker["device"] == watch.key
    }

    /** The first of [tags] the plugin has texts in ("nl-BE" is "nl"); English when none. */
    fun language(tags: List<String>): String =
        tags.map { PluginStrings.normalize(it).substringBefore('-') }.firstOrNull { it in LANGUAGES } ?: "en"

    /** Setting keys of the host's catalogue on the Watch section, in order, with their text. */
    val CONTROLS = listOf("watch_face" to "dash_face", "auto_light" to "dash_auto_light", "hr_measurement" to "dash_hr_measurement")

    /**
     * Object ids of the entities a dashboard may show for [watch]: the values it has now ([Entities.valuesFor]: its
     * capabilities, "Share health data", the family's [unsupported] measurements left out), its settings ([catalog]),
     * and the notification and read buttons. A stale entity of another one is never shown.
     */
    fun allowed(watch: PairedWatch, catalog: List<SettingInfo>, health: Boolean, unsupported: Set<String>): Set<String> =
        Entities.valuesFor(watch.capabilities, health, unsupported).map { it.obj }.toSet() + catalog.map { "setting_" + it.key } + "notify" + "refresh"

    fun build(watch: WatchId, title: String, found: Map<String, String>, stepGoal: Int?, lang: String): Map<String, Any?> {
        val strings = PluginStrings(HaTexts.TABLE, listOf(lang))
        fun tr(key: String) = strings.t(key)
        fun tile(obj: String, key: String, color: String? = null) = found[obj]?.let { tileCard(it, tr(key), color) }
        val goal = stepGoal?.takeIf { it > 0 } ?: DEFAULT_STEP_GOAL

        val sections = listOf(
            section(
                tr("dash_today"), "mdi:walk",
                found["steps_today"]?.let { gauge(tr("dash_steps"), it, goal) },
                tile("energy_today", "dash_energy", DashboardColors.HEART),
                tile("active_minutes", "dash_active", DashboardColors.STEPS),
                tile("distance_today", "dash_distance", DashboardColors.TIDE),
                tile("battery", "dash_battery", DashboardColors.SIGNAL),
            ),
            section(
                tr("dash_heart"), "mdi:heart-pulse",
                tile("heart_rate", "dash_hr_now", DashboardColors.HEART),
                tile("hr_rest", "dash_hr_rest", DashboardColors.HEART),
                tile("hr_min", "dash_hr_min", DashboardColors.HEART),
                tile("hr_max", "dash_hr_max", DashboardColors.HEART),
                found["heart_rate"]?.let { history(tr("dash_hr_day"), it, tr("dash_heart"), 24) },
            ),
            section(
                tr("dash_sleep"), "mdi:sleep",
                tile("sleep_score", "dash_sleep_score", DashboardColors.SLEEP),
                tile("sleep_total", "dash_sleep_total", DashboardColors.SLEEP),
                tile("sleep_fell_asleep", "dash_fell_asleep", DashboardColors.SLEEP),
                tile("sleep_woke_up", "dash_woke_up", DashboardColors.SLEEP),
                tile("sleep_deep", "dash_deep", DashboardColors.STAGE_DEEP),
                tile("sleep_light", "dash_light", DashboardColors.STAGE_LIGHT),
                tile("sleep_rem", "dash_rem", DashboardColors.STAGE_REM),
                found["sleep_score"]?.let { week(tr("dash_sleep_week"), it) },
            ),
            section(
                tr("dash_activities"), "mdi:run",
                tile("workout_sport", "dash_last_workout", DashboardColors.ACCENT),
                tile("workout_start", "dash_workout_start", DashboardColors.ACCENT),
                tile("workout_duration", "dash_workout_duration", DashboardColors.ACCENT),
                tile("workout_hr_avg", "dash_workout_hr", DashboardColors.HEART),
                found["workout_sport"]?.let { logbook(tr("dash_recent"), it) },
            ),
            section(
                tr("dash_watch"), "mdi:watch",
                *CONTROLS.map { (key, text) -> found["setting_$key"]?.let { tileCard(it, tr(text), DashboardColors.ACCENT) } }.toTypedArray(),
                found["notify"]?.let { action(tr("dash_test_notification"), "mdi:message-text", "notify.send_message", it, mapOf("message" to tr("dash_test_message"))) },
            ),
            section(
                tr("dash_status"), "mdi:information-outline",
                tile("connected", "dash_connected", DashboardColors.TIDE),
                tile("last_health_read", "dash_last_read"),
                tile("last_sync", "dash_last_sync"),
                tile("firmware", "dash_firmware"),
                found["refresh"]?.let { action(tr("dash_read_now"), "mdi:refresh", "button.press", it, null) },
            ),
        ).filterNotNull()
        val views = if (sections.isEmpty()) emptyList() else listOf(
            linkedMapOf("title" to tr("dash_view"), "path" to "watch", "icon" to "mdi:watch", "type" to "sections", "max_columns" to 3, "sections" to sections),
        )
        return linkedMapOf(
            MARKER_KEY to linkedMapOf("device" to watch.key, "version" to MARKER_VERSION),
            "title" to title,
            "views" to views,
        )
    }

    /**
     * The fingerprint of a config as Home Assistant keeps it: the same for the same content, whatever the order of
     * its keys. The plugin stores it with each save; a config with another one was edited by someone else.
     */
    fun hash(config: Any?): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(Json.write(canonical(JsonReader.read(Json.write(config)))).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun canonical(v: Any?): Any? = when (v) {
        is Map<*, *> -> v.entries.sortedBy { it.key.toString() }.associateTo(LinkedHashMap()) { it.key.toString() to canonical(it.value) }
        is List<*> -> v.map(::canonical)
        else -> v
    }

    /**
     * Object id to the entity id Home Assistant gives each entity of [watch] on first discovery, for the YAML (which
     * cannot read the entity registry without an administrator's token).
     */
    fun predictedEntities(watch: PairedWatch, catalog: List<SettingInfo>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val device = Entities.slug(watch.name)
        for (e in Entities.VALUES) {
            out[e.obj] = Entities.defaultEntityId(e, watch.name) ?: "${e.component}.${Entities.slug(watch.name + " " + e.name)}"
        }
        for (s in catalog) {
            val component = when (s.type) {
                SettingType.CHOICE -> "select"
                SettingType.BOOL -> "switch"
                SettingType.WHOLE -> if (s.only != null) "select" else "number"
                SettingType.TIME -> "text"
            }
            out["setting_" + s.key] = "$component.${Entities.slug(watch.name + " " + Discovery.label(s.label))}"
        }
        out["notify"] = "notify.${device}_notification"
        out["refresh"] = "button.${device}_read_values"
        return out
    }

    private fun section(heading: String, icon: String, vararg cards: Map<String, Any?>?): Map<String, Any?>? {
        val present = cards.filterNotNull()
        if (present.isEmpty()) return null
        return linkedMapOf("type" to "grid", "cards" to listOf(linkedMapOf("type" to "heading", "heading" to heading, "icon" to icon)) + present)
    }

    private fun tileCard(entity: String, name: String, color: String?) = linkedMapOf<String, Any?>("type" to "tile", "entity" to entity, "name" to name).also {
        if (color != null) it["color"] = color
    }

    /** Steps against the goal, in the token colours: below half, below the goal, reached. */
    private fun gauge(name: String, entity: String, max: Int) = linkedMapOf(
        "type" to "gauge", "name" to name, "entity" to entity, "min" to 0, "max" to max, "needle" to false,
        "segments" to listOf(
            linkedMapOf("from" to 0, "color" to DashboardColors.MUTED),
            linkedMapOf("from" to max / 2, "color" to DashboardColors.SIGNAL),
            linkedMapOf("from" to max, "color" to DashboardColors.STEPS),
        ),
        "grid_options" to linkedMapOf("columns" to 12),
    )

    private fun history(title: String, entity: String, name: String, hours: Int) = linkedMapOf(
        "type" to "history-graph", "title" to title, "hours_to_show" to hours, "entities" to listOf(linkedMapOf("entity" to entity, "name" to name)),
        "grid_options" to linkedMapOf("columns" to 12),
    )

    /** Home Assistant's own long-term statistics: one bar a night for a week. */
    private fun week(title: String, entity: String) = linkedMapOf(
        "type" to "statistics-graph", "title" to title, "entities" to listOf(entity), "days_to_show" to 7, "period" to "day",
        "stat_types" to listOf("mean"), "chart_type" to "bar", "grid_options" to linkedMapOf("columns" to 12),
    )

    /** Each change of the last workout is one workout: the logbook of two weeks is the recent list. */
    private fun logbook(title: String, entity: String) = linkedMapOf(
        "type" to "logbook", "title" to title, "target" to linkedMapOf("entity_id" to listOf(entity)), "hours_to_show" to 336,
        "grid_options" to linkedMapOf("columns" to 12, "rows" to 4),
    )

    /** A tile like the others that runs [service] on [entity] when tapped (tile or icon). */
    private fun action(name: String, icon: String, service: String, entity: String, data: Map<String, Any?>?): Map<String, Any?> {
        val tap = linkedMapOf<String, Any?>("action" to "perform-action", "perform_action" to service, "target" to linkedMapOf("entity_id" to entity))
        if (data != null) tap["data"] = data
        return linkedMapOf(
            "type" to "tile", "entity" to entity, "name" to name, "icon" to icon, "color" to DashboardColors.ACCENT, "hide_state" to true,
            "tap_action" to tap, "icon_tap_action" to tap,
        )
    }
}

/** The Pulse Squared colours ([design/tokens.json], dark set), copied: the plugin ships without the app's resources. */
object DashboardColors {
    const val ACCENT = "#35D0E0"
    const val MUTED = "#9D9D9D"
    const val HEART = "#EB6263"
    const val STEPS = "#0AAC23"
    const val SLEEP = "#338CED"
    const val TIDE = "#00A888"
    const val SIGNAL = "#F4A540"
    const val STAGE_REM = "#9DC8F7"
    const val STAGE_LIGHT = "#519CED"
    const val STAGE_DEEP = "#1B64BE"

    /** Token name to the value used here, for the test against the tokens file. */
    val USED = mapOf(
        "accent" to ACCENT, "muted" to MUTED, "heart" to HEART, "steps" to STEPS, "sleep" to SLEEP, "tide" to TIDE,
        "signal" to SIGNAL, "stageRem" to STAGE_REM, "stageLight" to STAGE_LIGHT, "stageDeep" to STAGE_DEEP,
    )
}
