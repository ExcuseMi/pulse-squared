package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.NotificationSoundCodec

data class NotificationSettingsUi(
    /** A read or a write runs. */
    val working: Boolean = false,
    /** A write runs (with its read before and after): only then the page says it saves, never for a plain read. */
    val saving: Boolean = false,
    /** Why the last read or write failed; null when it did not. */
    val message: String? = null,
    val sounds: NotificationSoundCodec.Setting? = null,
    /** The last per-event write was saved. */
    val saved: Boolean = false,
) {
    /** No sounds shown (not read, or the last read failed): a return of the watch reads again. */
    val needsRead: Boolean get() = sounds == null

    val save: io.github.excusemi.pulsesquared.ui.design.SaveState
        get() = when {
            saving -> io.github.excusemi.pulsesquared.ui.design.SaveState.Saving
            message != null && saved.not() && sounds != null -> io.github.excusemi.pulsesquared.ui.design.SaveState.Failed(message)
            saved -> io.github.excusemi.pulsesquared.ui.design.SaveState.Saved
            else -> io.github.excusemi.pulsesquared.ui.design.SaveState.Idle
        }
}

/**
 * The watch's alerts per event and the Watch alerts switch (0x42, [WatchAlerts]): masks and modes in one write. The
 * pattern and the rest of the page are catalog settings ([io.github.excusemi.pulsesquared.catalog.SettingsCatalog.NOTIFICATIONS]).
 * Every write is read, changed in its decoded fields only, written and read back by [WatchSettingsAccess].
 */
@HiltViewModel
class NotificationSettingsViewModel @Inject constructor(
    private val access: WatchSettingsAccess,
    @ApplicationContext private val context: Context,
) : ViewModel(), io.github.excusemi.pulsesquared.ui.device.SheetWrites {
    /** No sound or vibration write on its way ([io.github.excusemi.pulsesquared.ui.device.SheetHolds]). */
    override suspend fun settled() { ui.first { !it.working } }

    private val _ui = MutableStateFlow(NotificationSettingsUi())
    val ui: StateFlow<NotificationSettingsUi> = _ui.asStateFlow()

    /** The note of the last failed read: a read that works clears it (and only it). */
    private var readNote: String? = null

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)

    init {
        refresh()
    }

    /**
     * Reads the watch's sounds again; nothing while a read or write runs (its own read follows it). On the watch's way
     * back the read waits for its setup of the link; no page on screen any more: it reads once one shows.
     */
    fun refresh() {
        if (_ui.value.working) return
        _ui.update { it.copy(working = true) }
        viewModelScope.launch {
            if (reads.ready(::refresh)) readAll()
            // The wait for the watch gave up: said, not "Reading" for ever; the top bar's refresh tries again.
            else if (_ui.value.sounds == null) _ui.update { it.copy(message = context.getString(R.string.watchset_no_answer_connect)) }
            _ui.update { it.copy(working = false) }
            // The busy watch kept the read back: read once it is free.
            if (_ui.value.sounds == null && access.keptBack(NotificationSoundCodec.CODE) != null)
                reads.whenFree(io.github.excusemi.pulsesquared.session.ScreenWatch.address(), retry = ::refresh)
        }
    }

    private suspend fun readAll() {
        val sounds = access.read(NotificationSoundCodec.CODE)?.let { NotificationSoundCodec.parse(it) }
        val note = if (sounds == null) readFailure() else null
        _ui.update {
            it.copy(
                sounds = sounds,
                message = note ?: it.message.takeUnless { m -> m != null && m == readNote },
            )
        }
        readNote = note
    }

    /**
     * Why the read gave nothing, in the app's language: the watch's reasons where each has a text, else that the watch
     * did not answer. The kept English reasons go to the App log.
     */
    private fun readFailure(): String {
        val code = NotificationSoundCodec.CODE
        access.explain(code)?.let { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Watch sound: read failed: $it") }
        val strings = CatalogStrings(context)
        var unknown = false
        val shown = access.explain(code) { r -> strings.reasonOrNull(r) ?: r.also { unknown = true } }
        return shown.takeUnless { unknown } ?: context.getString(R.string.watchset_no_answer_connect)
    }

    /**
     * One event's sound and vibration ([WatchAlerts.withEvent]): the masks as shown, this event changed, both modes
     * Custom, in one write. Null leaves that part; a part the watch cannot do is never written.
     */
    fun setEvent(event: Int, sound: Boolean?, vibration: Boolean?, canSound: Boolean = true, canVibrate: Boolean = true) {
        if (sound == null && vibration == null) return
        sound(WatchAlerts.logEvent(event, sound, vibration), true) { frame ->
            WatchAlerts.withEvent(frame, event, sound, vibration, canSound, canVibrate, soundHeldOff = soundHeldOff())
        }
    }

    /** The Watch alerts switch ([WatchAlerts.withAlerts]): off silences every event and keeps the choices, on brings them back. */
    fun setAlerts(on: Boolean, canSound: Boolean = true, canVibrate: Boolean = true) =
        sound(null, on) { frame ->
            WatchAlerts.withAlerts(frame, on, canSound, canVibrate, soundHeldOff = soundHeldOff())
        }

    /** Vibrate only during Do Not Disturb holds the sound Off now: a change here keeps it Off, so it is put back as kept. */
    private fun soundHeldOff(): Boolean = runCatching {
        val watch = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)
        io.github.excusemi.pulsesquared.notifications.DndVibrate.holdsSoundOff(
            io.github.excusemi.pulsesquared.notifications.DndVibrate.state(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context), watch))
    }.getOrDefault(false)

    /** The page shows again: the alerts as the watch has them now (they may have changed on another page). */
    fun resumed() {
        if (!_ui.value.working && _ui.value.sounds != null) refresh()
    }

    /** One write of the page, logged: [event] the event's change, or (null) the Watch alerts switch turned [on]. */
    private fun sound(event: String?, on: Boolean, change: (ByteArray) -> ByteArray?) {
        if (_ui.value.working) return
        viewModelScope.launch {
            _ui.update { it.copy(working = true, saving = true, message = null, saved = false) }
            val watch = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)
            fun log(text: String) = io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, text)
            log("Watch sound and vibration ($watch): " + (event ?: if (on) "Watch alerts on (per event as chosen)" else "Watch alerts off (sound and vibration off, per-event choices kept)"))
            val result = access.update(NotificationSoundCodec.CODE, WatchAlerts.TOUCHED, change)
            readAll()
            val failed = result as? org.avmedia.gshockapi.io.SettingWriteResult.Failed
            if (failed != null) log("Watch sound and vibration ($watch): not saved, ${failed.message}")
            // The app's own write: never taken for a change made on the watch, or for a reset of it.
            if (failed == null) runCatching {
                _ui.value.sounds?.let { s -> io.github.excusemi.pulsesquared.plugins.WatchFacts.settingsWritten(watch, WatchAlerts.modeValues(s).mapNotNull { (k, v) -> v?.let { k to it } }.toMap()) }
                io.github.excusemi.pulsesquared.watchreset.WatchResets.own(watch, listOf(io.github.excusemi.pulsesquared.watchreset.WatchResets.ALERTS))
            }
            _ui.update { it.copy(working = false, saving = false, message = failed?.shown(context), saved = failed == null) }
        }
    }
}
