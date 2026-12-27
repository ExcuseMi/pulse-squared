package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routine.model.ValueType

/**
 * A step's texts with the values of its trigger: `{id}` placeholders of the trigger's declared values. Formatted by
 * type without words: a TIME (epoch ms) as a clock time, a DISTANCE (metres) as km, the others as they are. A value
 * the fire did not carry is left out with its separator. Pure.
 */
object RoutineText {
    private val NAME = Regex("""\{([a-z0-9_]{1,40})\}""")

    /** Whether [text] has any {name}. */
    fun names(text: String): Boolean = NAME.containsMatchIn(text)

    /** How values are shown: a clock time of epoch ms, and a distance of metres. */
    interface Format {
        fun time(ms: Long): String
        fun distance(metres: Double): String
        fun number(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(v)
    }

    /**
     * [text] with [values]. [keep]: placeholders the step fills itself when it runs (a message's {near} and {distance},
     * a web body's {text}): left as they are unless the fire carried a value (always, for the web body's {text}).
     */
    fun fill(text: String, values: Map<String, String>, specs: List<ValueSpec>, f: Format, keep: Set<String> = emptySet(), keepAlways: Set<String> = emptySet()): String {
        if ('{' !in text) return text
        val types = specs.associate { it.id to it.type }
        val filled = NAME.replace(text) { m ->
            val id = m.groupValues[1]
            if (id in keepAlways) return@replace m.value
            if (id in keep && values[id] == null) return@replace m.value
            val raw = values[id] ?: return@replace if (id in types || id in APP_VALUES || types.isEmpty()) GONE.toString() else m.value
            format(raw, types[id] ?: ValueType.TEXT, f)
        }
        return tidy(filled)
    }

    /** [v] in [locale]'s number format: grouped, at most one decimal. */
    fun number(v: Double, locale: java.util.Locale): String =
        java.text.NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(v)

    fun format(raw: String, type: ValueType, f: Format): String = when (type) {
        ValueType.TIME -> raw.toLongOrNull()?.let(f::time) ?: raw
        ValueType.DISTANCE -> raw.toDoubleOrNull()?.let(f::distance) ?: raw
        ValueType.NUMBER -> raw.toDoubleOrNull()?.let(f::number) ?: raw
        ValueType.DURATION, ValueType.TEXT -> raw
    }

    /** The placeholders of [text] that are not among [specs] (the editor flags them). [app]: a step that fills {near} and {distance} itself. */
    fun unknown(text: String, specs: List<ValueSpec>, app: Boolean = true): List<String> =
        NAME.findAll(text).map { it.groupValues[1] }.filter { id -> specs.none { it.id == id } && !(app && id in APP_VALUES) }.distinct().toList()

    /** Values "Send a message" fills itself when it runs; no other step has them. */
    val APP_VALUES = setOf("near", "distance")

    /** A web body's own placeholder: `{text}` is the message the web link puts in ([io.github.excusemi.pulsesquared.messages.WebSend.TEXT]). */
    val BODY_KEEP = setOf("text")

    private const val GONE = '\u0000'
    private const val SEPS = ",;:|-\u00b7"

    /** Drops each missing value with the separator before it (after it, at the start) and the spaces around it. */
    private fun tidy(s: String): String {
        if (GONE !in s) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != GONE) { sb.append(c); i++; continue }
            var j = sb.length
            while (j > 0 && sb[j - 1] == ' ') j--
            if (j > 0 && sb[j - 1] in SEPS) { j--; while (j > 0 && sb[j - 1] == ' ') j-- }
            sb.setLength(j)
            i++
            if (j == 0) {
                while (i < s.length && s[i] == ' ') i++
                if (i < s.length && s[i] in SEPS) i++
                while (i < s.length && s[i] == ' ') i++
            }
        }
        return sb.toString().replace(Regex(" {2,}"), " ").trim()
    }
}
