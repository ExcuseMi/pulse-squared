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

/** A GET to GitHub without a token, at most [maxBytes]: the status and the body, or null when it failed. */
fun interface GitHubFetch {
    fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>?

    /** [get] with, on a refusal (403, 429), when GitHub says its limit ends (epoch ms; null when it did not say). */
    fun answer(url: String, accept: String, maxBytes: Int): GitHubAnswer? = get(url, accept, maxBytes)?.let { GitHubAnswer(it.first, it.second) }
}

/** What GitHub answered: [code], [body] (a 200's) and [resetAt], when a refusal names the end of the limit. */
class GitHubAnswer(val code: Int, val body: ByteArray?, val resetAt: Long? = null)

/** One request, redirects not followed: the status, its Location header and the body (read only for a 200). */
class GitHubHop(val code: Int, val location: String?, val body: ByteArray?, val resetAt: Long? = null)

/**
 * HTTPS to GitHub (api.github.com, and github.com's refs and codeload for [GitHubReader]), without a token (public repositories). Redirects are followed, up to [MAX_REDIRECTS] (a
 * renamed repository's zip is a 301 to its id, then a 302 to codeload). The small answers (a branch's newest commit)
 * are asked with their ETag: an unchanged one is a 304, which GitHub does not count against the hourly limit.
 */
object GitHubHttp : GitHubFetch {
    const val MAX_REDIRECTS = 5
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    /** Answers kept by url with their ETag, for If-None-Match; only small ones (not a zip). */
    private val etags = java.util.concurrent.ConcurrentHashMap<String, Pair<String, ByteArray>>()
    private const val ETAG_MAX = 64 * 1024

    override fun get(url: String, accept: String, maxBytes: Int): Pair<Int, ByteArray?>? = answer(url, accept, maxBytes)?.let { it.code to it.body }

    override fun answer(url: String, accept: String, maxBytes: Int): GitHubAnswer? = runCatching {
        val cached = etags[url]
        followHop(url) { u ->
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
                    code == 403 || code == 429 -> GitHubHop(code, null, null, resetAt(c.getHeaderField("X-RateLimit-Reset"), c.getHeaderField("Retry-After"), System.currentTimeMillis()))
                    else -> GitHubHop(code, c.getHeaderField("Location"), null)
                }
            } finally { c.disconnect() }
        }.let { GitHubAnswer(it.code, it.body, it.resetAt) }
    }.onFailure { Timber.tag("jsruntime").w("github: ${it.javaClass.simpleName}") }.getOrNull()

    /**
     * Sends [url] through [send] and follows its redirects; (0, null) when a redirect leaves HTTPS, has no Location,
     * or there are more than [MAX_REDIRECTS].
     */
    fun follow(url: String, send: (url: String) -> GitHubHop): Pair<Int, ByteArray?> = followHop(url, send).let { it.code to it.body }

    /** [follow], the last answer whole. */
    fun followHop(url: String, send: (url: String) -> GitHubHop): GitHubHop {
        var u = url
        repeat(MAX_REDIRECTS + 1) {
            val hop = send(u)
            if (hop.code !in REDIRECTS) return hop
            val next = hop.location?.let { runCatching { URL(URL(u), it) }.getOrNull() }?.takeIf { it.protocol == "https" } ?: return GitHubHop(0, null, null)
            u = next.toString()
        }
        return GitHubHop(0, null, null)
    }

    /** When a refusal's limit ends (epoch ms): X-RateLimit-Reset (epoch seconds), else Retry-After (seconds); null when neither says. */
    fun resetAt(reset: String?, retryAfter: String?, now: Long): Long? =
        reset?.trim()?.toLongOrNull()?.times(1000) ?: retryAfter?.trim()?.toLongOrNull()?.let { now + it * 1000 }
}

/**
 * The refs of a repository as git's smart HTTP lists them (`info/refs`, pkt-lines: four hex digits of length, then
 * "<sha> <ref>", the first with its capabilities after a NUL). Not GitHub's API: not counted against its hourly limit.
 */
object GitRefs {
    sealed interface Branch {
        data class Found(val sha: String) : Branch
        /** The list was read whole and the branch is not in it. */
        data object Missing : Branch
        /** Not a list of refs (cut short, or something else). */
        data object Bad : Branch
    }

