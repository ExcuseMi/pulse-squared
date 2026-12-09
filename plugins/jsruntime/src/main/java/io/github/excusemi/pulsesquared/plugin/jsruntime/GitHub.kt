package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * A public GitHub repository the person keeps plugins in: [repo] "owner/name", [branch] the one followed. It is read
 * without signing in or a token (public repositories only). Its plugins count as a channel's
 * ([PluginSource.Kind.CHANNEL], channel url `github:owner/name`): an update without new permissions installs by itself,
 * a new plugin or one asking more waits for the person's OK. A [trusted] repository (the person's choice) installs new
 * plugins (off) and new permissions without asking, and uninstalls a plugin whose folder left the repository.
 */
data class GitHubRepo(val repo: String, val branch: String = "main", val trusted: Boolean = false) {
    /** The account the repository belongs to (the part before "/"). */
    val owner: String get() = repo.substringBefore('/')
    val id: String get() = PREFIX + repo
    val name: String get() = "GitHub $repo"

    companion object {
        const val PREFIX = "github:"
        private val REPO = Regex("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}")
        private val BRANCH = Regex("[A-Za-z0-9_./-]{1,200}")

        /** "owner/name", also from a pasted https://github.com/owner/name(.git) link; null when it is not one. */
        fun repoOf(text: String): String? = text.trim().removePrefix("https://").removePrefix("github.com/").removeSuffix("/").removeSuffix(".git")
            .takeIf { REPO.matches(it) && ".." !in it }

        fun branchOf(text: String): String? = text.trim().ifEmpty { "main" }.takeIf { BRANCH.matches(it) && ".." !in it }
    }
}

/** A GET to GitHub's public API, without a token, at most [maxBytes]: the status and the body, or null when it failed. */
fun interface GitHubFetch {
    fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>?
}

/** One request, redirects not followed: the status, its Location header and the body (read only for a 200). */
class GitHubHop(val code: Int, val location: String?, val body: ByteArray?)

/**
 * HTTPS to api.github.com, without a token (public repositories). Redirects are followed, up to [MAX_REDIRECTS] (a
 * renamed repository's zip is a 301 to its id, then a 302 to codeload). The small answers (a branch's newest commit)
 * are asked with their ETag: an unchanged one is a 304, which GitHub does not count against the hourly limit.
 */
object GitHubHttp : GitHubFetch {
    const val MAX_REDIRECTS = 5
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    /** Answers kept by url with their ETag, for If-None-Match; only small ones (not a zip). */
    private val etags = java.util.concurrent.ConcurrentHashMap<String, Pair<String, ByteArray>>()
    private const val ETAG_MAX = 64 * 1024

    override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>? = runCatching {
        val cached = etags[url]
        follow(url) { u ->
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", accept)
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "Pulse Squared")
                if (u == url && cached != null) setRequestProperty("If-None-Match", cached.first)
            }
            try {
                val code = c.responseCode
                when {
                    code == 304 && u == url && cached != null -> GitHubHop(200, null, cached.second)
                    code == 200 -> {
                        val body = c.inputStream.use { readAtMost(it, maxBytes) }
                        val tag = c.getHeaderField("ETag")
                        if (u == url && tag != null && body != null && maxBytes <= ETAG_MAX) etags[url] = tag to body
                        GitHubHop(code, null, body)
                    }
                    else -> GitHubHop(code, c.getHeaderField("Location"), null)
                }
            } finally { c.disconnect() }
        }
    }.onFailure { Timber.tag("jsruntime").w("github: ${it.javaClass.simpleName}") }.getOrNull()

    /**
     * Sends [url] through [send] and follows its redirects; (0, null) when a redirect leaves HTTPS, has no Location,
     * or there are more than [MAX_REDIRECTS].
     */
    fun follow(url: String, send: (url: String) -> GitHubHop): Pair<Int, ByteArray?> {
        var u = url
        repeat(MAX_REDIRECTS + 1) {
            val hop = send(u)
            if (hop.code !in REDIRECTS) return hop.code to hop.body
            val next = hop.location?.let { runCatching { URL(URL(u), it) }.getOrNull() }?.takeIf { it.protocol == "https" } ?: return 0 to null
            u = next.toString()
        }
        return 0 to null
    }
}

/** The repositories as stored: [REPOS_KEY] the list. Public repositories only: no sign-in, no token. */
object GitHubSources {
    const val REPOS_KEY = "github.repos"
    private const val SHA_PREFIX = "github.sha."

