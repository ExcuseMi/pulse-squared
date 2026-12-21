package io.github.excusemi.pulsesquared.providers.core

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * The kinds of watch content slot. [key] is the slot id's kind, the same word the
 * plugin interface uses (`ContentSlots`). [numbered]: one slot per number from 1. [queued]: its write waits in the
 * setting queue by itself while the watch asks not to be changed (the catalog, world time, the alarm list); a tide port
 * is a transfer that cannot wait there, so the writer holds it. [forPlugins]: a plugin may declare and fill it.
 */
enum class SlotKind(val key: String, val numbered: Boolean, val queued: Boolean, val forPlugins: Boolean, val log: String) {
    FACE("FACE", false, true, true, "face"),
    CUSTOM_ITEM("CUSTOM_ITEM", false, true, true, "custom item"),
    TIDE_PORT("TIDE_PORT", true, false, false, "tide port"),
    WORLD_CITY("WORLD_CITY", true, true, true, "world city"),
    ALARM("ALARM", true, true, false, "alarm"),
    WATCH_REMINDER("WATCH_REMINDER", true, true, false, "reminder");

    companion object {
        fun of(key: String): SlotKind? = entries.firstOrNull { it.key == key }
    }
}

/** One slot of a watch: its kind and, for a numbered kind, its number from 1. [id]: "FACE", "WORLD_CITY:2". */
data class ContentSlot(val kind: SlotKind, val n: Int = 0) {
    val id: String get() = if (kind.numbered) "${kind.key}:$n" else kind.key

    /** In the App log's words: "face", "world city 2". */
    val log: String get() = if (kind.numbered) "${kind.log} $n" else kind.log

    override fun toString() = id

    companion object {
        val FACE = ContentSlot(SlotKind.FACE)
        val CUSTOM_ITEM = ContentSlot(SlotKind.CUSTOM_ITEM)

        /** The slot [id] names ("WORLD_CITY:2"); null for one that is not a slot. */
        fun parse(id: String): ContentSlot? {
            val kind = SlotKind.of(id.substringBefore(':')) ?: return null
            if (!kind.numbered) return if (':' in id) null else ContentSlot(kind)
            val n = id.substringAfter(':', "").toIntOrNull()?.takeIf { it in 1..MAX_N } ?: return null
            return ContentSlot(kind, n)
        }

        const val MAX_N = 12
    }
}

/** What a watch family has, for its slots: the face (and its item), how many tide ports, world cities, alarms, reminders. */
data class FamilySlots(val faces: Boolean = false, val tidePorts: Int = 0, val worldCities: Int = 0, val alarms: Int = 0, val reminders: Int = 0) {
    /** Every slot of the family, in the page's order. */
    fun slots(): List<ContentSlot> = buildList {
        if (faces) { add(ContentSlot.FACE); add(ContentSlot.CUSTOM_ITEM) }
        (1..tidePorts).forEach { add(ContentSlot(SlotKind.TIDE_PORT, it)) }
        (1..worldCities).forEach { add(ContentSlot(SlotKind.WORLD_CITY, it)) }
        (1..alarms).forEach { add(ContentSlot(SlotKind.ALARM, it)) }
        (1..reminders).forEach { add(ContentSlot(SlotKind.WATCH_REMINDER, it)) }
    }

    fun has(slot: ContentSlot): Boolean = slot in slots()
}

/** What a provider can put on the watch (role CONTENT): the slot kinds and a name for them ("Next meeting"). */
data class ContentSpec(val kinds: Set<SlotKind>, val name: String = "")

/** How a content write ended. */
enum class ContentEnd(val log: String) { WRITTEN("written"), WAITING("waits"), SKIPPED("skipped"), FAILED("not written") }

/** The last write of a slot: when, by whom, what, why, how it ended and its detail (the wait's or failure's reason). */
data class LastWrite(
    val at: Long,
    val provider: String,
    val providerName: String,
    val value: String,
    val reason: String,
    val end: ContentEnd,
    val detail: String? = null,
)

/**
 * The slots' owners and last writes in the watch store: `content.slots` (per watch: slot id to provider id, or
 * [NOBODY]; a slot not in it has its default owner) and `content.last` (per watch: slot id to its last write). The
 * providers that wrote a content key before 0.4.22 (implicit role) are kept under the pseudo watch [io.github.excusemi.pulsesquared.watch.WatchStore.ALL].
 */
class ContentStore(private val watches: WatchStore) {
    private val gson = Gson()

    fun choices(watch: String): Map<String, String> = map(watch, SLOTS).mapValues { it.value.asString }

    /** Sets [slot]'s owner on [watch]: a provider id, [NOBODY], or null (back to its default). */
    fun choose(watch: String, slot: ContentSlot, owner: String?) {
        val all = choices(watch).toMutableMap()
        if (owner == null) all.remove(slot.id) else all[slot.id] = owner
        watches.put(watch, SLOTS, gson.toJson(all))
    }