    private val SHA = Regex("[0-9a-f]{40}")

    fun branch(body: ByteArray, branch: String): Branch {
        val text = String(body, Charsets.ISO_8859_1)
        var i = 0
        var service = false
        var flushes = 0
        while (i + 4 <= text.length) {
            val len = text.substring(i, i + 4).toIntOrNull(16) ?: return Branch.Bad
            if (len == 0) { flushes++; i += 4; continue }
            if (len < 4 || i + len > text.length) return Branch.Bad
            val line = text.substring(i + 4, i + len).substringBefore(NUL).trimEnd('\n')
            i += len
            if (line.startsWith("# service=")) { service = true; continue }
            val sha = line.substringBefore(' ')
            val ref = line.substringAfter(' ', "")
            if (!SHA.matches(sha) || ref.isEmpty()) return Branch.Bad
            if (ref == "refs/heads/$branch") return Branch.Found(sha)
        }
        // Read to its end: the service line, then the refs, each part closed by a flush ("0000").
        return if (service && i == text.length && flushes >= 2) Branch.Missing else Branch.Bad
    }

    private const val NUL = '\u0000'
}

/**
 * GitHub's API limit (60 requests an hour per address without a token, shared with everything else on the network):
 * after a refusal the API is not asked again before [until]; logged once per limit.
 */
class GitHubLimit(private val clock: () -> Long) {
    @Volatile var until: Long = 0L
        private set
    private var logged = 0L

    val active: Boolean get() = clock() < until

    /**
     * GitHub refused; [resetAt] its end when it said, else an hour from now. At most an hour (GitHub's window): a
     * phone clock behind or a bad header never holds the repositories back longer.
     */
    fun hit(resetAt: Long?) {
        val now = clock()
        val end = (resetAt ?: (now + HOUR)).coerceIn(now + MINUTE, now + HOUR)
        val at = synchronized(this) {
            if (end > until) until = end
            if (logged == until) return
            logged = until
            until
        }
        val t = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        Timber.tag("jsruntime").w("GitHub limit reached until %02d:%02d", t.hour, t.minute)
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val MINUTE = 60_000L
    }
}

/**
 * Reads a public repository without GitHub's API where it can: a branch's newest commit from git's refs list
 * ([GitRefs]), the zip from codeload. The API (counted against [limit]) only when those did not answer.
 */
class GitHubReader(private val fetch: GitHubFetch, private val limit: GitHubLimit) {
    sealed interface Head {
        data class Found(val sha: String) : Head
        /** Not there, private, or without that branch. */
        data object NotPublic : Head
        data object Limited : Head
        data object Failed : Head
    }

    sealed interface Zip {
        class Ok(val bytes: ByteArray) : Zip
        data object Limited : Zip
        data object Failed : Zip
        /** Over [Channels.MAX_ZIP]. */
        data object TooBig : Zip
    }

    fun head(repo: String, branch: String): Head {
        val refs = fetch.answer(refsUrl(repo), "*/*", REFS_MAX)
        val body = refs?.body
        if (refs != null && refs.code == 200 && body != null) {
            when (val b = GitRefs.branch(body, branch)) {
                is GitRefs.Branch.Found -> return Head.Found(b.sha)
                GitRefs.Branch.Missing -> return Head.NotPublic
                GitRefs.Branch.Bad -> {}
            }
        }
        // A repository that is not there or is private asks to sign in.
        if (refs != null && (refs.code == 401 || refs.code == 404)) return Head.NotPublic
        if (limit.active) return Head.Limited
        val api = fetch.answer("${GitHubSync.API}/repos/$repo/commits/$branch", "application/vnd.github.sha", 256) ?: return Head.Failed
        return when (api.code) {
            200 -> api.body?.decodeToString()?.trim()?.takeIf { SHA.matches(it) }?.let { Head.Found(it) } ?: Head.Failed
            403, 429 -> { limit.hit(api.resetAt); Head.Limited }
            401, 404, 422 -> Head.NotPublic
            else -> Head.Failed
        }
    }

