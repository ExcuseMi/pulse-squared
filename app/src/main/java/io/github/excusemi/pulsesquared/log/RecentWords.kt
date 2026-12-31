package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.watchface.FaceNames

/**
 * The words of the Recent lines for the app's jobs: a values read lists what changed, a settings write the catalog
 * title and the new value, a failure its reason. Never a key, an id or a reason code. The events keep values and
 * reason codes only; the words come from [Words] when the line is shown. Pure.
 */
object RecentWords {
    private const val HR_REST = "health.hr_rest"

    /** The values a read line names, in its order: the keys and how they read. Others (times, lists) are not named. */
    private val READ_PARTS: List<Pair<List<String>, (Map<String, Any?>, Words) -> String?>> = listOf(
        listOf("health.steps_today") to { v, w -> num(v["health.steps_today"])?.let { w.t("recent_read_steps", "steps %1\$s", w.number(it)) } },
        listOf("health.sleep_total_min", "health.sleep_score") to { v, w ->
            num(v["health.sleep_total_min"])?.let { m ->
                w.t("recent_read_sleep", "sleep %1\$s", minutes(m.toInt(), w)) + (num(v["health.sleep_score"])?.let { " " + w.t("recent_score", "(score %1\$d)", it.toInt()) } ?: "")
            }
        },
        listOf(HR_REST) to { v, w -> num(v[HR_REST])?.let { w.t("recent_read_hr_rest", "resting heart rate %1\$d bpm", it.toInt()) } },
        listOf("health.spo2") to { v, w -> num(v["health.spo2"])?.let { w.t("recent_read_spo2", "blood oxygen %1\$d%%", it.toInt()) } },
        listOf("watch.battery") to { v, w -> num(v["watch.battery"])?.let { w.t("recent_read_battery", "battery %1\$d%%", it.toInt()) } },
    )

    /** Every value key a read line can name. */
    val NAMED_KEYS: Set<String> get() = READ_PARTS.flatMap { it.first }.toSet()

    /**
     * A values read's fields: the values of each named part that [read] changed against [before] (all of the part's
     * values, so a new sleep time keeps its score); keys in [skip] were already named in this run (the steps of a
     * health read's result, [RecentStepsMark]) and are left out. Empty when nothing named changed.
     */
    fun readFields(before: Map<String, Any?>, read: Map<String, Any?>, skip: Set<String> = emptySet()): Map<String, EventField> {
        val all = before + read
        val out = LinkedHashMap<String, EventField>()
        for ((keys, _) in READ_PARTS) {
            if (keys.none { it in read && it !in skip && !same(read[it], before[it]) }) continue
            keys.forEach { k -> EventField.of(all[k])?.let { out[k] = it } }
        }
        return out
    }

    /** "Read: steps 6,420, sleep 6 h 28 (score 54)" from a values event's fields; null when none is named. */
    fun readLine(fields: Map<String, EventField>, w: Words = Words.English, forLog: Boolean = false): String? {
        val v = fields.mapValues { it.value.value }
        // The resting heart rate can be the number of the body profile: in the log by name ([BodyValues]).
        val parts = READ_PARTS.mapNotNull { (keys, text) -> if (keys.none { it in v }) null else if (forLog && HR_REST in keys) "resting heart rate" else text(v, w) }
        return if (parts.isEmpty()) null else w.t("recent_read", "Synced: %1\$s", parts.joinToString(", "))
    }

    /** A values read as one line: what changed, or why it failed; null when nothing named changed. */
    fun valuesRead(before: Map<String, Any?>, read: Map<String, Any?>, result: PluginResult<*>, skip: Set<String> = emptySet()): String? =
        if (result is PluginResult.Failed) readFailed(outcomeOf(result)) else readLine(readFields(before, read, skip))

    fun readFailed(o: Outcome, w: Words = Words.English): String = w.t("recent_read_failed", "Sync failed: %1\$s", why(o, w))

