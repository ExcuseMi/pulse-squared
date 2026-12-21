package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.PluginApi

/**
 * The Pulse Squared plugins: a public GitHub repository, one folder per plugin, built into the app and on until the
 * person turns it off. It is read without a token. Listing is not installing: a plugin of it is installed only when
 * the person taps Get, and then it starts off ([PluginLibrary.approve]).
 */
object OfficialPlugins {
    val REPO = GitHubRepo("ExcuseMi/pulse-squared-official-plugins")

    /** The branch the public build reads; the testing build reads [TESTING_BRANCH]. The app passes its own in. */
    const val STABLE_BRANCH = "main"
    const val TESTING_BRANCH = "testing"
    const val NAME = "Pulse Squared plugins"

    /** Read about daily, and on opening a list at most this often. */
    const val EVERY_MS = 20 * 3_600_000L
    const val OPEN_MIN_MS = 10 * 60_000L

    fun source(folder: String) = PluginSource(PluginSource.Kind.CHANNEL, channel = NAME, channelUrl = REPO.id, path = folder)

    /**
     * Whether [s] is this repository (also when the person follows it as one of their own), or the old official
     * channel it replaced ([Channels.OFFICIAL_ID]): a plugin installed from that channel, also one a data import
     * brought back, gets this repository's updates; its update stores this repository as its source. A plugin with no
     * stored source ([PluginSource.Kind.EXAMPLE], the default of a store written before sources were kept, as an older
     * app's data import brings back) counts too: it only meets this repository for an id the repository offers.
     */
    fun isFrom(s: PluginSource?) = s?.kind == PluginSource.Kind.EXAMPLE ||
        s?.kind == PluginSource.Kind.CHANNEL && (s.channelUrl == REPO.id || s.channelUrl == Channels.OFFICIAL_ID)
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
            sources = emptyList(),
            conditions = manifest.routines.conditions.map { t(it.name) },
            triggers = manifest.routines.triggers.map { t(it.name) },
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
    /** Plugins the repository has that this app cannot run (made for another plugin interface) at the last look that worked. */
    val leftOut: Int = 0,
) {
    /** The plugins offered that are not installed. */
    val available: List<CatalogEntry> get() = if (!on) emptyList() else entries.filter { it.id !in installed }
}

/** What one look at the repository found. */
sealed interface CatalogRead {
    /** The same commit as the one cached. */
    data object Same : CatalogRead
    /**
     * A new commit: its plugins, [errors] naming each folder left out (over the size limit, bad files), and
     * [otherInterface] the manifests of plugins made for another plugin interface than this app's ("weather/manifest.yaml").
     */
    data class Fresh(val sha: String, val entries: List<CatalogEntry>, val errors: List<String> = emptyList(), val otherInterface: List<String> = emptyList()) : CatalogRead
    /** Offline, GitHub did not answer or the zip could not be read; [limited]: GitHub's API limit was reached. */
    data class Failed(val limited: Boolean = false) : CatalogRead
}

/**
 * Reads the repository's [branch] without a token: its newest commit, and when it is new its zip, each plugin folder
 * an entry. Through git's refs list and codeload; GitHub's API (and its [limit]) only when those did not answer.
 */
class PluginCatalog(fetch: GitHubFetch, private val branch: String = OfficialPlugins.STABLE_BRANCH, limit: GitHubLimit = GitHubLimit(System::currentTimeMillis)) {
    private val reader = GitHubReader(fetch, limit)