    fun zip(repo: String, sha: String): Zip {
        val cl = fetch.answer(zipUrl(repo, sha), "application/zip", Channels.MAX_ZIP)
        val bytes = cl?.body
        if (cl != null && cl.code == 200 && bytes != null) return Zip.Ok(bytes)
        // A 200 without its body: over [Channels.MAX_ZIP] (read up to it, then dropped). The API's zip is as big: not asked.
        if (cl != null && cl.code == 200) return Zip.TooBig
        if (limit.active) return Zip.Limited
        val api = fetch.answer("${GitHubSync.API}/repos/$repo/zipball/$sha", "application/vnd.github+json", Channels.MAX_ZIP) ?: return Zip.Failed
        val apiBytes = api.body
        return when {
            api.code == 200 && apiBytes != null -> Zip.Ok(apiBytes)
            api.code == 200 -> Zip.TooBig
            api.code == 403 || api.code == 429 -> { limit.hit(api.resetAt); Zip.Limited }
            else -> Zip.Failed
        }
    }

    companion object {
        /** The refs list at most: a repository with very many branches or tags is read through the API instead. */
        const val REFS_MAX = 256 * 1024
        private val SHA = Regex("[0-9a-f]{40}")
        fun refsUrl(repo: String) = "https://github.com/$repo.git/info/refs?service=git-upload-pack"
        /** codeload's zip of commit [sha]: its top folder is "<name>-<sha>/" (the API's "<owner>-<name>-<short sha>/"). */
        fun zipUrl(repo: String, sha: String) = "https://codeload.github.com/$repo/zip/$sha"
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

    /** How long a repository is left alone after [failure]: not found, private or too big a day, too many requests an hour. */
    fun backoffMs(failure: GitHubFailure): Long = when (failure) {
        GitHubFailure.NOT_PUBLIC -> 24 * 3_600_000L
        GitHubFailure.LIMITED -> 3_600_000L
        GitHubFailure.TOO_BIG -> 24 * 3_600_000L
        GitHubFailure.OTHER -> 0L
    }
}

/** Why a repository could not be read. */
enum class GitHubFailure { NOT_PUBLIC, LIMITED, TOO_BIG, OTHER }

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
    /** GitHub's API limit, shared with the official repository's reads. */
    private val limit: GitHubLimit = GitHubLimit(clock),
) {
    var words: Words = Words.ENGLISH
    private val reader = GitHubReader(fetch, limit)

    /**
     * [knownId]: GitHub's number for the repository as first seen. With a new commit the repository itself is asked
     * first: renamed, nothing is taken (the caller moves it to its name, [GitHubSources.rename]); another number under
     * this name, nothing is taken from it.
     */
    suspend fun check(r: GitHubRepo, lastSha: String?, knownId: Long? = null): GitHubCheck {
        val at = clock()
        fun fail(key: String, vararg args: Pair<String, Any?>): GitHubCheck {
            val failure = when (key) { "github_not_public" -> GitHubFailure.NOT_PUBLIC; "github_limited" -> GitHubFailure.LIMITED; "github_too_big" -> GitHubFailure.TOO_BIG; else -> GitHubFailure.OTHER }
            val shown = words.tr(key, "repo" to r.repo, *args)
            return GitHubCheck(r, null, SyncReport(at, errors = listOf(shown)), shown, failure = failure, logError = Words.ENGLISH.tr(key, "repo" to r.repo, *args))
        }
        val sha = when (val head = reader.head(r.repo, r.branch)) {
            is GitHubReader.Head.Found -> head.sha
            GitHubReader.Head.Limited -> return fail("github_limited")
            // A private repository answers as one that is not there: only public ones can be read.
            GitHubReader.Head.NotPublic -> return fail("github_not_public", "branch" to r.branch)
            GitHubReader.Head.Failed -> return fail("github_not_reached")
        }
        if (sha == lastSha) return GitHubCheck(r, sha, SyncReport(at))
        val who = identify(r)
        // A repository known by its number takes nothing new while GitHub does not say which one the name is now: the
        // name may have changed hands. The commit is not kept, so the next look asks again.
        if (who == null && knownId != null) return fail(if (limit.active) "github_limited" else "github_not_reached")
        if (who != null) {
            if (knownId != null && who.id != null && who.id != knownId) return fail("github_other_repo")
            if (!who.name.equals(r.repo, ignoreCase = true)) return GitHubCheck(r, null, SyncReport(at), identity = who)
        }
        val bytes = when (val zip = reader.zip(r.repo, sha)) {
            is GitHubReader.Zip.Ok -> zip.bytes
            GitHubReader.Zip.Limited -> return fail("github_limited")
            GitHubReader.Zip.Failed -> return fail("github_zip_not_fetched")
            GitHubReader.Zip.TooBig -> return fail("github_too_big", "mb" to Channels.MAX_ZIP / (1024 * 1024))
        }
        val tree = when (val z = ZipTree.read(bytes)) {
            is ZipTree.Result.Bad -> return fail("github_unreadable", "reason" to z.reason)
            is ZipTree.Result.Ok -> z.tree
        }
        val scan = PluginTree.scan(tree, "${r.repo}/")
        val bad = scan.errors.map { it.toString() }
        if (bad.isNotEmpty() && scan.plugins.isEmpty()) return GitHubCheck(r, null, SyncReport(at, errors = bad), bad.first())
        if (scan.plugins.isEmpty()) return fail("github_no_plugin")
        val lines = mutableListOf<String>()
        // A folder with errors (one over the size limit) is named and left out; the repository's other plugins are taken.
        val errors = bad.toMutableList()
        val installed = mutableListOf<Pair<String, List<String>>>()
        val removed = mutableListOf<String>()
        var counts = GitHubCounts()
        for (p in scan.plugins) {
            val source = PluginSource(PluginSource.Kind.CHANNEL, channel = r.name, channelUrl = r.id, path = p.folder)
            val label = "${p.manifest.name} ${p.manifest.version}"
            when (val o = library.offer(p.id, p.files, source, autoInstall = true)) {
                Offer.Ready -> { install(p.id); counts = counts.copy(updated = counts.updated + 1); lines += words.tr("report_installed", "name" to label) }
                // One the person removed comes back only with their OK, also from a trusted repository. A version that
                // already waited (the repository trusted since) is taken too.
                Offer.Waiting, Offer.StillWaiting -> if (r.trusted && !library.removedByPerson(p.id)) {
                    val change = library.change(p.id)
                    val more = change?.newPermissions.orEmpty()
                    install(p.id)
                    // Nothing new runs by itself: a new plugin is installed off, the person turns it on on its page.
                    if (change?.isNew == true) keepOff(p.id)
                    counts = if (change?.isNew == true) counts.copy(installed = counts.installed + 1) else counts.copy(updated = counts.updated + 1)
                    installed += p.manifest.name to more
                    lines += if (more.isEmpty()) words.tr("report_trusted_installed", "name" to label)
                    else words.tr("report_trusted_installed_more", "name" to label, "permissions" to more.joinToString())
                } else if (o == Offer.Waiting) { counts = counts.copy(waiting = counts.waiting + 1); lines += words.tr("report_waits", "name" to label) }
                is Offer.Refused -> { counts = counts.copy(refused = counts.refused + 1); errors += o.reasons }
                Offer.Same, Offer.Declined -> {}
            }
        }
        // A folder with errors is no folder gone: nothing is removed while one is there.
        if (r.trusted && bad.isEmpty()) {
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
        // With a folder in error the commit is not kept: the next look reads it again (and names the folder again).
        return GitHubCheck(r, sha.takeIf { bad.isEmpty() }, SyncReport(at, lines, errors), error = bad.firstOrNull(), trusted = TrustedChanges(installed, removed), identity = who, counts = counts)
    }

    /** What GitHub says [r] is now (a renamed one answers, through its redirect, with its new name); null when it did not say. */
    private fun identify(r: GitHubRepo): GitHubIdentity? {
        if (limit.active) return null
        val a = fetch.answer("$API/repos/${r.repo}", "application/vnd.github+json", 512 * 1024) ?: return null
        if (a.code == 403 || a.code == 429) { limit.hit(a.resetAt); return null }
        val (code, body) = a.code to a.body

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