    private val gson = Gson()
    fun repos(storage: PluginStorage?): List<GitHubRepo> =
        runCatching { gson.fromJson(storage?.get(REPOS_KEY), Array<GitHubRepo>::class.java).toList() }.getOrNull().orEmpty()
    fun setRepos(storage: PluginStorage?, list: List<GitHubRepo>) { storage?.put(REPOS_KEY, gson.toJson(list)) }

    /**
     * [repo] in a storage key: "owner.name" (a key holds only letters, digits, '.', '_' and '-'; an owner has no '.',
     * so the first one splits). The keys below end in it.
     */
    fun keyOf(repo: GitHubRepo): String = repo.repo.replace('/', '.')
    fun shaKey(repo: GitHubRepo): String = SHA_PREFIX + keyOf(repo)
    fun ridKey(repo: GitHubRepo): String = RID_PREFIX + keyOf(repo)
    fun stateKey(repo: GitHubRepo): String = STATE_PREFIX + keyOf(repo)

    /** The commit last taken from [repo]: the same one again is not downloaded. */
    fun sha(storage: PluginStorage?, repo: GitHubRepo): String? = storage?.get(shaKey(repo))
    fun setSha(storage: PluginStorage?, repo: GitHubRepo, sha: String?) { if (sha == null) storage?.delete(shaKey(repo)) else storage?.put(shaKey(repo), sha) }

    /** GitHub's number for [repo] as first seen: a name that later answers with another number is another repository. */
    private const val RID_PREFIX = "github.rid."
    fun repoId(storage: PluginStorage?, repo: GitHubRepo): Long? = storage?.get(ridKey(repo))?.toLongOrNull()
    fun setRepoId(storage: PluginStorage?, repo: GitHubRepo, rid: Long?) { if (rid == null) storage?.delete(ridKey(repo)) else storage?.put(ridKey(repo), rid.toString()) }

    /**
     * GitHub said [old] is now named [name] (the same repository, number [rid]): its entry (branch, trust, commit)
     * and its plugins move to the new name. When the new name is followed too, the old entry merges into it and its
     * commit is forgotten, so the next check reads it again. Null when refused: the new name is followed for a
     * repository with another number.
     */
    fun rename(storage: PluginStorage?, library: PluginLibrary, old: GitHubRepo, name: String, rid: Long?): GitHubRepo? {
        val all = repos(storage)
        val existing = all.firstOrNull { it.repo.equals(name, ignoreCase = true) && it.repo != old.repo }
        val known = existing?.let { repoId(storage, it) }
        if (rid != null && known != null && known != rid) return null
        val moved = GitHubRepo(existing?.repo ?: name, old.branch, old.trusted || existing?.trusted == true)
        setRepos(storage, all.mapNotNull { if (it.repo == old.repo) moved.takeIf { existing == null } else if (it == existing) moved else it })
        setSha(storage, moved, if (existing == null) sha(storage, old) else null)
        setSha(storage, old, null)
        setRepoId(storage, moved, rid ?: known ?: repoId(storage, old))
        setRepoId(storage, old, null)
        setState(storage, old, null)
        library.moveChannel(old.id, moved.id, moved.name)
        return moved
    }

    /**
     * Why [repo] could not be read at its last check and when it is asked again: [GitHubState.retryAt] holds it back
     * between the checks of a sync. None after a check that worked.
     */
    private const val STATE_PREFIX = "github.state."
    fun state(storage: PluginStorage?, repo: GitHubRepo): GitHubState? =
        runCatching { gson.fromJson(storage?.get(stateKey(repo)), GitHubState::class.java) }.getOrNull()?.takeIf { it.failure != null }
    fun setState(storage: PluginStorage?, repo: GitHubRepo, state: GitHubState?) {
        if (state == null) storage?.delete(stateKey(repo)) else storage?.put(stateKey(repo), gson.toJson(state))
    }

    /** The person changed the list: every repository is asked at the next check again. */
    fun clearStates(storage: PluginStorage?, repos: List<GitHubRepo>) = repos.forEach { setState(storage, it, null) }

    /** How long a repository is left alone after [failure]: not found or private a day, too many requests an hour. */
    fun backoffMs(failure: GitHubFailure): Long = when (failure) {
        GitHubFailure.NOT_PUBLIC -> 24 * 3_600_000L
        GitHubFailure.LIMITED -> 3_600_000L
        GitHubFailure.OTHER -> 0L
    }
}

/** Why a repository could not be read. */
enum class GitHubFailure { NOT_PUBLIC, LIMITED, OTHER }

/** A repository's last failed check: what ([failure], [error] as logged) and not asked again before [retryAt] (epoch ms). */
data class GitHubState(val failure: GitHubFailure?, val error: String, val retryAt: Long)

