package io.github.excusemi.pulsesquared.i18n

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** One language's strings files read as the tests need it: texts (Android escapes undone), plurals, untranslated keys. */
class StringTable(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>, val notTranslated: Set<String>) {
    val keys: Set<String> get() = strings.keys + plurals.keys

    companion object {
        fun read(file: File): StringTable {
            if (!file.exists()) return StringTable(emptyMap(), emptyMap(), emptySet())
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val strings = LinkedHashMap<String, String>()
            val plurals = LinkedHashMap<String, Map<String, String>>()
            val fixed = HashSet<String>()
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                val name = e.getAttribute("name")
                if (e.getAttribute("translatable") == "false") fixed += name
                when (e.tagName) {
                    "string" -> strings[name] = unescape(e.textContent)
                    "plurals" -> {
                        val items = e.getElementsByTagName("item")
                        plurals[name] = (0 until items.length).associate { j -> (items.item(j) as Element).let { it.getAttribute("quantity") to unescape(it.textContent) } }
                    }
                }
            }
            return StringTable(strings, plurals, fixed)
        }

        fun unescape(text: String): String = text.trim().replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n").replace("\\@", "@").replace("\\?", "?")

        /** The app's resources: main, then each build's own (testing: log upload, remote help; github; foss) and the updater's. */
        private val RES = listOf(File("src/main/res"), File("src/testing/res"), File("src/github/res"), File("src/foss/res"), File("src/updater/res"))
        val english: StringTable by lazy { folder("values") }
        val dutch: StringTable by lazy { folder("values-nl") }
        val german: StringTable by lazy { folder("values-de") }

        /** The translations by name: each has every English key. */
        val translations: Map<String, StringTable> get() = mapOf("Dutch" to dutch, "German" to german)

        /** The strings files of [name] of one build, so a build's own folder is not covered by another's. */
        fun perBuild(name: String): Map<String, StringTable> = RES.associate { r -> r.path to folder(name, listOf(r)) }

        /** Every strings*.xml of a resource folder (one file per area: strings.xml, strings_today.xml, ...) as one table. */
        fun folder(name: String, res: List<File> = RES): StringTable = res.flatMap { r -> (File(r, name).listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }
            ?.sortedBy { it.name } ?: emptyList()) }.map { read(it) }
            .fold(StringTable(emptyMap(), emptyMap(), emptySet())) { a, b -> StringTable(a.strings + b.strings, a.plurals + b.plurals, a.notTranslated + b.notTranslated) }

        /** The format arguments of [text]: "%1\$s", "%d", in order of appearance, positional ones sorted. */
        fun placeholders(text: String): List<String> = Regex("""%(\d+\$)?[sdf]""").findAll(text).map { it.value }.sorted().toList()
    }
}
