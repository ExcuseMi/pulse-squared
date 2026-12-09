package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonObject

/** One beat of `watch.rhythm`: [gapMs] after the one before (the first: after the call), a beep or a [buzz]. */
data class Beat(val gapMs: Long, val buzz: Boolean = false)

/**
 * `watch.rhythm(beats)`: a pattern played as notifications, one per beat, through the app's watch queue. The watch has
 * one fixed tone and no command to beep on demand, so a beep is a notification (beep and vibration, as the watch's
 * notification settings say) and a buzz a call notification (the watch's call buzz, no beep). Notifications closer
 * than about 0.7 s get lost on the watch (GBX-H5600 tested), so [MIN_GAP_MS]; the timing is rough (the Bluetooth link
 * and the queue add their own delay). The permission watch.notify for the whole pattern; its limit counts beats
 * ([BEATS_PER_MINUTE], [BEATS_PER_HOUR]), apart from the other actions.
 */
object JsRhythm {
    const val NAME = "watch.rhythm"
    const val MIN_GAP_MS = 700L
    const val MAX_GAP_MS = 10_000L
    const val MAX_BEATS = 30
    const val MAX_TOTAL_MS = 60_000L
    /** Its own limit, in beats (each is one notification): short patterns a few seconds apart fit, as a game needs. */
    const val BEATS_PER_MINUTE = 90
    const val BEATS_PER_HOUR = 1_800

    /** The beats of [a] (`beats`: gaps in ms, or `{gap, buzz}`), else [JsRefused] with the reason. */
    fun parse(a: JsonObject): List<Beat> {
        val list = a.get("beats")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw JsRefused("watch.rhythm(beats): a list of gaps in milliseconds")
        if (list.size() == 0 || list.size() > MAX_BEATS) throw JsRefused("watch.rhythm: 1 to $MAX_BEATS beats")
        val beats = list.mapIndexed { i, e ->
            val (gap, buzz) = when {
                e.isJsonPrimitive && e.asJsonPrimitive.isNumber -> e.asDouble to false
                e.isJsonObject -> (e.asJsonObject.get("gap")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble ?: 0.0) to
                    (e.asJsonObject.get("buzz")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false)
                else -> throw JsRefused("watch.rhythm: beat ${i + 1}: a gap in milliseconds or {gap, buzz}")
            }
            if (gap.isNaN() || gap < 0 || (i > 0 && gap < MIN_GAP_MS) || gap > MAX_GAP_MS) {
                throw JsRefused("watch.rhythm: beat ${i + 1}: a gap of $MIN_GAP_MS to $MAX_GAP_MS ms (the watch loses closer notifications)")
            }
            Beat(gap.toLong(), buzz)
        }
        if (beats.sumOf { it.gapMs } > MAX_TOTAL_MS) throw JsRefused("watch.rhythm: at most ${MAX_TOTAL_MS / 1000} s in all")
        return beats
    }

    fun describe(beats: List<Beat>): String = "rhythm ${beats.size} beats over ${"%.1f".format(java.util.Locale.ROOT, beats.sumOf { it.gapMs } / 1000.0)} s"
}
