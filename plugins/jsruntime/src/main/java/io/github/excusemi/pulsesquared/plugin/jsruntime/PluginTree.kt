package io.github.excusemi.pulsesquared.plugin.jsruntime

import it.krzeminski.snakeyaml.engine.kmp.nodes.ScalarNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.SequenceNode
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** `pack.yaml`: plugins that are installed, updated and removed together. [plugins] empty: every plugin folder in it. */
data class PackManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String = "",
    val description: String = "",
    val plugins: List<String> = emptyList(),
    /** Values shared by its plugins (those that list them under `uses`), set on their pages. */
    val variables: List<SettingField> = emptyList(),
)

/** Reads and checks `pack.yaml` like [ManifestParser] does a plugin's manifest: known fields only, file, line and field in each error. */
object PackParser {
    const val FILE = "pack.yaml"
    val FIELDS = setOf("id", "name", "version", "author", "description", "plugins", "variables")

    fun parse(text: String, file: String = FILE): Pair<PackManifest?, List<ManifestError>> {
        val (root, bad) = ManifestParser.mapping(text, file)
        if (root == null) return null to listOfNotNull(bad)
        val errors = mutableListOf<ManifestError>()
        fun line(n: it.krzeminski.snakeyaml.engine.kmp.nodes.Node?) = n?.startMark?.line?.plus(1)
        val map = ManifestParser.entries(root)
        map.forEach { (k, v) -> if (k !in FIELDS) errors += ManifestError(file, line(v.first), k, "unknown field (known: ${FIELDS.sorted().joinToString()})") }
        fun text(key: String, required: Boolean): String? {
            val node = map[key]?.second ?: run { if (required) errors += ManifestError(file, line(root), key, "missing"); return null }
            if (node !is ScalarNode || node.value.isBlank()) { errors += ManifestError(file, line(node), key, "a text"); return null }
            return node.value.trim()
        }
        val id = text("id", true)?.also { if (!Manifest.validId(it)) errors += ManifestError(file, line(map["id"]?.second), "id", "lower case letters, digits and _ (at most 40, no __)") }
        val name = text("name", true)
        val version = text("version", true)
        val plugins = map["plugins"]?.second?.let { n ->
            if (n !is SequenceNode) { errors += ManifestError(file, line(n), "plugins", "a list of the plugin folders in the pack"); emptyList() }
            else n.value.mapNotNull { (it as? ScalarNode)?.value?.trim() ?: run { errors += ManifestError(file, line(it), "plugins", "a folder name"); null } }
        }.orEmpty()
        val variables = SettingFieldsParser.parse(map["variables"]?.second, file, "variables", errors)
        if (errors.isNotEmpty() || id == null || name == null || version == null) return null to errors
        return PackManifest(id, name, version, text("author", false).orEmpty(), text("description", false).orEmpty(), plugins, variables) to emptyList()
    }
}

/** A plugin found in a tree of files (a repository's zip): [folder] its path in that tree ("" the root). */
data class FoundPlugin(val id: String, val manifest: Manifest, val files: PluginFiles, val folder: String, val pack: PackManifest?, val packFolder: String? = null)

data class TreeScan(val plugins: List<FoundPlugin>, val errors: List<ManifestError>)

/**
 * The layout of plugins, the same in every repository: a folder is a plugin when it holds
 * `manifest.yaml`; a folder with `pack.yaml` groups the plugin folders right under it (a pack); a bare
 * `manifest.yaml` with its code at the root is one plugin. Nested folders above them are tolerated. A plugin in a pack
 * has the id `<pack id>__<plugin id>` ([fullId]).
 */
object PluginTree {
    const val MAX_FILES = 40

    /**
     * A plugin's files at most, as stored ([UserPluginStore.encodedSize]; kept in parts of a storage value, so not
     * bound by one value's 64K characters).
     */
    const val MAX_PLUGIN_BYTES = 512 * 1024

    /** A folder of imported zips (older versions kept them there): never read as plugins. */
    const val IMPORTED = "imported"
    val TEXT_EXTENSIONS = setOf("js", "json", "yaml", "yml", "md", "txt")
    private val SEGMENT = Regex("[A-Za-z0-9._-]{1,80}")

    fun fullId(pack: String?, id: String): String = if (pack == null) id else "${pack}__$id"

    /** Where file [name] of the plugin in folder [dir] lives in the folder: a pack's shared file ([JsModules.PACK_PREFIX]) in the pack's folder. */
    fun folderPath(dir: String, name: String): String = when {
        name.startsWith(JsModules.PACK_PREFIX) -> listOf(dirOf(dir), name.removePrefix(JsModules.PACK_PREFIX)).filter { it.isNotEmpty() }.joinToString("/")
        dir.isEmpty() -> name
        else -> "$dir/$name"
    }

    /** Paths that are never part of a plugin: hidden files, macOS leftovers, the imported zips, the app's own root files. */
    fun ignored(path: String): Boolean {
        val parts = path.split('/')
        return parts.any { it.startsWith(".") || it == "__MACOSX" } || parts.first() == IMPORTED || (parts.size == 1 && path in PluginDocs.FILES)
    }

    /** Whether [path] is a relative path of plain segments (no `..`, no absolute path, no odd characters). */
    fun safePath(path: String): Boolean = path.isNotEmpty() && path.split('/').all { SEGMENT.matches(it) && it != "." && it != ".." }

