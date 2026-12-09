package io.github.excusemi.pulsesquared.setupimport

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageChannels
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.WatchButton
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
        val json = if (SetupLink.isLink(text)) SetupLink.decode(text) ?: return SetupRead.Rejected(RejectWhy.NOT_JSON) else text
        return SetupFormat.read(json, state(context))
    }

    fun state(context: Context): SetupState {
        val c = context.applicationContext
        val store = AppStores.watchStore(c)
        val watch = runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }.getOrDefault("").ifBlank { null }
        val ways = runCatching { MessageChannels.all().associate { it.id to it.ready } }.getOrDefault(emptyMap())
        return SetupState(
            places = PhonePlaces.of(c).all(),
            watch = watch,
            watchRoutines = watch?.let { WhileStore(store).all(it) }.orEmpty(),
            button = ButtonPlan.decode(watch?.let { runCatching { store.get(it, WatchButton.KEY)?.value }.getOrNull() }),
            ways = ways,
            homeAssistantReady = ways[ChannelKind.HA.id] == true,
        )
    }

    private fun applier(c: Context) = SetupApply(AppStores.LocalKeyValueStore(c), PhonePlaces.of(c))

    fun apply(context: Context, plan: SetupPlan, selected: Set<Int>): SetupUndo {
        val c = context.applicationContext
        val u = applier(c).apply(plan, selected)
        AppLog.log(LogSource.App, "Import: ${u.done.size} of ${plan.changes.size} changes applied (" + words(u.done) + "), ${plan.skipped.size} parts left out" +
            (if (u.done.any { it.needsLogin }) ", some steps need a login" else ""))
        settled(c, u)
        return u
    }

    fun undo(context: Context, u: SetupUndo) {
        val c = context.applicationContext
        applier(c).undo(u)
        AppLog.log(LogSource.App, "Import undone: ${u.done.size} changes put back (" + words(u.done) + ")")
        settled(c, u)
    }

    /** "2 places, 1 routine (b4), 1 watch settings routine, the watch button": never a message's text or a place's name. */
    private fun words(done: List<SetupChange>): String = listOfNotNull(
        done.count { it is SetupChange.PlaceChange }.takeIf { it > 0 }?.let { "$it places" },
        done.count { it is SetupChange.Routine }.takeIf { it > 0 }?.let { "$it routines" },
        done.count { it is SetupChange.WatchSettings }.takeIf { it > 0 }?.let { "$it watch settings routines" },
        "the watch button".takeIf { done.any { it is SetupChange.WatchButton } },
        "the alert patterns".takeIf { done.any { it is SetupChange.AlertPatterns } },
    ).joinToString(", ").ifEmpty { "nothing" }

    /** What follows a change made on the pages: the geofences, the facts in use, the routines' checks. */
    private fun settled(c: Context, u: SetupUndo) {
        if (u.done.any { it is SetupChange.PlaceChange }) runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.apply(c) }
        if (u.done.any { it is SetupChange.Routine }) runCatching {
            io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.refresh()
        }
        runCatching { io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c) }
        if (u.done.any { it is SetupChange.AlertPatterns }) io.github.excusemi.pulsesquared.notifications.DndVibrate.changed(c)
        val watch = u.watch
        if (watch != null && u.done.any { it is SetupChange.WatchSettings }) runCatching {
            io.github.excusemi.pulsesquared.routines.WhileRunner.changed(c, watch, "Import: watch settings routines changed")
        }
    }
}
