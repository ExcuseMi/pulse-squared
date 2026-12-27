package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.session.OpenOnConnect

/**
 * A watch a newly paired one may be ([DevicesModel.rePairCandidates]): a card of [address], or a removed watch whose
 * last address it was ([removedAtMs] then says when it was removed).
 */
data class RePairCandidate(
    val address: String, val name: String, val removedAtMs: Long? = null,
    /** The model as the app shows it ("GBX-H5600KI-5"); blank: the same as [name]. */
    val model: String = "",
    /** What the prompt says of it to tell it apart ([DevicesModel.rePairDetails]); null while it is read. */
    val details: RePairDetails? = null,
    /** The watch's id in the app's stores: two addresses with one id are one watch, paired again once. */
    val id: String = "",
) {
    val removed: Boolean get() = removedAtMs != null
}

/**
 * What the "Same watch?" prompt shows of an old watch: when the phone last had it ([lastSeenMs]), the history it holds
 * (its first and last day, ISO dates, and how many days, nights and workouts), its battery at the last connection and
 * whether it came with a restore ([restored]). Null: not known.
 */
data class RePairDetails(
    val lastSeenMs: Long? = null,
    val firstDate: String? = null,
    val lastDate: String? = null,
    val days: Int = 0,
    val nights: Int = 0,
    val workouts: Int = 0,
    val battery: Int? = null,
    val restored: Boolean = false,
) {
    val entries: Int get() = days + nights + workouts
}

/** One known watch on the Devices page. [name] is what the card shows (its own name or the one the person gave it). */
data class DeviceItem(
    val name: String,
    val address: String,
    val isLastUsed: Boolean,
    /** The model can hold an always-on link (decided from its Bluetooth name, never from the shown name). */
    val isAlwaysConnected: Boolean = false,
    val keepConnected: Boolean = false,
    /** The watch's own Bluetooth name ("CASIO GBX-H5600"). */
    val modelName: String = name,
    /** The model as the app shows it: the picked one ("GBX-H5600KI-5"), else the family ([io.github.excusemi.pulsesquared.watch.WatchModels]). */
    val model: String = DevicesModel.base(modelName),
    /** The watch's id in the app's stores ([io.github.excusemi.pulsesquared.watch.WatchIds]); its picture and picked model hang on it. */
    val watchKey: String = "",
    /** A model the app works with ([io.github.excusemi.pulsesquared.watch.WatchSupport]); else the card says "Not supported". */
    val supported: Boolean = true,
)

/** What a card shows from storage, without the watch: battery, last sync, today's steps. Null is "not known". */
data class WatchSummary(
    val battery: Int? = null,
    val lastSyncMs: Long? = null,
    val stepsToday: Int? = null,
    /** Where and when the phone last had the watch ([io.github.excusemi.pulsesquared.watch.LastSeenStore]). */
    val lastSeen: io.github.excusemi.pulsesquared.watch.LastSeenPoint? = null,
    /** The watch counts steps: without, the card leaves the steps out. */
    val countsSteps: Boolean = true,
)

/** Pure helpers of the Devices page. */
object DevicesModel {
    /**
     * Whether the card shows "Waiting up to 2 min for ... / Cancel": while the person waits for this watch and it is
     * not connected. Connected, the line went stale (emu480: after a pairing from the Watches list the wait is only
     * consumed when the watch screens open).
     */
    fun waitingLineShown(waiting: Boolean, status: io.github.excusemi.pulsesquared.session.WatchStatus): Boolean =
        waiting && status != io.github.excusemi.pulsesquared.session.WatchStatus.CONNECTED

    /**
     * The card's "Last seen": the stored point, or the last sync when that is later (the watch was there then; a
     * missed drop must not show an older time next to "Synced 1 min ago"). A later sync has no place.
     */
    fun lastSeenShown(p: io.github.excusemi.pulsesquared.watch.LastSeenPoint?, lastSyncMs: Long?): io.github.excusemi.pulsesquared.watch.LastSeenPoint? = when {
        p == null || lastSyncMs == null || p.atMs >= lastSyncMs -> p
        else -> io.github.excusemi.pulsesquared.watch.LastSeenPoint(lastSyncMs, dropped = true)
    }

    /**
     * Whether the watch named [name] counts steps, by its own model: its driver's capabilities, else what was kept of
     * it at its last connection ([kept], [io.github.excusemi.pulsesquared.watchvalues.ModelCaps]); nothing known: true
     * (as before, its own stored value decides).
     */
    fun countsSteps(name: String, kept: Map<String, String> = emptyMap()): Boolean {
        val known = kept["hasStepCounter"]?.let { it == "1" }
        if (name.isBlank()) return known ?: true
        return io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(org.avmedia.gshockapi.driver.Keys.STEPS_TODAY, name) { known ?: true }
    }

