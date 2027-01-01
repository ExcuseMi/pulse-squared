package io.github.excusemi.pulsesquared.setupimport

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.AppStores
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The import in the app: what comes in (a link, a file opened or shared, the clipboard) waits in [incoming] for the
 * preview; [apply] and [undo] on the phone's stores, then what follows a change made on the pages. Blocking: off the
 * main thread.
 */
object SetupImport {
    /** Where an AI reads the format. */
    const val DOC_URL = "https://github.com/ExcuseMi/pulse-squared/blob/main/docs/IMPORT.md"

    private val _incoming = MutableStateFlow<String?>(null)

    /** The text of a file or link that waits for its preview. */
    val incoming: StateFlow<String?> = _incoming

    fun offer(text: String) { _incoming.value = text }

    fun consumed() { _incoming.value = null }

    /** Whether [intent] brings an import (a link, a JSON file opened or shared). */
    fun isImport(intent: Intent?): Boolean {
        intent ?: return false
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { it.scheme == SetupLink.SCHEME && it.host == SetupLink.HOST || isJson(intent.type, it) } == true
            Intent.ACTION_SEND -> intent.type?.let { it == "application/json" || it.startsWith("text/") } == true
            else -> false
        }
    }

    private fun isJson(type: String?, uri: Uri): Boolean =
        type == "application/json" || (uri.scheme == "content" || uri.scheme == "file") && uri.lastPathSegment.orEmpty().endsWith(".json", ignoreCase = true)

    /** The text [intent] brings (a file read, a link as it is); null when it brings none. Reads the file: off the main thread. */
    fun text(context: Context, intent: Intent): String? = runCatching {
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { u -> if (u.scheme == SetupLink.SCHEME) u.toString() else read(context, u) }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
                ?: streamOf(intent)?.let { read(context, it) }
            else -> null
        }
    }.onFailure { AppLog.log(LogSource.App, "Import: the file did not read (${it.javaClass.simpleName})") }.getOrNull()

    @Suppress("DEPRECATION")
    private fun streamOf(intent: Intent): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    /** A file's text, at most a little over what a file may hold (a longer one is refused as too big). */
    fun read(context: Context, uri: Uri): String? = context.contentResolver.openInputStream(uri)?.use { s ->
        val buf = CharArray(SetupFormat.MAX_CHARS + 1)
        val r = s.reader(Charsets.UTF_8)
        var n = 0
        while (n < buf.size) { val k = r.read(buf, n, buf.size - n); if (k < 0) break; n += k }
        String(buf, 0, n)
    }

    /** [text] (a file's JSON or a link) read against the app as it is now. */
    fun read(context: Context, text: String): SetupRead {
        val link = SetupLink.isLink(text)
        val json = if (link) SetupLink.decode(text) ?: return SetupRead.Rejected(RejectWhy.NOT_JSON) else text
        return SetupFormat.read(json, state(context), link)
    }

    /** The app as it is now, the watch parts for [watch] (default: the watch the screens show). */
    fun state(context: Context, watch: String? = shownWatch()): SetupState {
        val c = context.applicationContext
        val store = AppStores.watchStore(c)
        return SetupState(
            places = PhonePlaces.of(c).all(),
            watch = watch,
            watchRoutines = watch?.let { WhileStore(store).all(it) }.orEmpty(),
            routines = io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c).all.value,
            refs = io.github.excusemi.pulsesquared.routine.live.AppRefs(c),
        )
    }

    fun shownWatch(): String? = runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }.getOrDefault("").ifBlank { null }

    private val _applied = MutableStateFlow<SetupUndo?>(null)

    /** An import applied without the preview (Remote help): the app offers its Undo when it shows. */
    val applied: StateFlow<SetupUndo?> = _applied

    fun appliedElsewhere(u: SetupUndo) { _applied.value = u }

    fun appliedOffered() { _applied.value = null }

    private fun applier(c: Context) = SetupApply(AppStores.LocalKeyValueStore(c), PhonePlaces.of(c), io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c)) { r ->
        runCatching {
            val env = io.github.excusemi.pulsesquared.ui.routine.RoutineData.env(c)
            val say = io.github.excusemi.pulsesquared.ui.routine.RoutineSay(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c), io.github.excusemi.pulsesquared.utils.AppClock.hour24(c), env.patterns)
            say.trigger(r, env.catalog) ?: say.missing(r.trigger.key, env.providerName)
        }.getOrNull()
    }

    /** [log] false: the caller writes the App log line. */
    fun apply(context: Context, plan: SetupPlan, selected: Set<Int>, log: Boolean = true): SetupUndo {
        val c = context.applicationContext
        val u = applier(c).apply(plan, selected)
        if (log) AppLog.log(LogSource.App, "Import: ${u.done.size} of ${plan.changes.size} changes applied (" + words(u.done) + "), ${plan.skipped.size} parts left out")
        // A file of an older version: its alerts were rewritten as they were kept.
        runCatching { io.github.excusemi.pulsesquared.notifications.SavedAlerts.run(c) }.getOrNull()?.let { AppLog.log(LogSource.App, it) }
        settled(c, u)
        return u
    }

    fun undo(context: Context, u: SetupUndo) {
        val c = context.applicationContext
        applier(c).undo(u)
        AppLog.log(LogSource.App, "Import undone: ${u.done.size} changes put back (" + words(u.done) + ")")
        settled(c, u)
    }

    /** "2 places, 1 watch settings routine, the alerts": never a place's name. */
    private fun words(done: List<SetupChange>): String = listOfNotNull(
        done.count { it is SetupChange.PlaceChange }.takeIf { it > 0 }?.let { "$it places" },
        done.count { it is SetupChange.WatchSettings }.takeIf { it > 0 }?.let { "$it watch settings routines" },
        done.count { it is SetupChange.RoutineChange }.takeIf { it > 0 }?.let { "$it routines" },
        "the alerts".takeIf { done.any { it is SetupChange.AlertPatterns } },
    ).joinToString(", ").ifEmpty { "nothing" }

    /** What follows a change made on the pages: the geofences, the facts in use, the routines' checks. */
    private fun settled(c: Context, u: SetupUndo) {
        if (u.done.any { it is SetupChange.PlaceChange }) runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.apply(c) }
        runCatching { io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c) }
        if (u.done.any { it is SetupChange.AlertPatterns }) io.github.excusemi.pulsesquared.notifications.DndVibrate.changed(c)
        if (u.done.any { it is SetupChange.RoutineChange }) runCatching { io.github.excusemi.pulsesquared.routine.live.LiveRoutines.replan("import") }
        val watch = u.watch
        if (watch != null && u.done.any { it is SetupChange.WatchSettings }) runCatching {
            io.github.excusemi.pulsesquared.routines.WhileRunner.changed(c, watch, "Import: watch settings routines changed")
        }
    }
}
