package io.github.excusemi.pulsesquared.conditions

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.watch.WatchStore

/** What [WatchSound] keeps per watch: on, the value it acted on last, the person's sound and vibration while quiet, the rule that held. */
data class WatchSoundState(
    val on: Boolean = false,
    val value: String? = null,
    val saved: Map<String, String>? = null,
    val rule: Int? = null,
)

/** One check: what to write, the state after it and which rule held. [unread]: quiet was due but a value was not read. */
data class WatchSoundStep(val writes: Map<String, String>, val state: WatchSoundState, val pick: Pick<String>, val unread: Boolean = false)

/** The connected watch as [WatchSound.check] uses it: read, its waiting changes, written, a waiting change over. */
interface SoundWatch {
    suspend fun read(): Map<String, Any?>
    /** The changes of [WatchSound.SETTINGS] waiting for the watch (the busy gate): what it will hold once they land. */
    fun waiting(): Map<String, Any?>
    suspend fun write(id: String, value: String): WriteOutcome
    /** [id] was written now: a waiting change of it is over. */
    fun written(id: String)
}

/**
 * The watch's notification sound and vibration as value rules: "Quiet only when Do Not Disturb is on", otherwise as the
 * person set them. Going quiet keeps the person's values and turns both off; leaving it puts them back. Acts only when
 * the rules' value changes, so the person's own change while quiet holds. Off until turned on (the Phone silent
 * suggestion). Pure apart from the store.
 */
object WatchSound {
    const val QUIET = "quiet"
    const val KEEP = "keep"
    /** The catalog's value for Off of both settings. */
    const val OFF = "off"
    val SETTINGS = listOf("notification_sound_mode", "notification_vibration_mode")
    val VALUES = listOf(QUIET, KEEP)

    val DEFAULT_RULES = ValueRules(listOf(ValueRule(QUIET, Rule(listOf(Condition.Dnd())))), KEEP)

    const val RULES = "watch_sound.rules"
    const val STATE = "watch_sound.state"

    private val gson = Gson()

    fun encodeRules(r: ValueRules<String>) = ValueRulesCodec.encode(r) { it }
    fun decodeRules(text: String?) = ValueRulesCodec.decode(text) { it.takeIf { v -> v in VALUES } }

    fun rules(store: WatchStore, watch: String): ValueRules<String> = decodeRules(store.get(watch, RULES)?.value) ?: DEFAULT_RULES
    fun saveRules(store: WatchStore, watch: String, r: ValueRules<String>) = store.put(watch, RULES, encodeRules(r))

    fun state(store: WatchStore, watch: String): WatchSoundState =
        store.get(watch, STATE)?.value?.let { runCatching { gson.fromJson(it, WatchSoundState::class.java) }.getOrNull() } ?: WatchSoundState()
    fun saveState(store: WatchStore, watch: String, s: WatchSoundState) = store.put(watch, STATE, gson.toJson(s))

    fun on(store: WatchStore, watch: String) = state(store, watch).on

    /** On, or turned off while quiet (the person's values still to put back): the watch is checked. */
    fun due(store: WatchStore, watch: String) = state(store, watch).let { it.on || (it.value == QUIET && it.saved != null) }

    /** Turned on (by the suggestion or the switch): the rules kept, nothing written until they are checked. */
    fun turnOn(store: WatchStore, watch: String, on: Boolean = true) {
        if (store.get(watch, RULES) == null) saveRules(store, watch, DEFAULT_RULES)
        saveState(store, watch, state(store, watch).copy(on = on))
    }

    /** "quiet", "as set" in the App log. */
    fun name(v: String) = if (v == QUIET) "quiet (sound and vibration off)" else "as you set them"

    /**
     * The check at [s] with the watch holding [held] (setting id to value; a missing one is unknown): writes only when
     * the rules' value changes. Quiet: the person's values kept, both off. Back: the kept values put back.
     */
    fun step(r: ValueRules<String>, s: ConditionsSnapshot, st: WatchSoundState, held: Map<String, Any?>): WatchSoundStep {
        val pick = ValueRulesEval.pick(r, s)
        val v = pick.value
        val after = st.copy(rule = pick.index)
        if (v == st.value) return WatchSoundStep(emptyMap(), after, pick)
        return if (v == QUIET) {
            val read = SETTINGS.mapNotNull { id -> (held[id] as? String)?.let { id to it } }.toMap()
            // Without both of the person's values there is nothing to put back later: not quiet yet, tried again.
            if (st.saved == null && read.size < SETTINGS.size) return WatchSoundStep(emptyMap(), after, pick, unread = true)
            val kept = st.saved ?: read
            WatchSoundStep(SETTINGS.filter { held[it] != OFF }.associateWith { OFF }, after.copy(value = v, saved = kept), pick)
        } else {
            val back = st.saved.orEmpty().filter { (id, value) -> held[id] != value }
            WatchSoundStep(back, after.copy(value = v, saved = null), pick)
        }
    }

    /**
     * One check of the connected watch [w]: reads and writes only when the rules' value changes (or the feature was
     * turned off while quiet: the person's values put back first). The watch's waiting changes count as held, so a quiet
     * write still waiting when Do Not Disturb ends is replaced by the person's value. A write that fails keeps the
     * person's values and the old value, so the next check tries again.
     */
    suspend fun check(store: WatchStore, w: String, snap: ConditionsSnapshot, watch: SoundWatch, log: (String) -> Unit, fail: (String) -> Unit) {
        val st = state(store, w)
        val restoring = !st.on
        if (restoring && !(st.value == QUIET && st.saved != null)) return
        val rules = if (restoring) ValueRules(emptyList(), KEEP) else rules(store, w)
        val pick = ValueRulesEval.pick(rules, snap)
        if (!restoring && pick.index != st.rule) log("Watch sound ($w): " + ValueRulesEval.logText(pick, ::name, rules))
        if (pick.value == st.value) { saveState(store, w, st.copy(rule = pick.index)); return }
        val held = watch.read() + watch.waiting()
        val step = step(rules, snap, st, held)
        if (step.unread) {
            fail("Watch sound ($w): ${name(pick.value)} not set, the watch's sound and vibration were not read, tried again at the next check")
            saveState(store, w, step.state)
            return
        }
        log("Watch sound ($w): ${if (restoring) "turned off, " else ""}${name(step.pick.value)}, writes ${step.writes.ifEmpty { "nothing" }}" +
            (step.state.saved?.let { ", your values kept: $it" } ?: ""))
        for ((id, v) in step.writes) {
            val out = watch.write(id, v)
            if (out == WriteOutcome.Done) watch.written(id)
            else if (out != WriteOutcome.Waiting) {
                fail("Watch sound ($w): the watch did not take $id $v (${(out as? WriteOutcome.Failed)?.reason}), tried again at the next check")
                // The person's values stay kept (never the ones written here), the value stays the old one.
                saveState(store, w, st.copy(rule = step.pick.index, saved = if (step.state.value == QUIET) step.state.saved else st.saved))
                return
            }
        }
        saveState(store, w, if (restoring) WatchSoundState(on = false) else step.state)
    }
}