    /**
     * A watch re-paired on its side gets a new Bluetooth address, so pairing it again adds a second card for the same
     * watch, or, after its card was removed, a watch of its own. The candidates are the other cards with the same model
     * name and the removed watches of that model ([removed], not paired now; [aliasOf]: the name its card had). The
     * person decides which watch it is, if any (two watches of one model are possible), never the app alone.
     */
    fun rePairCandidates(
        newAddress: String, newModelName: String, devices: List<DeviceItem>,
        removed: List<io.github.excusemi.pulsesquared.watch.WatchIdentity.Removed> = emptyList(),
        aliasOf: (String) -> String? = { null },
    ): List<RePairCandidate> {
        val model = base(newModelName)
        if (model.isBlank()) return emptyList()
        val cards = devices.filter { !OpenOnConnect.sameAddress(it.address, newAddress) && base(it.modelName) == model }
        val cardIds = cards.map { it.watchKey }.filter { it.isNotBlank() }.toSet()
        val gone = removed.filter { base(it.name) == model && it.id !in cardIds && !OpenOnConnect.sameAddress(it.address, newAddress) }
        return cards.map { RePairCandidate(it.address, it.name, model = it.model, id = it.watchKey) } +
            gone.map { RePairCandidate(it.address, aliasOf(it.id)?.takeIf { a -> a.isNotBlank() } ?: model, removedAtMs = it.atMs, model = model, id = it.id) }
    }

    /**
     * The details of one old watch from what is stored of it: the dates of its days, nights and workouts (ISO), the
     * moments the phone had it ([seenMs]: last sync, last visit, last seen; the latest counts), its last [battery].
     */
    fun rePairDetails(
        dayDates: List<String>, nightDates: List<String>, workoutDates: List<String>,
        seenMs: List<Long?>, battery: Int?, restored: Boolean,
    ): RePairDetails {
        val dates = (dayDates + nightDates + workoutDates).filter { it.isNotBlank() }.sorted()
        return RePairDetails(
            lastSeenMs = seenMs.filterNotNull().filter { it > 0 }.maxOrNull(),
            firstDate = dates.firstOrNull(), lastDate = dates.lastOrNull(),
            days = dayDates.size, nights = nightDates.size, workouts = workoutDates.size,
            battery = battery?.takeIf { it in 1..100 }, restored = restored,
        )
    }

    /**
     * [candidates] without the ones connected now ([connected]: addresses): a watch connected under its old address is
     * another watch than the one just paired.
     */
    fun notConnected(candidates: List<RePairCandidate>, connected: Collection<String>): List<RePairCandidate> =
        candidates.filter { c -> connected.none { OpenOnConnect.sameAddress(it, c.address) } }

    /** Its history ends at least this many days after every other's: only then one old watch is clearly the likely one. */
    private const val LIKELY_DAYS = 7L

    /**
     * Of several old watches, the one this watch most likely is: it has history up to at least [LIKELY_DAYS] days after
     * every other's, or it alone has any. Null when none clearly is, with one candidate, or before the details are read.
     */
    fun recommended(candidates: List<RePairCandidate>): RePairCandidate? {
        if (candidates.size < 2 || candidates.any { it.details == null }) return null
        fun last(c: RePairCandidate) = c.details?.lastDate?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        val sorted = candidates.sortedByDescending { last(it) ?: java.time.LocalDate.MIN }
        val best = last(sorted[0]) ?: return null
        val next = last(sorted[1]) ?: return sorted[0]
        return sorted[0].takeIf { !next.plusDays(LIKELY_DAYS).isAfter(best) }
    }

    /**
     * The watch a new pairing joins without asking: the one watch of the model the app knows, when a restore brought it
     * ([restored]) and this phone has no link to it ([associated]: the addresses linked here). A restored watch was
     * never linked on this phone, so its old address can never connect: the pairing of its model is that watch. Several
     * old addresses of it (one id) are one watch, the last one listed its latest. With any other watch of the model, a
     * card or a removed one with an id of its own, the person is asked.
     */
    fun restoredMatch(candidates: List<RePairCandidate>, associated: List<String>, restored: (String) -> Boolean): RePairCandidate? {
        if (candidates.map { it.id.ifBlank { it.address.uppercase() } }.distinct().size != 1) return null
        return candidates.last().takeIf {
            candidates.all { c -> !c.removed && restored(c.address) && associated.none { a -> OpenOnConnect.sameAddress(a, c.address) } }
        }
    }

    /** "GBX-H5600" from "CASIO GBX-H5600". */
    fun base(name: String): String = name.removePrefix("CASIO").trim()

    enum class AgoUnit { NEVER, JUST_NOW, MINUTES, HOURS, DAYS }

    /** How long ago, in the unit the screen words it in ([n] of [unit]). */
    data class Ago(val unit: AgoUnit, val n: Long = 0)

    /** 5 minutes, 3 hours, 2 days, just now; never for null. */
    fun ago(atMs: Long?, nowMs: Long): Ago {
        if (atMs == null || atMs <= 0) return Ago(AgoUnit.NEVER)
        val min = (nowMs - atMs).coerceAtLeast(0) / 60_000
        return when {
            min < 1 -> Ago(AgoUnit.JUST_NOW)
            min < 60 -> Ago(AgoUnit.MINUTES, min)
            min < 48 * 60 -> Ago(AgoUnit.HOURS, min / 60)
            else -> Ago(AgoUnit.DAYS, min / (24 * 60))
        }
    }
}
