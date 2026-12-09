package io.github.excusemi.pulsesquared.plugin.jsruntime

/**
 * ES module imports between the files of one plugin: `import { x } from './lib/util.js'`. A name resolves only to a
 * `.js` file of the plugin itself, relative to the importing file; a plugin in a pack also reaches the pack's shared
 * `lib/` as `../lib/<file>.js` (stored with the plugin under [PACK_PREFIX]). Nothing outside: no `..` past the
 * plugin's folder, no absolute path, no URL, no package name (node_modules), no network.
 */
object JsModules {
    /** Where a pack's shared files are kept in each of its plugins' files: `_pack/pack.yaml`, `_pack/lib/<file>.js`. */
    const val PACK_PREFIX = "_pack/"
    const val PACK_LIB = PACK_PREFIX + "lib/"

    /** Whether [code] is an ES module (an `import` or `export` statement at the start of a line). */
    private val MODULE = Regex("""(?m)^\s*(import\s*[\w{*'"]|export\s)""")
    fun isModule(code: String): Boolean = MODULE.containsMatchIn(code)

    sealed interface Resolved {
        data class File(val path: String) : Resolved
        data class Refused(val reason: String) : Resolved
    }

    /** [name] imported from file [base] (a path in the plugin's [files]): the file it is, or why it is refused. */
    fun resolve(base: String, name: String, files: Set<String>): Resolved {
        if (!name.startsWith("./") && !name.startsWith("../")) {
            return Resolved.Refused("import '$name': only the plugin's own files, as './file.js' or '../lib/file.js'")
        }
        if (!name.endsWith(".js")) return Resolved.Refused("import '$name': name the .js file")
        val parts = base.split('/').dropLast(1).toMutableList()
        var above = 0
        for (seg in name.split('/')) {
            when (seg) {
                "." -> {}
                ".." -> if (parts.isEmpty()) above++ else parts.removeAt(parts.size - 1)
                "" -> return Resolved.Refused("import '$name': not a file path")
                else -> {
                    if (above > 0 && parts.isEmpty() && seg != "lib") return outside(name)
                    parts += seg
                }
            }
        }
        val joined = parts.joinToString("/")
        val path = when {
            above == 0 -> joined
            // One level above the plugin's folder is its pack: only the pack's shared lib/ is there.
            above == 1 && !base.startsWith(PACK_PREFIX) && joined.startsWith("lib/") -> PACK_PREFIX + joined
            else -> return outside(name)
        }
        // From the pack's lib the plugin's own files are out of reach (and the other way round only through ../lib/).
        if (base.startsWith(PACK_PREFIX) && !path.startsWith(PACK_LIB)) return outside(name)
        if (!base.startsWith(PACK_PREFIX) && above == 0 && path.startsWith(PACK_PREFIX)) return outside(name)
        if (!PluginTree.safePath(path)) return Resolved.Refused("import '$name': a file name of letters, digits, . _ - only")
        if (path !in files) return Resolved.Refused("import '$name': no such file in the plugin")
        return Resolved.File(path)
    }

    private fun outside(name: String) = Resolved.Refused("import '$name': outside the plugin's folder")

    /** The `.js` files of [files]: what may be imported. */
    fun modules(files: Map<String, String>): Map<String, String> = files.filterKeys { it.endsWith(".js") }
}
