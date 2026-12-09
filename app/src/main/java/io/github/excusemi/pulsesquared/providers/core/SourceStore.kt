package io.github.excusemi.pulsesquared.providers.core

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.WatchStore

/** A message that waits for its rule or its watch, until [until]; [phoneDone]: the phone part of Both went out. */
data class HeldMessage(
    val msg: SourceMessage,
    val at: Long,
    val until: Long,
    val layer: Layer,
    val detail: String,
    val phoneDone: Boolean = false,
    /** The wait in the log's words ("the event starts", "15 min"). */
    val untilText: String? = null,
)

/** The last message given: its summary (never a title), when, and where. */
data class LastGiven(val at: Long, val summary: String?, val where: String)

/** What one source keeps per watch: keys given (to when they can be forgotten), held messages, the last outcomes. */
data class SourceState(
    val done: Map<String, Long> = emptyMap(),
    val held: Map<String, HeldMessage> = emptyMap(),
    val outcomes: List<Outcome> = emptyList(),
    val last: LastGiven? = null,
)

/** The last [KEEP] decisions per source and watch; each is also an App log line. No titles, no texts. */
object Outcomes {
    const val KEEP = 10

    fun add(list: List<Outcome>, o: Outcome): List<Outcome> = (list + o).takeLast(KEEP)

    /** A short hash of a message's key: one message is recognisable across outcomes, its content is not. */
    fun hash(key: String?): String? = key?.let { "%08x".format(it.hashCode()) }
}

/**
 * Each source's setup and state in the watch store: `src.<key>` (setup) and `src.<key>.state` (state, per real watch).
 * "Same on all watches" (`src.<key>.shared`, on by default) keeps the setup under the pseudo watch [ALL]; it is never
 * a watch of its own (no watch list, removal or export names it).
 */
class SourceStore(
    private val watches: WatchStore,
    /** Every source never set up is on (tests of the route that are about something else); the app: false. */
    private val allOnByDefault: Boolean = false,
) {
    private val gson = Gson()

    fun shared(key: String): Boolean = watches.get(ALL, sharedName(key))?.value?.toBooleanStrictOrNull() ?: true

    /** Where [key]'s setup of [watch] is kept: [ALL] while it is the same on all watches. */
    fun scopeOf(key: String, watch: String): String = if (shared(key)) ALL else watch

    /** The setup kept; while shared and none is shared yet, the watch's own of before. */
    fun saved(key: String, watch: String): SourceSetup? {
        val scope = scopeOf(key, watch)
        return (obj(scope, setupName(key)) ?: if (scope == ALL) obj(watch, setupName(key)) else null)?.let(::decode)
    }

    /** Sets the flag only (a migration that writes the values itself). */
    fun setSharedFlag(key: String, on: Boolean) = watches.put(ALL, sharedName(key), on.toString())

    /**
     * The setup in force; one never set up has [spec]'s defaults ([defaultOf]). A [SourceSpec.followsUse] source is
     * always on; one with a required field empty ([FieldRules]) is off.
     */
    fun setup(key: String, watch: String, spec: SourceSpec, showsNotifications: Boolean): SourceSetup {
        val s = saved(key, watch)?.let { if (spec.followsUse) it.copy(on = true) else it } ?: SourceSetup.defaults(defaultOf(key, spec), showsNotifications)
        return if (s.on && FieldRules.missing(spec.fields, s.fields) != null) s.copy(on = false) else s
    }

    /** Whether [key] is on for [watch] as a list shows it (without the watch's notification check). */
    fun isOn(key: String, watch: String, spec: SourceSpec): Boolean =
        spec.followsUse || (saved(key, watch)?.on ?: defaultOf(key, spec).defaultOn) && FieldRules.missing(spec.fields, saved(key, watch)?.fields.orEmpty()) == null

    /** [spec] with the default of this store ([allOnByDefault]). */
    fun defaultOf(key: String, spec: SourceSpec): SourceSpec =
        if (!spec.defaultOn && allOnByDefault) spec.copy(defaultOn = true) else spec

    fun save(key: String, watch: String, s: SourceSetup) = watches.put(scopeOf(key, watch), setupName(key), encode(s.copy(isDefault = false)))

    /**
     * Turns "Same on all watches" on or off. On: [from]'s setup becomes everyone's. Off: the shared setup is copied to
     * each of [all] (the real watches). [copy] does the same for what the provider keeps itself (its fields, its rule).
     */
    fun setShared(key: String, on: Boolean, from: String, all: List<String>, copy: (fromWatch: String, toWatch: String) -> Unit = { _, _ -> }) {
        if (shared(key) == on) return
        val real = all.filter { it != ALL && it.isNotBlank() }
        if (on) {
            watches.get(from, setupName(key))?.value?.let { watches.put(ALL, setupName(key), it) }
            copy(from, ALL)
        } else {
            val s = watches.get(ALL, setupName(key))?.value
            real.forEach { w -> s?.let { watches.put(w, setupName(key), it) }; copy(ALL, w) }
        }
        watches.put(ALL, sharedName(key), on.toString())
    }

    fun state(key: String, watch: String): SourceState {
        if (watch == ALL) return SourceState()
        val raw = watches.get(watch, stateName(key))?.value ?: return SourceState()
        val s = runCatching { gson.fromJson(raw, SourceState::class.java) }.getOrNull() ?: return SourceState()
        // Gson leaves a missing list or map null.
        @Suppress("SENSELESS_COMPARISON")
        return SourceState(s.done ?: emptyMap(), s.held ?: emptyMap(), s.outcomes ?: emptyList(), s.last)
    }

    fun saveState(key: String, watch: String, s: SourceState) { if (watch != ALL) watches.put(watch, stateName(key), gson.toJson(s)) }

    private fun obj(watch: String, name: String): JsonObject? =
        watches.get(watch, name)?.value?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }

    private fun encode(s: SourceSetup) = JsonObject().apply {
        addProperty("on", s.on)
        addProperty("remindOn", s.remindOn.key)
        addProperty("wait", s.waitMinutes)
        addProperty("skip", s.skipWords)
        add("fields", JsonObject().apply { s.fields.toSortedMap().forEach { (k, v) -> addProperty(k, v) } })
        if (s.pattern != io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL) addProperty("pattern", s.pattern)
    }.toString()

    private fun decode(o: JsonObject) = SourceSetup(
        on = o.get("on")?.asBoolean ?: false,
        remindOn = RemindOn.of(o.get("remindOn")?.asString),
        waitMinutes = o.get("wait")?.asInt?.takeIf { it in SourceSetup.WAITS } ?: SourceSetup.DEFAULT_WAIT,
        skipWords = o.get("skip")?.asString.orEmpty(),
        fields = o.getAsJsonObject("fields")?.entrySet()?.associate { (k, v) -> k to v.asString }.orEmpty(),
        pattern = o.get("pattern")?.asString ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL,
    )

    companion object {
        /** The pseudo watch of the setups that are the same on all watches. */
        const val ALL = "_all"

        fun setupName(key: String) = "src.$key"
        fun stateName(key: String) = "src.$key.state"
        fun sharedName(key: String) = "src.$key.shared"

        /** A store key ("name@watch") of a source's state: phone-only, never exported (held messages hold texts). */
        fun isState(storeKey: String): Boolean = storeKey.startsWith("src.") && storeKey.substringBeforeLast('@').endsWith(".state")

        /** A store key of the pseudo watch [ALL]. */
        fun isShared(storeKey: String): Boolean = storeKey.endsWith("@$ALL")
    }
}
