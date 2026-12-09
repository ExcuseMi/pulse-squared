package io.github.excusemi.pulsesquared.catalog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons

/**
 * What a write gave: done (the value is on the watch), refused with the reason for the person, or kept until the
 * watch is back ([SettingQueue]).
 */
sealed interface WriteOutcome {
    data object Done : WriteOutcome
    data class Failed(val reason: String) : WriteOutcome
    data object Waiting : WriteOutcome
}

/** The values of one screen as shown, the last confirmed ones, the failure reasons per setting, and the indicator. */
data class SaverState(
    val shown: Map<String, Any?> = emptyMap(),
    val confirmed: Map<String, Any?> = emptyMap(),
    val errors: Map<String, String> = emptyMap(),
    val save: SaveState = SaveState.Idle,
    /** Settings written but not yet read back from the watch: shown with a "checking" mark. */
    val checking: Set<String> = emptySet(),
    /** Settings whose change waits for the watch ([SettingQueue]): shown with their new value and "Waits for the watch". */
    val waiting: Set<String> = emptySet(),
    /** Settings whose change is on its way (in the debounce or being written): their row shows it is busy. */
    val saving: Set<String> = emptySet(),
)

/**
 * Saves a screen's changes without a button. A toggle or a choice is written at once; a slider or a typed value
 * [DEBOUNCE_MS] after the last change. Changes that come while a write of the same setting runs, or inside the
 * debounce, become one write of the last value. Writes run one at a time. A failed write puts the confirmed value
 * back and keeps the reason next to the setting. A change kept for the watch ([WriteOutcome.Waiting]) stays shown.
 */
