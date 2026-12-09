package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage

/**
 * The Pulse Squared plugins: a public GitHub repository, one folder per plugin, built into the app and on until the
 * person turns it off. It is read without a token. Listing is not installing: a plugin of it is installed only when
 * the person taps Get, and then it starts off ([PluginLibrary.approve]).
 */
object OfficialPlugins {
    val REPO = GitHubRepo("ExcuseMi/pulse-squared-official-plugins")
    const val NAME = "Pulse Squared plugins"

    /** Read about daily, and on opening a list at most this often. */
    const val EVERY_MS = 20 * 3_600_000L
    const val OPEN_MIN_MS = 10 * 60_000L

    fun source(folder: String) = PluginSource(PluginSource.Kind.CHANNEL, channel = NAME, channelUrl = REPO.id, path = folder)

    /** Whether [s] is this repository (also when the person follows it as one of their own). */
    fun isFrom(s: PluginSource?) = s?.kind == PluginSource.Kind.CHANNEL && s.channelUrl == REPO.id
}

/** One plugin the repository offers: its [manifest] and [files] as found in [folder]. */
data class CatalogEntry(val id: String, val manifest: Manifest, val files: PluginFiles, val folder: String) {
    /** Its texts in [language] ("nl"), else English, else as the manifest has them. */
    fun texts(language: String): CatalogTexts {
        val table = JsTexts.table(manifest, files)
        val own = table[language].orEmpty()
        val en = table["en"].orEmpty()
        fun t(key: String): String = own[key] ?: en[key] ?: key
        val description = own[DESCRIPTION_KEY] ?: manifest.description
        return CatalogTexts(
            id = id,
            name = own[NAME_KEY] ?: manifest.name,
            line = firstSentence(description),
            needs = manifest.settings.filter { it.required }.map { t(it.label) },
            sources = manifest.sources.map { t(it.name) },
            conditions = manifest.conditions.map { t(it.name) },
            triggers = manifest.providedTriggers.map { t(it.name) },
            beta = manifest.beta,
        )
    }

    companion object {
        /** The first sentence of [text]: the one line of a list. */
        fun firstSentence(text: String): String {
            val t = text.trim()
            val end = Regex("""[.!?](\s|$)""").find(t)?.range?.first ?: return t
            return t.substring(0, end + 1)
        }
    }
}

/** A catalog plugin as the lists show it, in one language: [needs] the labels of its required settings. */
data class CatalogTexts(
    val id: String,
    val name: String,
    val line: String,
    val needs: List<String> = emptyList(),
    val sources: List<String> = emptyList(),
    val conditions: List<String> = emptyList(),
    val triggers: List<String> = emptyList(),
    /** Still being tried out (manifest `beta: true`): marked "Beta" by its name. */
    val beta: Boolean = false,
)

/**
 * The catalog as the app shows it: [entries] (cached), the ids [installed] (any source), whether the last look
 * failed ([unreachable]: offline or GitHub did not answer; the list says so quietly) and when it was [checked].
 */
data class CatalogState(
    val entries: List<CatalogEntry> = emptyList(),
    val installed: Set<String> = emptySet(),
    val unreachable: Boolean = false,
    val checked: Long? = null,
    val busy: Boolean = false,
    /** The JS runtime runs: Get can install. */
    val ready: Boolean = false,
    /** The person has the official repository on; off, nothing of it is offered. */
    val on: Boolean = true,
) {
    /** The plugins offered that are not installed. */
    val available: List<CatalogEntry> get() = if (!on) emptyList() else entries.filter { it.id !in installed }
}

/** What one look at the repository found. */
sealed interface CatalogRead {
    /** The same commit as the one cached. */
    data object Same : CatalogRead
    data class Fresh(val sha: String, val entries: List<CatalogEntry>) : CatalogRead
    /** Offline, GitHub did not answer or the zip could not be read. */
    data object Failed : CatalogRead
}

/** Reads the repository without a token: its newest commit, and when it is new its zip, each plugin folder an entry. */
class PluginCatalog(private val fetch: GitHubFetch) {
    fun read(lastSha: String?): CatalogRead {
        val r = OfficialPlugins.REPO
        val head = fetch.get("${GitHubSync.API}/repos/${r.repo}/commits/${r.branch}", "application/vnd.github.sha", 256) ?: return CatalogRead.Failed
        if (head.first != 200) return CatalogRead.Failed
        val sha = head.second?.decodeToString()?.trim()?.takeIf { it.matches(Regex("[0-9a-f]{40}")) } ?: return CatalogRead.Failed
        if (sha == lastSha) return CatalogRead.Same
        val zip = fetch.get("${GitHubSync.API}/repos/${r.repo}/zipball/$sha", "application/vnd.github+json", Channels.MAX_ZIP)
        val bytes = zip?.second?.takeIf { zip.first == 200 } ?: return CatalogRead.Failed
        val tree = (ZipTree.read(bytes) as? ZipTree.Result.Ok)?.tree ?: return CatalogRead.Failed
        return CatalogRead.Fresh(sha, entries(tree))
    }

    companion object {
        const val SHA_KEY = "catalog.sha"
        const val FILES_KEY = "catalog.files"
        const val CHECKED_KEY = "catalog.checked"
        const val FAILED_KEY = "catalog.failed"

        private val gson = Gson()

        /** The plugins of a repository's tree: those this app can run (its plugin interface), a bad folder left out. */
        fun entries(tree: Map<String, ByteArray>): List<CatalogEntry> =
            PluginTree.scan(tree).plugins.filter { PluginApi.compatible(it.manifest.spi) }.map { CatalogEntry(it.id, it.manifest, it.files, it.folder) }.sortedBy { it.manifest.name.lowercase() }

        private class Cached(val id: String = "", val folder: String = "", val files: Map<String, String> = emptyMap())

        fun save(storage: PluginStorage?, sha: String, entries: List<CatalogEntry>) {
            storage?.putAll(mapOf(SHA_KEY to sha, FILES_KEY to gson.toJson(entries.map { Cached(it.id, it.folder, it.files.files) })))
        }

        fun load(storage: PluginStorage?): List<CatalogEntry> = runCatching {
            gson.fromJson(storage?.get(FILES_KEY), Array<Cached>::class.java).mapNotNull { c ->
                val m = (ManifestParser.parse(c.files[Manifest.FILE].orEmpty()) as? ManifestResult.Ok)?.manifest ?: return@mapNotNull null
                CatalogEntry(c.id, m, PluginFiles(c.files), c.folder).takeIf { PluginApi.compatible(m.spi) }
            }
        }.getOrNull().orEmpty()
    }
}