    fun last(watch: String): Map<String, LastWrite> = map(watch, LAST).mapNotNull { (k, v) ->
        runCatching { gson.fromJson(v, LastWrite::class.java) }.getOrNull()?.let { k to it }
    }.toMap()

    fun setLast(watch: String, slot: ContentSlot, w: LastWrite) {
        if (watch.isBlank()) return
        val o = obj(watch, LAST) ?: JsonObject()
        o.add(slot.id, gson.toJsonTree(w))
        watches.put(watch, LAST, o.toString())
    }

    /** The plugins that wrote a content key directly (`ChangeSettings`): offered for those slots as if declared. */
    fun implicit(): Set<String> = runCatching {
        watches.get(io.github.excusemi.pulsesquared.watch.WatchStore.ALL, IMPLICIT)?.value?.let { gson.fromJson(it, Array<String>::class.java)?.toSet() }
    }.getOrNull().orEmpty()

    /** Adds [provider]; true when it was new. */
    fun addImplicit(provider: ProviderId): Boolean {
        val all = implicit()
        if (provider.value in all) return false
        watches.put(io.github.excusemi.pulsesquared.watch.WatchStore.ALL, IMPLICIT, gson.toJson((all + provider.value).sorted()))
        return true
    }

    private fun obj(watch: String, name: String): JsonObject? =
        watches.get(watch, name)?.value?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }

    private fun map(watch: String, name: String): Map<String, com.google.gson.JsonElement> = obj(watch, name)?.entrySet()?.associate { it.key to it.value }.orEmpty()

    companion object {
        const val SLOTS = "content.slots"
        const val LAST = "content.last"
        const val IMPLICIT = "content.implicit"
        /** The person picked Nobody: the slot is left as set on the watch. */
        const val NOBODY = "-"
    }
}

/** Why a provider owns a slot (or nobody does). */
enum class OwnerWhy {
    /** The person picked it on the slot's page. */
    CHOSEN,
    /** The person picked Nobody. */
    NOBODY,
    /** The built-in is the default and is on for this slot. */
    DEFAULT,
    /** The built-in is the default, off now: it owns the slot but does not write. */
    DEFAULT_OFF,
    /** No provider can fill it. */
    NONE,
}

/** The owner of a slot: [provider] (null: nobody) and why. */
data class Owner(val provider: ProviderId?, val why: OwnerWhy)

/**
 * One owner per watch slot (role CONTENT is exclusive). Pure. Anything new starts off: a plugin owns a slot only when the
 * person picks it. The owner of an unchosen slot is the built-in that fills its kind ([OwnerWhy.DEFAULT] while it is
 * on for that slot ([active]), else [OwnerWhy.DEFAULT_OFF]). A choice of the person (a provider, or
 * [ContentStore.NOBODY]) always wins.
 */
class ContentOwners(
    private val store: ContentStore,
    private val providers: () -> List<Provider>,
    private val active: (ProviderId, String, ContentSlot) -> Boolean,
) {
    /** The providers that can fill [slot]'s kind (on or off): built-ins first. */
    fun candidates(slot: ContentSlot): List<Provider> = providers().filter { p -> p.content.any { slot.kind in it.kinds } }
        .sortedBy { if (it.id.builtIn) 0 else 1 }

    /** Whether the person gets a choice for [slot]: only when an alternative to the built-in is installed. */
    fun hasChoice(slot: ContentSlot): Boolean = candidates(slot).size > 1

    fun owner(watch: String, slot: ContentSlot): Owner {
        when (val c = store.choices(watch)[slot.id]) {
            null -> Unit
            ContentStore.NOBODY -> return Owner(null, OwnerWhy.NOBODY)
            else -> return Owner(ProviderId(c), OwnerWhy.CHOSEN)
        }
        val all = candidates(slot)
        val builtIn = all.firstOrNull { it.id.builtIn }
        if (builtIn != null && runCatching { active(builtIn.id, watch, slot) }.getOrDefault(false)) return Owner(builtIn.id, OwnerWhy.DEFAULT)
        return if (builtIn != null) Owner(builtIn.id, OwnerWhy.DEFAULT_OFF) else Owner(null, OwnerWhy.NONE)
    }

    fun name(id: ProviderId?): String? = id?.let { i -> providers().firstOrNull { it.id == i }?.name ?: i.value }
}

/** What [ContentWriter.write] did. [done]: written, or on its way (it waits in the queue). */
sealed interface ContentResult {
    val end: ContentEnd
    val detail: String?
    val done: Boolean get() = end == ContentEnd.WRITTEN || end == ContentEnd.WAITING

