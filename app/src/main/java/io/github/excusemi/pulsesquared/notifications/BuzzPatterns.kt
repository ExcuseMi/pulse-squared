package io.github.excusemi.pulsesquared.notifications

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import kotlinx.coroutines.delay

/**
 * How the watch alerts for something: [count] alerts, [GAP_MS] apart; 0 ([LIST]): not on the watch's screen and no
 * buzz or sound, it goes only into the watch's notification list (checked on a GBX-H5600). The watch can only vary
 * the count per message (beep or vibrate is a watch-wide setting), so there are exactly four, fixed: Only in the list
 * (0), Normal (1), Important (2) and Urgent (3). Their names are the app's words. [dnd]: the pattern used instead
 * while the phone's Do Not Disturb is on ([DndPatterns]); itself until the person picks another.
 */
data class BuzzPattern(val id: String, val count: Int, val dnd: String = id) {
    val silent: Boolean get() = count <= 0

    /** For the App log and Remote help. */
    fun logText(): String = if (silent) "$id silent" else "$id $count"

    companion object {
        const val NORMAL = "normal"
        const val IMPORTANT = "important"
        const val URGENT = "urgent"
        /** Only in the watch's notification list: count 0. */
        const val LIST = "list"
        /** Not at all: the first choice where a pattern also says whether the watch is told ("None"); never a pattern of its own. */
        const val NONE = "none"
        /** The start of the id of a pattern the person added before patterns were fixed (moved at the start). */
        const val OWN = "own:"
        /** A pattern id for the log: a built-in's id, "own" for the person's own (never its name). */
        fun logId(id: String): String = if (id.startsWith(OWN)) "own" else id
        const val MAX = 3
        /**
         * The time between the alerts of one pattern. The app sends the same notification again under the same id and
         * the watch alerts on each update; 1.5 s lost the third of Urgent now and then on a GBX-H5600 (an update that
         * comes while the watch still buzzes is dropped), 2.5 s leaves room.
         */
        const val GAP_MS = 2_500L
        val BUILT_IN = listOf(LIST, NORMAL, IMPORTANT, URGENT)
        /** Shown in this order: Only in the list, Normal, Important, Urgent (by count). */
        val DEFAULTS = listOf(BuzzPattern(LIST, 0), BuzzPattern(NORMAL, 1), BuzzPattern(IMPORTANT, 2), BuzzPattern(URGENT, 3))
        val NORMAL_PATTERN = DEFAULTS[1]
    }
}

/**
 * The four patterns, app-wide (one list for every watch and every place that alerts), with the person's choice per
 * pattern for Do Not Disturb ([DND_KEY], in the app's settings: backed up and exported with them). An id that is not
 * one of the four reads as Normal.
 */
class BuzzPatterns(private val store: KeyValueStore) {
    /** Only in the list, Normal, Important, Urgent, each with its Do Not Disturb pattern. */
    fun all(): List<BuzzPattern> {
        val dnd = dndChoices()
        return BuzzPattern.DEFAULTS.map { p -> dnd[p.id]?.let { p.copy(dnd = it) } ?: p }
    }

    /** The pattern [id]; Normal when there is none such. */
    fun get(id: String?): BuzzPattern = all().let { l -> l.firstOrNull { it.id == id } ?: l[1] }

    /** The pattern [id] uses during Do Not Disturb from now on: [to], one of the four (itself: as always). */
    fun setDnd(id: String, to: String) {
        if (id !in BuzzPattern.BUILT_IN || to !in BuzzPattern.BUILT_IN || id == BuzzPattern.LIST) return
        val now = dndChoices().toMutableMap()
        if (to == id) now.remove(id) else now[id] = to
        if (now.isEmpty()) store.delete(DND_KEY)
        else store.put(DND_KEY, JsonObject().apply { now.forEach { (k, v) -> addProperty(k, v) } }.toString())
    }

