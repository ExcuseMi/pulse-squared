package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import io.github.excusemi.pulsesquared.routine.model.ValueSpec

/**
 * A step's text as the person reads it: each `{id}` of a value the trigger gives shown by the value's name
 * ("Start time"), the rest as typed. The text kept and sent stays `{id}`. Pure but for [style].
 */
object ValueTokens {
    /** [text] with [token] in place of [start] to [end]; null when the result would be longer than [max] (never cut). Pure. */
    fun insert(text: String, start: Int, end: Int, token: String, max: Int): String? =
        (text.substring(0, start) + token + text.substring(end)).takeIf { it.length <= max }

    /** [value] put in where [v]'s cursor is; null when it does not fit whole (cut, it left half a "{token"). Pure. */
    fun insert(v: TextFieldValue, value: ValueSpec, max: Int): TextFieldValue? {
        val token = "{${value.id}}"
        return insert(v.text, v.selection.min, v.selection.max, token, max)?.let { TextFieldValue(it, TextRange(v.selection.min + token.length)) }
    }

    /** What the field holds after [new] was typed over [old]: a deletion that touches a value takes the whole value. Pure. */
    fun typed(old: TextFieldValue, new: TextFieldValue, values: List<ValueSpec>, max: Int): TextFieldValue {
        val (text, at) = edit(old.text, new.text, new.selection.end, values)
        return if (text == new.text) new.copy(text = new.text.take(max)) else TextFieldValue(text.take(max), TextRange(at.coerceAtMost(max)))
    }

    private val NAME = Regex("""\{([a-z0-9_]{1,40})\}""")

    /** One token: where `{id}` is in the kept text, and the name shown in its place. */
    data class Token(val range: IntRange, val name: String)

    fun tokens(text: String, values: List<ValueSpec>): List<Token> = NAME.findAll(text).mapNotNull { m ->
        values.firstOrNull { it.id == m.groupValues[1] }?.let { Token(m.range, it.label) }
    }.toList()

    /** The text with each known value by its name, as plain words. */
    fun plain(text: String, values: List<ValueSpec>): String = shown(text, values, null).text.text

    /**
     * The shown text and how offsets map: each token becomes its name with a thin space on each side, set in [style]
     * (null: plain). A cursor in a token goes to its end.
     */
    fun shown(text: String, values: List<ValueSpec>, style: SpanStyle?): TransformedText {
        val tokens = tokens(text, values)
        if (tokens.isEmpty()) return TransformedText(AnnotatedString(text), OffsetMapping.Identity)
        // toShown[i]: where original offset i lands; toKept[j]: where shown offset j comes from.
        val toShown = IntArray(text.length + 1)
        val toKept = ArrayList<Int>()
        val out = buildAnnotatedString {
            var at = 0
            for (t in tokens) {
                while (at < t.range.first) { toShown[at] = length; toKept += at; append(text[at]); at++ }
                val start = length
                val shownName = " " + t.name + " "
                if (style != null) withStyle(style) { append(shownName) } else append(t.name)
                val end = length
                for (i in t.range) toShown[i] = if (i == t.range.first) start else end
                repeat(end - start) { k -> toKept += if (k == 0) t.range.first else t.range.last + 1 }
                at = t.range.last + 1
            }
            while (at < text.length) { toShown[at] = length; toKept += at; append(text[at]); at++ }
            toShown[text.length] = length
            toKept += text.length
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = toShown[offset.coerceIn(0, text.length)]
            override fun transformedToOriginal(offset: Int): Int = toKept[offset.coerceIn(0, toKept.lastIndex)]
        }
        return TransformedText(out, mapping)
    }

    /**
     * A change of the kept text from [old] to [new]: a deletion that touches a token takes the whole token, so a
     * backspace after "Start time" removes it, never only its `}`. Other changes stay as they are. Returns the text
     * and the cursor.
     */
    fun edit(old: String, new: String, cursor: Int, values: List<ValueSpec>): Pair<String, Int> {
        if (new.length >= old.length) return new to cursor
        var p = 0
        while (p < new.length && old[p] == new[p]) p++
        var q = 0
        while (q < new.length - p && old[old.length - 1 - q] == new[new.length - 1 - q]) q++
        var ds = p
        var de = old.length - q
        val inserted = new.substring(p, new.length - q)
        var grew = false
        for (t in tokens(old, values)) {
            if (t.range.first < de && t.range.last + 1 > ds) {
                if (t.range.first < ds) { ds = t.range.first; grew = true }
                if (t.range.last + 1 > de) { de = t.range.last + 1; grew = true }
            }
        }
        if (!grew) return new to cursor
        return (old.substring(0, ds) + inserted + old.substring(de)) to (ds + inserted.length)
    }

    /** How a token looks: in ink, on a quiet fill. */
    @Composable
    fun style(): SpanStyle = SpanStyle(background = MaterialTheme.colorScheme.surfaceContainerHighest, fontWeight = FontWeight.Medium, color = Color.Unspecified)

    /** The text field's view of the kept text: tokens by name. */
    class Transformation(private val values: List<ValueSpec>, private val style: SpanStyle) : VisualTransformation {
        override fun filter(text: AnnotatedString): TransformedText = shown(text.text, values, style)
        override fun equals(other: Any?) = other is Transformation && other.values == values && other.style == style
        override fun hashCode() = values.hashCode() * 31 + style.hashCode()
    }
}