    data object Written : ContentResult { override val end = ContentEnd.WRITTEN; override val detail: String? = null }
    data class Waiting(override val detail: String) : ContentResult { override val end = ContentEnd.WAITING }
    data class Skipped(override val detail: String) : ContentResult { override val end = ContentEnd.SKIPPED }
    data class Failed(override val detail: String) : ContentResult { override val end = ContentEnd.FAILED }
}

/**
 * One write of a provider to a slot: [value] in the slot page's words and [logValue] in the log's (empty: left out, for
 * a value that names a place), [reason] why now ([logReason]: the same in English, for the log).
 */
data class ContentRequest(val watch: String, val slot: ContentSlot, val provider: ProviderId, val providerName: String, val value: String, val reason: String,
    val logReason: String = reason, val logValue: String = value)

/**
 * The one way to the watch's content slots: only the slot's owner writes ([ContentOwners]); a face or its item waits
 * while the face is pinned (FacePin); while the watch asks not to be changed (WatchBusyGate) a queued kind goes to its
 * queue (SettingQueue, through the sink), any other waits here; a kind that is not queued also waits while the watch is
 * away. Every write, wait and skip is one App log line and the slot's last write. Android-free.
 */
class ContentWriter(
    private val owners: ContentOwners,
    private val store: ContentStore,
    private val pinned: () -> Boolean = { false },
    private val busy: (String) -> Boolean = { false },
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Why [provider] may not write [slot] on [watch] ("filled by Automatic watch face"); null: it owns it. */
    fun refusal(provider: ProviderId, watch: String, slot: ContentSlot): String? {
        val o = owners.owner(watch, slot)
        if (o.provider == provider) return null
        return when {
            o.provider == null -> if (o.why == OwnerWhy.NOBODY) "left as set on the watch (Nobody)" else "no owner"
            else -> "filled by ${owners.name(o.provider)}"
        }
    }

    /**
     * Why a plugin's direct settings write of [slot] (`ChangeSettings`, JS `watch.setSetting`, as before 0.4.22) is
     * refused; null: it goes. As before, it goes while nobody was picked and the built-in is off for the slot (the
     * automatic watch face off): nothing changes for a plugin that set the face before. Otherwise only the owner writes.
     */
    fun directRefusal(provider: ProviderId, watch: String, slot: ContentSlot): String? =
        if (owners.owner(watch, slot).why == OwnerWhy.DEFAULT_OFF) null else refusal(provider, watch, slot)

    /** Whether the face is pinned now (a face or its item waits). */
    fun pinnedNow(): Boolean = pinned()

    /** [r] through the owner, pin, busy and link checks, then [sink] (the write itself). */
    suspend fun write(r: ContentRequest, sink: suspend () -> WriteOutcome): ContentResult {
        val result = decide(r) ?: run {
            // The watch asks not to be changed: the sink only queues it (written later, logged by the queue then).
            val queued = busy(r.watch)
            when (val out = runCatching { sink() }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; WriteOutcome.Failed(it.message ?: it.javaClass.simpleName) }) {
                WriteOutcome.Done -> if (queued) ContentResult.Waiting(QUEUED) else ContentResult.Written
                WriteOutcome.Waiting -> ContentResult.Waiting(if (queued || busy(r.watch)) QUEUED else AWAY)
                is WriteOutcome.Failed -> ContentResult.Failed(out.reason)
            }
        }
        record(r, result)
        return result
    }

    /** Kept and logged: a write that went another way (a plugin's own settings write) or was decided by the caller. */
    fun record(r: ContentRequest, result: ContentResult) {
        log(line(r, result.end.log + (result.detail?.let { ": $it" } ?: "") + " (${r.logReason})"))
        runCatching { store.setLast(r.watch, r.slot, LastWrite(clock(), r.provider.value, r.providerName, r.value, r.reason, result.end, result.detail)) }
    }

    /** The checks before the sink; null: write now. */
    private fun decide(r: ContentRequest): ContentResult? {
        refusal(r.provider, r.watch, r.slot)?.let { return ContentResult.Skipped(it) }
        if ((r.slot.kind == SlotKind.FACE || r.slot.kind == SlotKind.CUSTOM_ITEM) && pinned()) return ContentResult.Waiting(PINNED)
        // A transfer (a tide port) cannot wait in the setting queue: held here while the watch asks not to be changed.
        if (!r.slot.kind.queued && busy(r.watch)) return ContentResult.Waiting(BUSY)
        return null
    }

    private fun line(r: ContentRequest, what: String) = "Watch content [${r.watch}]: ${r.slot.log}${if (r.logValue.isEmpty()) "" else " " + r.logValue} by ${r.providerName}: $what"

    companion object {
        const val PINNED = "the face is pinned"
        const val BUSY = "the watch asks not to be changed"
        /** A queued kind while the watch asks not to be changed: in the setting queue, not written yet. */
        const val QUEUED = "queued until the watch allows changes"
        const val AWAY = "waits for the watch"
        const val NOT_WRITTEN = "not written"
    }
}