class AutoSaver(
    private val scope: CoroutineScope,
    private val write: suspend (id: String, value: Any) -> WriteOutcome,
    private val savedShownMs: Long = SAVED_SHOWN_MS,
) {
    private val _state = MutableStateFlow(SaverState())
    val state: StateFlow<SaverState> = _state.asStateFlow()

    private val writes = Mutex()
    private val pending = HashMap<String, Any>()
    private val timers = HashMap<String, Job>()
    private var running = 0
    private var savedJob: Job? = null
    private var waitedNow = false

    /** The values of the writes that failed, by id: [retry] sends them again. */
    private val failedValues = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** Sends the changes whose write failed again (the header's "Not saved", tapped). */
    fun retry() {
        val again = failedValues.toMap()
        failedValues.clear()
        again.forEach { (id, v) -> change(id, v, immediate = true) }
    }

    /** The ids this screen wrote: only their rows can get a read-back's "not accepted" line. */
    private val written = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Values read from the watch: shown and confirmed, errors cleared (a setting with a change waiting keeps it). */
    fun loaded(values: Map<String, Any?>) {
        _state.update { s ->
            val keep = synchronized(pending) { pending.keys.toSet() } + s.waiting
            s.copy(
                shown = s.shown + values.filterKeys { it !in keep },
                confirmed = s.confirmed + values,
                errors = s.errors - values.keys,
            )
        }
    }

    /**
     * The changes that wait for the watch now ([SettingQueue]): shown with their value. One that no longer waits (written
     * or dropped) loses its mark; the next read shows what the watch has.
     */
    fun waiting(values: Map<String, Any>) {
        // A change the person is making now (inside the debounce, or being written) keeps its value.
        val busy = synchronized(pending) { pending.keys.toSet() }
        _state.update { s -> s.copy(shown = s.shown + values.filterKeys { it !in busy }, waiting = values.keys, errors = s.errors - values.keys) }
    }

    /** The person cancelled the waiting change of [id]: the watch's value is shown again. */
    fun cancel(id: String) {
        _state.update { s -> s.copy(shown = s.shown + (id to s.confirmed[id]), waiting = s.waiting - id, errors = s.errors - id) }
    }

    /** The ids whose read-back has not run yet ([io.github.excusemi.pulsesquared.watchvalues.SettingReadBack.checking]). */
    fun checking(ids: Set<String>) = _state.update { it.copy(checking = ids) }

    /**
     * The read-back found that the watch did not keep [id]: the value goes back to what the watch has ([onWatch]; the
     * last confirmed one when that is not known) with [reason] next to it. A newer change still waiting keeps its value.
     * An id this screen never wrote (a plugin or another screen did) only gets the watch's value: no line, no badge.
     */
    fun rejected(id: String, onWatch: Any?, reason: String) {
        val mine = id in written
        _state.update { s ->
            val actual = onWatch ?: s.confirmed[id]
            val waiting = synchronized(pending) { id in pending }
            s.copy(
                shown = if (waiting) s.shown else s.shown + (id to actual),
                confirmed = s.confirmed + (id to actual),
                errors = if (mine) s.errors + (id to SettingReasons.forRow(reason)) else s.errors,
                save = if (mine) SaveState.Failed(reason) else s.save,
            )
        }
    }

    /** The person changed [id] to [value]: shown at once, written now ([immediate]) or after the debounce. */
    fun change(id: String, value: Any, immediate: Boolean) {
        _state.update { it.copy(shown = it.shown + (id to value), errors = it.errors - id, save = SaveState.Saving, saving = it.saving + id) }
        failedValues.remove(id)
        savedJob?.cancel()
        synchronized(pending) { pending[id] = value }
        // Only a debounce is cancelled; a write already on its way to the watch always finishes.
        timers.remove(id)?.cancel()
        if (immediate) {
            scope.launch { flush(id) }
        } else {
            timers[id] = scope.launch {
                delay(DEBOUNCE_MS)
                timers.remove(id)
                scope.launch { flush(id) }
            }
        }
    }

    private suspend fun flush(id: String) {
        running++
        try {
            writes.withLock {
                // The value may have been taken by an earlier flush of the same id (coalesced).
                val value = synchronized(pending) { pending.remove(id) } ?: return
                written += id
                val out = runCatching { write(id, value) }.getOrElse { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
                if (out is WriteOutcome.Failed) failedValues[id] = value
                when (out) {
                    WriteOutcome.Done -> _state.update { it.copy(confirmed = it.confirmed + (id to value), waiting = it.waiting - id) }
                    WriteOutcome.Waiting -> { waitedNow = true; _state.update { it.copy(waiting = it.waiting + id) } }
                    is WriteOutcome.Failed -> _state.update { s ->
                        val waiting = synchronized(pending) { id in pending }
                        s.copy(
                            shown = if (waiting) s.shown else s.shown + (id to s.confirmed[id]),
                            waiting = s.waiting - id,
                            // A known reason worded per language; anything else as one plain line, never raw English.
                            errors = s.errors + (id to SettingReasons.forRow(out.reason)),
                        )
                    }
                }
            }
        } finally {
            running--
            val still = synchronized(pending) { id in pending }
            if (!still) _state.update { it.copy(saving = it.saving - id) }
            settle()
        }
    }

    private fun settle() {
        val busy = running > 0 || synchronized(pending) { pending.isNotEmpty() }
        if (busy) return
        val failed = _state.value.errors.values.firstOrNull()
        if (failed != null) {
            _state.update { it.copy(save = SaveState.Failed(failed)) }
        } else if (waitedNow) {
            // Not saved yet: the row says it waits for the watch.
            waitedNow = false
            _state.update { it.copy(save = SaveState.Idle) }
        } else {
            _state.update { it.copy(save = SaveState.Saved) }
            savedJob = scope.launch {
                delay(savedShownMs)
                _state.update { if (it.save == SaveState.Saved) it.copy(save = SaveState.Idle) else it }
            }
        }
    }

    companion object {
        const val DEBOUNCE_MS = 600L
        const val SAVED_SHOWN_MS = 2000L

        /** Toggles and choices save at once; numbers that slide or are typed wait for the person to stop. */
        fun immediate(control: Control): Boolean = when (control) {
            Control.Switch, is Control.Choice, Control.Time, Control.Date, is Control.Number -> true
            is Control.Slider, is Control.Stepper, is Control.Text -> false
        }
    }
}