/** What GitHub says a repository is: its name now ([name] "owner/name") and its number [id]. */
data class GitHubIdentity(val name: String, val id: Long?)

/** One repository's check: the commit taken (null when nothing could be read) and what was done. */
data class GitHubCheck(
    val repo: GitHubRepo, val sha: String?, val report: SyncReport, val error: String? = null,
    /** What a trusted repository installed or removed without asking, for the one phone notice of the sync. */
    val trusted: TrustedChanges = TrustedChanges(),
    /** What GitHub said the repository is (asked when a new commit is there); another name: it was renamed, nothing was taken. */
    val identity: GitHubIdentity? = null,
    val counts: GitHubCounts = GitHubCounts(),
    /** Why it failed, for the wait before the next try; null when it worked. */
    val failure: GitHubFailure? = if (error != null) GitHubFailure.OTHER else null,
    /** [error] in English, for the App log. */
    val logError: String? = error,
) {
    /** Renamed on GitHub: the name it has now. */
    val renamedTo: String? get() = identity?.name?.takeIf { !it.equals(repo.repo, ignoreCase = true) }

    /** The check in one line for the app log: the repository, the commit and what was done, or the error. */
    fun logLine(): String = when {
        error != null -> "GitHub ${repo.repo}: ${(logError ?: error).removePrefix("${repo.repo}: ")}"
        renamedTo != null -> "GitHub ${repo.repo}: renamed to $renamedTo"
        else -> "GitHub ${repo.repo} ${sha?.take(7)}: ${counts.installed} installed, ${counts.updated} updated, ${counts.waiting} waiting, ${counts.refused} refused"
    }
}

/** How many plugins a check installed new, updated, left waiting for the OK and refused. */
data class GitHubCounts(val installed: Int = 0, val updated: Int = 0, val waiting: Int = 0, val refused: Int = 0)

/** The plugin names installed ([installed], with the permissions each got new) and removed ([removed]) on trust. */
data class TrustedChanges(val installed: List<Pair<String, List<String>>> = emptyList(), val removed: List<String> = emptyList()) {
    val isEmpty: Boolean get() = installed.isEmpty() && removed.isEmpty()
    operator fun plus(o: TrustedChanges) = TrustedChanges(installed + o.installed, removed + o.removed)
}

/**
 * Takes the plugins of a GitHub repository: the newest commit of its branch; when it is not the one taken last, the
 * repository's zip, every plugin folder in it (a pack, several, one) offered as from a channel.
 */
