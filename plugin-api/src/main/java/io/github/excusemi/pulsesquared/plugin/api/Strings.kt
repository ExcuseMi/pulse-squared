package io.github.excusemi.pulsesquared.plugin.api

/**
 * A plugin's own texts, per language tag (BCP 47: "en", "nl", "nl-BE"): tag to key to text. The same shape a script
 * plugin ships as JSON (`{"en": {"greeting": "Welcome home"}, "nl": {...}}`). README "Texts and locale".
 *
 * - Placeholders: `{name}`, filled from the arguments; `{count}` is the count of a plural. A placeholder without an
 *   argument stays as written.
 * - Plurals: the key with a suffix per plural form (`steps.one`, `steps.other`; also `.zero`, `.two`, `.few`,
 *   `.many` where a language has them). `.other` is the fallback form.
 * - Fallback order: each language tag of the locale, then its shorter forms ("nl-BE", then "nl"), then "en". A key
 *   found nowhere gives the key itself: never an exception.
 */
class PluginStrings(table: Map<String, Map<String, String>>, private val tags: List<String>) {
    private val table: Map<String, Map<String, String>> = table.mapKeys { normalize(it.key) }

    constructor(table: Map<String, Map<String, String>>, locale: PluginLocale) : this(table, locale.languageTags)

    /** [key] in the first language that has it, its placeholders filled from [args]; with [count], the plural form. */
    fun t(key: String, args: Map<String, Any?> = emptyMap(), count: Number? = null): String {
        val all = if (count != null && "count" !in args) args + ("count" to count) else args
        for (tag in fallback(tags)) {
            val texts = table[tag] ?: continue
            val text = if (count != null) {
                texts["$key.${Plurals.category(tag, count)}"] ?: texts["$key.other"] ?: texts[key]
            } else texts[key]
            if (text != null) return fill(text, all)
        }
        return key
    }

    companion object {
        /** "nl_be" and "NL-be" as "nl-BE". */
        fun normalize(tag: String): String {
            val parts = tag.trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
            if (parts.isEmpty()) return ""
            return (listOf(parts[0].lowercase()) + parts.drop(1).map { if (it.length == 2) it.uppercase() else it }).joinToString("-")
        }

        /** The tags looked at, in order: each of [tags] with its shorter forms, then "en"; no tag twice. */
        fun fallback(tags: List<String>): List<String> {
            val out = LinkedHashSet<String>()
            for (raw in tags) {
                var t = normalize(raw)
                while (t.isNotEmpty()) {
                    out += t
                    t = t.substringBeforeLast('-', "")
                }
            }
            out += "en"
            return out.toList()
        }

        private val PLACEHOLDER = Regex("""\{([A-Za-z0-9_]+)\}""")

        /** [text] with each `{name}` of [args] filled in; an argument that is not given leaves its placeholder. */
        fun fill(text: String, args: Map<String, Any?>): String =
            PLACEHOLDER.replace(text) { m -> if (args.containsKey(m.groupValues[1])) args[m.groupValues[1]].toString() else m.value }
    }
}

/** Plural forms (CLDR names) for a count. A small table: one/other for most languages, none for those without. */
object Plurals {
    private val NONE = setOf("ja", "zh", "ko", "th", "vi", "id", "ms")
    private val ZERO_IS_ONE = setOf("fr", "pt")

    /** "one" or "other" for [count] in language [tag]. */
    fun category(tag: String, count: Number): String {
        val lang = PluginStrings.normalize(tag).substringBefore('-')
        if (lang in NONE) return "other"
        val d = count.toDouble()
        val whole = d == Math.floor(d)
        return when {
            lang in ZERO_IS_ONE && (d == 0.0 || d == 1.0 || (d > 0 && d < 2)) -> "one"
            whole && d == 1.0 -> "one"
            else -> "other"
        }
    }
}

/**
 * Texts shown in the app's language with their English ([remember]), so a log line made of a shown text is written in
 * English ([english]): the whole text when it was remembered, else every remembered part in it (a text filled into
 * another one). Keeps the last [max]; safe from any thread.
 */
class EnglishEcho(private val max: Int = 256) {
    private val texts = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > max
    }

    fun remember(shown: String, english: String) {
        if (shown == english || shown.isBlank()) return
        synchronized(texts) { texts[shown] = english }
    }

    fun english(text: String): String = synchronized(texts) {
        var out = texts[text] ?: text
        // Parts filled in: the longest first, and none so short it could be part of an English word.
        for ((shown, en) in texts.entries.toList().sortedByDescending { it.key.length }) {
            if (shown.length >= MIN_PART && shown in out) out = out.replace(shown, en)
        }
        out
    }

    private companion object { const val MIN_PART = 4 }
}