    /** The patterns that use another one during Do Not Disturb (id to id); none until the person picks one. */
    fun dndChoices(): Map<String, String> = runCatching {
        val o = JsonParser.parseString(store.get(DND_KEY) ?: return emptyMap()).asJsonObject
        o.keySet().mapNotNull { k -> o.get(k)?.asString?.takeIf { k in BuzzPattern.BUILT_IN && it in BuzzPattern.BUILT_IN && it != k }?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    /** "Vibrate only during Do Not Disturb" ([DndVibrate]): off until turned on. */
    fun vibrateOnlyInDnd(): Boolean = store.get(VIBRATE_KEY) == "on"

    fun setVibrateOnlyInDnd(on: Boolean) {
        if (on) store.put(VIBRATE_KEY, "on") else store.delete(VIBRATE_KEY)
    }

    companion object {
        /** Each pattern's pattern during Do Not Disturb. */
        const val DND_KEY = "buzz_patterns.dnd"
        /** "Vibrate only during Do Not Disturb". */
        const val VIBRATE_KEY = "buzz_patterns.dnd_vibrate"
    }
}

/**
 * Plays a pattern: [send] once per buzz (its index from 0), each due on the pattern's own clock ([BuzzPattern.GAP_MS]
 * apart from the start), so the time a write takes on a slow link does not add up between the buzzes. A buzz never
 * goes out less than [MIN_GAP_MS] after the one before landed (the watch drops an update while it still buzzes). A
 * buzz that landed more than [LATE_MS] after its time: [onLate] gets its index and how late (the first such only).
 * Important and Urgent ([sendsAll]) still send every buzz, the rest at [MIN_GAP_MS] after the one before; Normal and
 * lighter end there rather than coming stretched. [send] false: the link is gone or the thing was replaced, no more
 * buzzes. [from]: the buzzes already given (a notification's first write, just landed). How many [send] wrote.
 */
object BuzzPlayer {
    /** Above the 1.5 s that lost buzzes on a GBX-H5600. */
    const val MIN_GAP_MS = 2_000L
    const val LATE_MS = BuzzPattern.GAP_MS

    /** Important and Urgent: every buzz goes out, even late; Normal and lighter may end early on a slow link. */
    fun sendsAll(p: BuzzPattern): Boolean = p.id == BuzzPattern.IMPORTANT || p.id == BuzzPattern.URGENT

    suspend fun play(
        p: BuzzPattern,
        from: Int = 0,
        now: () -> Long = System::currentTimeMillis,
        wait: suspend (Long) -> Unit = { delay(it) },
        onLate: (index: Int, lateMs: Long) -> Unit = { _, _ -> },
        send: suspend (Int) -> Boolean,
    ): Int {
        val start = now()
        // The buzz at [start]: the first of the pattern, or the one already given before [from].
        val base = if (from > 0) from - 1 else 0
        fun due(i: Int) = start + (i - base) * BuzzPattern.GAP_MS
        var lastAt = start
        var written = 0
        var lateSeen = false
        for (i in from until p.count.coerceAtMost(BuzzPattern.MAX)) {
            if (i > 0) {
                val w = maxOf(due(i), lastAt + MIN_GAP_MS) - now()
                if (w > 0) wait(w)
            }
            if (!send(i)) break
            written++
            lastAt = now()
            val late = lastAt - due(i)
            if (i > 0 && late > LATE_MS) {
                if (!lateSeen) onLate(i, late)
                lateSeen = true
                if (!sendsAll(p)) break
            }
        }
        return written
    }
}

/**
 * How a watch gives a pattern, from its model's vibrate flag ([io.github.excusemi.pulsesquared.watchvalues.ModelCaps]):
 * [BUZZ] with a vibration motor, else [BEEP]: the watch's own alert sound for each write, the same count and gap. (The
 * button tone flag says nothing of a notification's sound: a watch without vibration is taken to beep.) One pattern
 * list for all: no second set.
 */
enum class AlertWay(val key: String, val did: String) {
    BUZZ("buzz", "buzzed"), BEEP("beep", "beeped");

    companion object {
        /** From the kept model flags of a watch; nothing known (never connected): the buzz, as before. Pure. */
        fun of(flags: Map<String, String>): AlertWay = if (flags["vibrate"] == "0") BEEP else BUZZ

        /**
         * The App log line of a pattern played on a watch that cannot buzz ("Buzz pattern important: watch GW-B5600 has
         * no vibration, beeped 2 quick"); null on a watch that buzzes or for a silent one. [name]: the pattern for the
         * log (never the person's own name); [watch]: its label, null: "this watch" (the line is tagged with it).
         */
        fun line(p: BuzzPattern, name: String, watch: String?, way: AlertWay): String? =
            if (way == BUZZ || p.silent) null
            else "Buzz pattern $name: ${watch?.let { "watch $it" } ?: "this watch"} has no vibration, beeped ${p.count} times"
    }
}