    /** A settings write's fields: each setting's id with its raw value; how it reads comes from [Words] when shown. */
    fun settingFields(values: Map<String, Any>): Map<String, EventField> = values.entries.associate { (k, v) ->
        k to (EventField.of(v) ?: EventField(v.toString()))
    }

    /**
     * A settings write: "Light duration: Long, Step goal: 8,000 steps"; a failure names the settings and the reason.
     * [forLog]: a setting of the body profile by its name only ([BodyValues]).
     */
    fun settingsLine(fields: Map<String, EventField>, outcome: Outcome, delivered: String?, w: Words = Words.English, forLog: Boolean = false): String = when (outcome.status) {
        OutcomeStatus.FAILED -> {
            val titles = fields.keys.joinToString(", ") { w.settingTitle(it) }
            // One setting: its own "key: " prefix says nothing the title does not.
            val why = why(outcome, w).let { r -> fields.keys.singleOrNull()?.let { k -> r.removePrefix("${w.settingTitle(k)}: ").removePrefix("$k: ") } ?: r }
            w.t("recent_not_set", "%1\$s not set: %2\$s", titles, why)
        }
        else -> faceFields(fields).entries.joinToString(", ") { (k, f) ->
            if (forLog && BodyValues.isBody(k)) w.settingTitle(k) else "${w.settingTitle(k)}: ${faceValue(k, f.value, fields, w)}" } +
            if (delivered == LATER) ", " + w.t("recent_at_next_connection", "at the next connection") else ""
    }

    /** The Custom face and its item in one write are said as one: the face with what it shows. */
    private fun faceFields(fields: Map<String, EventField>): Map<String, EventField> =
        if (fields[FaceNames.FACE]?.value?.toString() == FaceNames.CUSTOM && FaceNames.ITEM in fields) fields - FaceNames.ITEM else fields

    /** A setting's value; the Custom face with the item written with it: "Custom (Heart rate)" ([FaceNames]). */
    private fun faceValue(key: String, value: Any, fields: Map<String, EventField>, w: Words): String {
        val said = w.settingValue(key, value)
        if (key != FaceNames.FACE) return said
        val item = fields[FaceNames.ITEM]?.value ?: return said
        if (value.toString() != FaceNames.CUSTOM) return said
        return w.t("recent_face_with_items", "%1\$s (%2\$s)", said, w.settingValue(FaceNames.ITEM, item))
    }

    fun settings(values: Map<String, Any>, result: PluginResult<*>, w: Words = Words.English): String =
        settingsLine(settingFields(values), outcomeOf(result), deliveredOf(result), w)

    /** Any other job ([what] in words, e.g. "notification"): done, waiting, skipped or failed with the reason. */
    fun jobLine(what: String, outcome: Outcome, delivered: String?, w: Words = Words.English): String {
        val name = what.replaceFirstChar { it.uppercase() }
        return when (outcome.status) {
            OutcomeStatus.FAILED -> w.t("recent_job_failed", "%1\$s failed: %2\$s", name, why(outcome, w))
            OutcomeStatus.SKIPPED -> w.t("recent_job_skipped", "%1\$s skipped: %2\$s", name, if (outcome.why.isNullOrBlank()) w.t("recent_job_skipped_rule", "the conditions were not met") else why(outcome, w))
            else -> if (outcome.why == StepReasons.SENT_UNKNOWN) "$name: ${why(outcome, w)}"
                else if (delivered == LATER) w.t("recent_job_waits", "%1\$s: waiting for the watch", name) else w.t("recent_job_done", "%1\$s: done", name)
        }
    }

    fun job(what: String, result: PluginResult<*>, w: Words = Words.English): String = jobLine(what, outcomeOf(result), deliveredOf(result), w)

    /** A result as an event outcome: the reason code and the plugin's own message, if it has one ([failure]). */
    fun outcomeOf(result: PluginResult<*>): Outcome = when (result) {
        is PluginResult.Ok -> Outcome(OutcomeStatus.OK)
        is PluginResult.Failed -> Outcome(OutcomeStatus.FAILED, result.reason.name, failure(result))
    }