class GitHubSync(
    private val library: PluginLibrary,
    private val fetch: GitHubFetch,
    private val clock: () -> Long,
    /** Installs a ready update now (the runtime approves it and starts it again). */
    private val install: suspend (String) -> Unit,
    /** Switches a plugin off: a new plugin from a trusted repository is installed, but waits off for the person. */
    private val keepOff: suspend (String) -> Unit = {},
) {
    var words: Words = Words.ENGLISH

    /**
     * [knownId]: GitHub's number for the repository as first seen. With a new commit the repository itself is asked
     * first: renamed, nothing is taken (the caller moves it to its name, [GitHubSources.rename]); another number under
     * this name, nothing is taken from it.
     */
    suspend fun check(r: GitHubRepo, lastSha: String?, knownId: Long? = null): GitHubCheck {
        val at = clock()
        fun fail(key: String, vararg args: Pair<String, Any?>): GitHubCheck {
            val failure = when (key) { "github_not_public" -> GitHubFailure.NOT_PUBLIC; "github_limited" -> GitHubFailure.LIMITED; else -> GitHubFailure.OTHER }
            val shown = words.tr(key, "repo" to r.repo, *args)
            return GitHubCheck(r, null, SyncReport(at, errors = listOf(shown)), shown, failure = failure, logError = Words.ENGLISH.tr(key, "repo" to r.repo, *args))
        }
        val head = fetch.get("$API/repos/${r.repo}/commits/${r.branch}", "application/vnd.github.sha", 256) ?: return fail("github_not_reached")
        when (head.first) {
            200 -> {}
            403, 429 -> return fail("github_limited")
            // A private repository answers as one that is not there: only public ones can be read.
            401, 404 -> return fail("github_not_public", "branch" to r.branch)
            else -> return fail("github_not_reached")
        }
        val sha = head.second?.decodeToString()?.trim()?.takeIf { it.matches(Regex("[0-9a-f]{40}")) } ?: return fail("github_not_reached")
        if (sha == lastSha) return GitHubCheck(r, sha, SyncReport(at))
        val who = identify(r)
        if (who != null) {
            if (knownId != null && who.id != null && who.id != knownId) return fail("github_other_repo")
            if (!who.name.equals(r.repo, ignoreCase = true)) return GitHubCheck(r, null, SyncReport(at), identity = who)
        }
        val zip = fetch.get("$API/repos/${r.repo}/zipball/$sha", "application/vnd.github+json", Channels.MAX_ZIP)
        val bytes = zip?.second ?: return fail("github_zip_not_fetched")
        val tree = when (val z = ZipTree.read(bytes)) {
            is ZipTree.Result.Bad -> return fail("github_unreadable", "reason" to z.reason)
            is ZipTree.Result.Ok -> z.tree
        }
        val scan = PluginTree.scan(tree, "${r.repo}/")
        if (scan.errors.isNotEmpty()) return GitHubCheck(r, null, SyncReport(at, errors = scan.errors.map { it.toString() }), scan.errors.first().toString())
        if (scan.plugins.isEmpty()) return fail("github_no_plugin")
        val lines = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val installed = mutableListOf<Pair<String, List<String>>>()
        val removed = mutableListOf<String>()
        var counts = GitHubCounts()
        for (p in scan.plugins) {
            val source = PluginSource(PluginSource.Kind.CHANNEL, channel = r.name, channelUrl = r.id, path = p.folder)
            val label = "${p.manifest.name} ${p.manifest.version}"
            when (val o = library.offer(p.id, p.files, source, autoInstall = true)) {
                Offer.Ready -> { install(p.id); counts = counts.copy(updated = counts.updated + 1); lines += words.tr("report_installed", "name" to label) }
                // One the person removed comes back only with their OK, also from a trusted repository.
                Offer.Waiting -> if (r.trusted && !library.removedByPerson(p.id)) {
                    val change = library.change(p.id)
                    val more = change?.newPermissions.orEmpty()
                    install(p.id)
                    // Nothing new runs by itself: a new plugin is installed off, the person turns it on on its page.
                    if (change?.isNew == true) keepOff(p.id)
                    counts = if (change?.isNew == true) counts.copy(installed = counts.installed + 1) else counts.copy(updated = counts.updated + 1)
                    installed += p.manifest.name to more
                    lines += if (more.isEmpty()) words.tr("report_trusted_installed", "name" to label)
                    else words.tr("report_trusted_installed_more", "name" to label, "permissions" to more.joinToString())
                } else { counts = counts.copy(waiting = counts.waiting + 1); lines += words.tr("report_waits", "name" to label) }
                is Offer.Refused -> { counts = counts.copy(refused = counts.refused + 1); errors += o.reasons }
                Offer.Same, Offer.StillWaiting, Offer.Declined -> {}
            }
        }
        if (r.trusted) {
            // A plugin that came from this repository and is no longer in it goes, and the person is told. By its id, and
            // by its folder too: a folder that was renamed with its files as they were still holds the plugin.
            // The zip's top folder carries the commit (owner-repo-1234567/), so folders are compared without it.
            val here = scan.plugins.mapTo(HashSet()) { inRepo(it.folder) }
            val ids = scan.plugins.mapTo(HashSet()) { it.id }
            for ((id, name, folder) in library.fromChannel(r.id)) {
                if (folder == null || id in ids || inRepo(folder) in here) continue
                library.offerRemoval(id) ?: continue
                install(id)
                removed += name
                lines += words.tr("report_trusted_removed", "name" to name, "repo" to r.repo)
            }
        }
        return GitHubCheck(r, sha, SyncReport(at, lines, errors), trusted = TrustedChanges(installed, removed), identity = who, counts = counts)
    }

    /** What GitHub says [r] is now (a renamed one answers, through its redirect, with its new name); null when it did not say. */
    private fun identify(r: GitHubRepo): GitHubIdentity? {
        val (code, body) = fetch.get("$API/repos/${r.repo}", "application/vnd.github+json", 512 * 1024) ?: return null

        if (code != 200 || body == null) return null
        val o = runCatching { com.google.gson.JsonParser.parseString(body.decodeToString()).asJsonObject }.getOrNull() ?: return null
        val name = runCatching { o.get("full_name")?.asString }.getOrNull()?.let(GitHubRepo::repoOf) ?: return null
        return GitHubIdentity(name, runCatching { o.get("id")?.asLong }.getOrNull())
    }

    companion object {
        const val API = "https://api.github.com"
        private fun inRepo(folder: String): String = folder.substringAfter('/', "")
    }
}