    private fun dirOf(path: String) = path.substringBeforeLast('/', "")
    private fun under(path: String, dir: String) = dir.isEmpty() || path.startsWith("$dir/")
    private fun rel(path: String, dir: String) = if (dir.isEmpty()) path else path.removePrefix("$dir/")

    private fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("﻿")
    } catch (_: CharacterCodingException) { null }

    /** The plugins in [tree] (path to bytes); [label] goes before every path in an error ("my-pack.zip/"). */
    fun scan(tree: Map<String, ByteArray>, label: String = ""): TreeScan {
        val errors = mutableListOf<ManifestError>()
        val paths = tree.keys.filter { !ignored(it) && !it.endsWith(".zip", ignoreCase = true) }
        val pluginDirs = paths.filter { it.substringAfterLast('/') == Manifest.FILE }.map(::dirOf).sorted()
        val packDirs = paths.filter { it.substringAfterLast('/') == PackParser.FILE }.map(::dirOf).toSet()
        val found = mutableListOf<FoundPlugin>()
        val packs = packDirs.associateWith { dir ->
            val file = label + (if (dir.isEmpty()) "" else "$dir/") + PackParser.FILE
            val text = utf8(tree.getValue(if (dir.isEmpty()) PackParser.FILE else "$dir/${PackParser.FILE}"))
            if (text == null) { errors += ManifestError(file, null, null, "not UTF-8 text"); null }
            else PackParser.parse(text, file).let { (p, e) -> errors += e; p }
        }
        for (dir in pluginDirs) {
            val manifestFile = label + (if (dir.isEmpty()) "" else "$dir/") + Manifest.FILE
            if (pluginDirs.any { it != dir && under(dir, it) }) { errors += ManifestError(manifestFile, null, null, "a plugin inside another plugin's folder"); continue }
            val packDir = dirOf(dir).takeIf { dir.isNotEmpty() && it in packDirs }
            if (packDir != null && packs[packDir] == null) continue // its pack.yaml has errors, named already
            val pack = packDir?.let { packs[it] }
            if (pack != null && pack.plugins.isNotEmpty() && dir.substringAfterLast('/') !in pack.plugins) {
                errors += ManifestError(manifestFile, null, null, "not in the plugins of ${PackParser.FILE}"); continue
            }
            val own = paths.filter { under(it, dir) && pluginDirs.none { other -> other != dir && under(it, other) } && (packDir == null || it != "$packDir/${PackParser.FILE}") }
            // The pack's shared lib/ comes along with each of its plugins, imported as ../lib/<file>.js ([JsModules]).
            // So is pack.yaml (its variables), as _pack/pack.yaml.
            val packLib = packDir?.let { pd -> paths.filter { under(it, pd) && (rel(it, pd).startsWith("lib/") || rel(it, pd) == PackParser.FILE) && pluginDirs.none { d -> under(it, d) } } }.orEmpty()
            val bad = mutableListOf<ManifestError>()
            val files = linkedMapOf<String, String>()
            for (p in own.sorted() + packLib.sorted()) {
                val fromPack = p in packLib
                val name = if (fromPack) JsModules.PACK_PREFIX + rel(p, packDir!!) else rel(p, dir)
                val shown = label + p
                when {
                    !fromPack && name.startsWith(JsModules.PACK_PREFIX) -> bad += ManifestError(shown, null, null, "${JsModules.PACK_PREFIX} is kept for the pack's shared files: rename the folder")
                    !safePath(name) -> bad += ManifestError(shown, null, null, "a file name of letters, digits, . _ - only")
                    name.substringAfterLast('.', "").lowercase() !in TEXT_EXTENSIONS -> bad += ManifestError(shown, null, null, "not a plugin file (${TEXT_EXTENSIONS.sorted().joinToString()})")
                    else -> utf8(tree.getValue(p))?.let { files[name] = it } ?: run { bad += ManifestError(shown, null, null, "not UTF-8 text") }
                }
            }
            if (files.size > MAX_FILES) bad += ManifestError(manifestFile, null, null, "more than $MAX_FILES files")
            val size = UserPluginStore.encodedSize(files)
            if (size > MAX_PLUGIN_BYTES) bad += ManifestError(manifestFile, null, null, "too big: ${size / 1024} KB, at most ${MAX_PLUGIN_BYTES / 1024} KB")
            val m = when (val r = ManifestParser.parse(files[Manifest.FILE].orEmpty(), manifestFile)) {
                is ManifestResult.Invalid -> { bad += r.errors; null }
                is ManifestResult.Ok -> r.manifest
            }
            if (m != null && files[m.main] == null) bad += ManifestError(label + (if (dir.isEmpty()) "" else "$dir/") + m.main, null, null, "missing (manifest.yaml main)")
            val id = m?.let { fullId(pack?.id, it.id) }
            if (id != null && id.length > 40) bad += ManifestError(manifestFile, null, "id", "$id: the pack's id and the plugin's together at most 40 characters")
            if (id != null && found.any { it.id == id }) bad += ManifestError(manifestFile, null, "id", "$id is in this import twice")
            errors += bad
            if (bad.isEmpty() && m != null && id != null) found += FoundPlugin(id, m, PluginFiles(files), dir, pack, packDir)
        }
        return TreeScan(found, errors)
    }
}
