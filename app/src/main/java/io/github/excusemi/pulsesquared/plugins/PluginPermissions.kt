package io.github.excusemi.pulsesquared.plugins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.excusemi.pulsesquared.plugin.api.AndroidPermission
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess

/**
 * The Android permissions a plugin needs: its own ([PluginAccess.androidPermissions]) and the location permission when
 * it reads the phone's location through the host ([DataUse.PHONE_LOCATION]). Android-free.
 */
object PluginPermissions {
    const val COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION"

    fun required(access: PluginAccess): List<AndroidPermission> =
        (access.androidPermissions + listOfNotNull(
            AndroidPermission(COARSE_LOCATION, "the phone's coarse location").takeIf { DataUse.PHONE_LOCATION in access.reads },
        )).distinctBy { it.name }

    /**
     * Those of [required] that are missing. [ownCheck] (the plugin's own answer) decides only for the plugin's own
     * permissions ([own] names); every other one (the host's location permission) is asked of [granted].
     */
    fun missing(
        required: List<AndroidPermission>, granted: (String) -> Boolean, ownCheck: Set<String>? = null, own: Set<String> = emptySet(),
    ): List<AndroidPermission> =
        required.filter { p -> if (ownCheck != null && p.name in own) p.name in ownCheck else !granted(p.name) }

    /** Permission names without their package ("WRITE_STEPS, WRITE_SLEEP"); "none" for none. */
    fun short(names: Collection<String>): String = names.joinToString { it.substringAfterLast('.') }.ifEmpty { "none" }

    /** An answer that came back this fast while something is still missing: the system did not ask (it denied by itself). */
    const val AT_ONCE_MS = 700L

    /** "Needs permission: the phone's coarse location"; null when nothing is missing. */
    fun line(missing: List<AndroidPermission>): String? =
        missing.takeIf { it.isNotEmpty() }?.let { m -> "Needs permission: " + m.map { it.reason }.distinct().joinToString() }
}

/**
 * What each plugin misses, as state: the screens and [io.github.excusemi.pulsesquared.plugin.api.PluginHost.missingPermissions]
 * read [missing] and never wait. [refresh] asks again off the caller's thread: the system for the host's part, the
 * plugin's own suspend check ([ownCheck], [timeoutMs] at most; over it, or failing, the answer before stays and
 * [checkNow] says it is unknown). Android-free.
 */
class PluginPermissionCache(
    private val scope: CoroutineScope,
    private val access: (String) -> PluginAccess?,
    private val granted: (String) -> Boolean,
    private val ownCheck: suspend (String) -> Set<String>?,
    private val timeoutMs: Long = 5_000,
) {
    private val _missing = MutableStateFlow<Map<String, List<AndroidPermission>>>(emptyMap())
    val missing: StateFlow<Map<String, List<AndroidPermission>>> = _missing

    /** The last answer for [id]; empty before the first check. */
    fun of(id: String): List<AndroidPermission> = _missing.value[id].orEmpty()

    fun refresh(id: String): Job = scope.launch { check(id) }

    /** Checks [id] now and keeps a known answer; when it cannot be told now, the answer before. */
    suspend fun check(id: String): List<AndroidPermission> = checkNow(id).missing ?: of(id)

    /**
     * Checks [id] now. The plugin's own check failing or over the limit is unknown ([PermissionCheck.missing] null,
     * [PermissionCheck.why] says why), never "nothing missing"; a known answer is kept.
     */
    suspend fun checkNow(id: String): PermissionCheck {
        val a = access(id) ?: return PermissionCheck(emptyList())
        val required = PluginPermissions.required(a)
        if (required.isEmpty()) return PermissionCheck(emptyList<AndroidPermission>().also { keep(id, it) })
        val own = a.androidPermissions.map { it.name }.toSet()
        val answer: Result<Set<String>?>? = if (own.isEmpty()) Result.success(null)
        else withTimeoutOrNull(timeoutMs) {
            try { Result.success(ownCheck(id)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
        }
        if (answer == null) return PermissionCheck(null, "no answer in ${timeoutMs / 1000} s")
        answer.exceptionOrNull()?.let { e -> return PermissionCheck(null, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")) }
        val result = PluginPermissions.missing(required, granted, answer.getOrNull(), own)
        keep(id, result)
        return PermissionCheck(result)
    }

    /** All the permissions [id] needs (asked when a check cannot tell). */
    fun required(id: String): List<AndroidPermission> = access(id)?.let(PluginPermissions::required).orEmpty()

    private fun keep(id: String, value: List<AndroidPermission>) = _missing.update { it + (id to value) }
}

/** A check made now: [missing] null when it could not be made ([why]). */
data class PermissionCheck(val missing: List<AndroidPermission>?, val why: String? = null)

/** A plugin's own state that decides whether asking can work ("available"); [usable] false: not asked, said instead. */
data class AskStatus(val text: String, val usable: Boolean)

/**
 * Asks for what a plugin misses, at once (its switch turned on, or a tap on Allow): [check] checks now (never the
 * cached answer), [request] builds the request (the plugin's own screen or the runtime permissions), [emit] hands it to
 * the screen that asks. Nothing missing: [already] (the person is told). A check that cannot tell asks for all
 * [required]. A [status] that is not usable (Health Connect not installed): [unusable], nothing asked. Every step is
 * logged ([log]). Android-free.
 */
class PermissionAsker<R>(
    private val scope: CoroutineScope,
    private val check: suspend (String) -> PermissionCheck,
    private val required: (String) -> List<AndroidPermission>,
    private val request: (String, List<AndroidPermission>) -> R,
    private val emit: (R) -> Unit,
    private val status: suspend (String) -> AskStatus? = { null },
    private val log: (String, String) -> Unit = { _, _ -> },
    private val already: (String) -> Unit = {},
    private val unusable: (String, AskStatus) -> Unit = { _, _ -> },
) {
    fun ask(id: String): Job = scope.launch {
        val st = runCatching { status(id) }.getOrNull()
        if (st != null && !st.usable) {
            log(id, "permission asked: status ${st.text}, not asked (cannot be used now)")
            unusable(id, st)
            return@launch
        }
        val c = check(id)
        val stText = "status " + (st?.text ?: if (c.missing == null) "unknown" else "checked") + (c.why?.let { " (check failed: $it)" } ?: "")
        if (c.missing != null && c.missing.isEmpty()) {
            log(id, "permission asked: $stText, nothing missing")
            already(id)
            return@launch
        }
        val asking = c.missing ?: required(id)
        if (asking.isEmpty()) {
            log(id, "permission asked: $stText, nothing to ask")
            return@launch
        }
        log(id, "permission asked: $stText, asking ${asking.size}: ${PluginPermissions.short(asking.map { it.name })}")
        emit(request(id, asking))
    }
}

/**
 * The permission requests of the plugins, one at a time: the answer of the open one goes to its own plugin, the next
 * is asked after it. Android-free.
 */
class PermissionQueue<T> {
    private val waiting = ArrayDeque<T>()

    /** Queues [r]; returns it when nothing is open (ask it now), else null. */
    @Synchronized fun offer(r: T): T? {
        waiting.addLast(r)
        return r.takeIf { waiting.size == 1 }
    }

    /** The open request was answered: it, and the next one to ask now (null for none). */
    @Synchronized fun answered(): Pair<T?, T?> {
        val done = waiting.removeFirstOrNull()
        return done to waiting.firstOrNull()
    }
}