    /** NOW or AT_NEXT_CONNECTION for a write that went through; null for a failure or another value. */
    fun deliveredOf(result: PluginResult<*>): String? = ((result as? PluginResult.Ok)?.value as? Delivered)?.name

    const val DELIVERED = "delivered"
    private val LATER = Delivered.AT_NEXT_CONNECTION.name

    /** A failure's own message to keep; null for none or an exception name (then the reason code says it, [why]). */
    fun failure(r: PluginResult.Failed): String? = r.message.trim().takeUnless { it.isEmpty() || EXCEPTION.matches(it) }

    /**
     * Why [o] failed, in words: its message with setting keys as titles and each reason in this language (a catalog
     * reason, a [StepReasons] text), else the words of its reason code, else "an error in the app". An exception's
     * class name says nothing to a person: the code's words then.
     */
    fun why(o: Outcome, w: Words = Words.English): String {
        o.why?.trim()?.takeIf { it.isNotEmpty() && !EXCEPTION.matches(it) }?.let { m ->
            // "vo2max: the write failed": a key in front of its reason, also a one-word key; then any snake_case key left.
            // Only settings' keys: "scene.movie_night" in a plugin's text is an id and stays as it is.
            val named = NAMED.replace(m) { if (known(it.groupValues[2])) it.groupValues[1] + w.settingTitle(it.groupValues[2]) + ":" else it.value }
            return reword(KEY.replace(named) { if (known(it.value)) w.settingTitle(it.value) else it.value }, w)
        }
        return when (o.code?.let { c -> FailReason.entries.firstOrNull { it.name == c } }) {
            FailReason.TIMEOUT -> w.t("recent_reason_timeout", "the watch did not answer in time")
            FailReason.NOT_CONNECTED -> w.t("recent_reason_not_connected", "the watch is not connected")
            FailReason.BUSY -> w.t("recent_reason_busy", "the watch was busy")
            FailReason.STOPPED -> w.t("recent_reason_stopped", "the plugin stopped")
            else -> w.t("recent_reason_error", "an error in the app")
        }
    }

    /** A setting's key: the catalog's or the watch registry's. */
    private fun known(key: String) = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(key) != null ||
        io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.find(key) != null

    /**
     * Each "; " part of [text] in [w]'s words: the whole part, else what follows its "Title: " (the setting it is
     * about stays in front); a part that is none of the known reasons stays as it is.
     */
    private fun reword(text: String, w: Words): String = text.split("; ").joinToString("; ") { part ->
        one(part, w) ?: part.indexOf(": ").takeIf { it > 0 }?.let { i -> one(part.substring(i + 2), w)?.let { part.substring(0, i + 2) + it } } ?: w.reason(part)
    }

    private fun one(text: String, w: Words): String? = StepReasons.words(text, w) ?: w.reason(text).takeIf { it != text }

    /** At most [max] characters, cut after a whole word with "…". */
    fun fit(text: String, max: Int): String {
        if (text.length <= max) return text
        val room = text.take(max - 1)
        val space = room.lastIndexOf(' ')
        return (if (space > max / 2) room.take(space) else room).trimEnd(' ', ',', ';', ':') + "…"
    }

    /** "6 h 28", "45 min". */
    fun minutes(m: Int, w: Words = Words.English): String =
        if (m >= 60) w.t("recent_hours_minutes", "%1\$d h %2\$s", m / 60, "%02d".format(m % 60)) else w.t("recent_minutes", "%1\$d min", m)

    private fun num(v: Any?): Number? = v as? Number

    /** Kept values come back from JSON as doubles: 6420.0 is the 6420 just read. */
    private fun same(a: Any?, b: Any?): Boolean = if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b

    private val NAMED = Regex("""(^|;\s*)([a-z][a-z0-9_]*):""")
    private val KEY = Regex("""\b[a-z][a-z0-9]*(_[a-z0-9]+)+\b""")
    private val EXCEPTION = Regex("""[A-Z][A-Za-z0-9]*(Exception|Error)""")
}