    fun read(lastSha: String?): CatalogRead {
        val repo = OfficialPlugins.REPO.repo
        val sha = when (val head = reader.head(repo, branch)) {
            is GitHubReader.Head.Found -> head.sha
            GitHubReader.Head.Limited -> return CatalogRead.Failed(limited = true)
            else -> return CatalogRead.Failed()
        }
        if (sha == lastSha) return CatalogRead.Same
        val bytes = when (val zip = reader.zip(repo, sha)) {
            is GitHubReader.Zip.Ok -> zip.bytes
            GitHubReader.Zip.Limited -> return CatalogRead.Failed(limited = true)
            GitHubReader.Zip.Failed, GitHubReader.Zip.TooBig -> return CatalogRead.Failed()
        }
        val tree = (ZipTree.read(bytes) as? ZipTree.Result.Ok)?.tree ?: return CatalogRead.Failed()
        val scan = PluginTree.scan(tree)
        // A manifest for another plugin interface is refused by its spi line: one per plugin folder.
        val other = scan.errors.filter { it.field == "spi" }.map { it.file }.distinct()
        return CatalogRead.Fresh(sha, entries(scan), scan.errors.map { it.toString() }, other)
    }

    companion object {
        /** The cached list in a host without files (JVM tests): the app keeps it as its own file ([PluginStoreFiles.catalogFile]). */
        const val CACHE_KEY = "catalog.cache"
        const val CHECKED_KEY = "catalog.checked"
        const val FAILED_KEY = "catalog.failed"
        /** When a failed look is tried again (epoch ms); none after a look that worked. */
        const val RETRY_KEY = "catalog.retry"
        /** The plugin interface of the app at the last look that worked: another one (an app update) makes a look due at once. */
        const val SPI_KEY = "catalog.spi"
        /** The app's version at the last look that worked: another one (any app update) makes a look due at once. */
        const val APP_KEY = "catalog.app"
        /** How many plugins the last look that worked left out for another plugin interface ([CatalogState.leftOut]). */
        const val LEFT_OUT_KEY = "catalog.leftout"

        private val gson = Gson()

        /** The plugins of a repository's tree: those this app can run (its plugin interface), a bad folder left out. */
        fun entries(tree: Map<String, ByteArray>): List<CatalogEntry> = entries(PluginTree.scan(tree))

        private fun entries(scan: TreeScan): List<CatalogEntry> =
            scan.plugins.filter { PluginApi.compatible(it.manifest.spi) }.map { CatalogEntry(it.id, it.manifest, it.files, it.folder) }.sortedBy { it.manifest.name.lowercase() }

        private class Cached(val id: String = "", val folder: String = "", val files: Map<String, String> = emptyMap())

        /** The cached list: the branch and commit it is of and its plugins' files (well over a setting's 64K characters). */
        private class Cache(val sha: String = "", val plugins: List<Cached> = emptyList(), val branch: String = "")

        /** Keeps [entries] of commit [sha] on [branch] in [file]; false (and the old cache gone) when it could not be written. */
        fun save(file: StoreFile?, branch: String, sha: String, entries: List<CatalogEntry>): Boolean = file != null && runCatching {
            file.write(gson.toJson(Cache(sha, entries.map { Cached(it.id, it.folder, it.files.files) }, branch)))
        }.onFailure { runCatching { file.write(null) } }.isSuccess

        /** The cached list, only when it is of [branch]: another branch's is read again. */
        private fun cache(file: StoreFile?, branch: String): Cache? =
            runCatching { gson.fromJson(file?.read(), Cache::class.java) }.getOrNull()?.takeIf { it.branch == branch }

        /** The commit of the cached list: the next look downloads only when the repository has a newer one. */
        fun cachedSha(file: StoreFile?, branch: String): String? = cache(file, branch)?.sha?.takeIf { it.isNotEmpty() }

        fun load(file: StoreFile?, branch: String): List<CatalogEntry> = runCatching {
            cache(file, branch)!!.plugins.mapNotNull { c ->
                val m = (ManifestParser.parse(c.files[Manifest.FILE].orEmpty()) as? ManifestResult.Ok)?.manifest ?: return@mapNotNull null
                CatalogEntry(c.id, m, PluginFiles(c.files), c.folder).takeIf { PluginApi.compatible(m.spi) }
            }
        }.getOrNull().orEmpty()
    }
}
