package io.github.excusemi.pulsesquared.notifications

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * How the watch alerts for something, one of three: Only in the list ([LIST]: not on the watch's screen, no buzz or sound;
 * checked on a GBX-H5600), Buzz ([NORMAL]: one alert) and Ring like a call ([RING]: one incoming call alert, up to 20 s).
 * Each is one line in the watch's list. Their names are the app's words. [dnd]: the one used instead while the phone's Do
 * Not Disturb is on ([DndPatterns], [DndChoice]).
 */
data class BuzzPattern(val id: String, val count: Int, val dnd: String = id) {
    val silent: Boolean get() = count <= 0

    /** One alert as for an incoming call: up to [RING_MS], ended sooner by the watch's Light button or our delete (which marks it read). */
    val ring: Boolean get() = id == RING

    /** To compare two for one notification: [RING] above Buzz above [LIST] (0). */
    val strength: Int get() = if (ring) 2 else count

    companion object {
        /** Buzz. */
        const val NORMAL = "normal"
        /** Two and three buzzes, until 0.1.525: saved ones are Buzz ([current]). */
        const val IMPORTANT = "important"
        const val URGENT = "urgent"
        /** Ring like a call. The default for a phone call that rings, and for nothing else. */
        const val RING = "ring"
        /** How long the watch alerts for an incoming call by itself (measured on a GBX-H5600, 12-31). */
        const val RING_MS = 20_000L
        /** Only in the watch's notification list: count 0. */
        const val LIST = "list"
        /** Not at all: the first choice where it also says whether the watch is told ("None"). */
        const val NONE = "none"
        /** The older ids that are Buzz now; still in saved routines, settings, backups and setup files. */
        val OLD = setOf(IMPORTANT, URGENT)
        /** A saved [id] as it is today: an [OLD] one is Buzz. Any other stays; [BuzzPatterns.get] reads an unknown one as Buzz too. */
        fun current(id: String?): String? = if (id in OLD) NORMAL else id
        /** What [id] plays, for the log: one of the three ids. */
        fun logId(id: String): String = if (id == LIST || id == RING) id else NORMAL
        /** Shown in this order. */
        val DEFAULTS = listOf(BuzzPattern(LIST, 0), BuzzPattern(NORMAL, 1), BuzzPattern(RING, 1))
        val BUILT_IN = DEFAULTS.map { it.id }
        val NORMAL_PATTERN = DEFAULTS[1]
    }
}

/** What the app's own messages do while the phone's Do Not Disturb is on. */
enum class DndChoice(val key: String) {
    ALWAYS("always"), BUZZ("buzz"), LIST("list");

    /** What the pattern [id] plays then. */
    fun of(id: String): String = when (this) {
        ALWAYS -> id
        BUZZ -> if (id == BuzzPattern.RING) BuzzPattern.NORMAL else id
        LIST -> BuzzPattern.LIST
    }

    companion object {
        fun named(key: String?): DndChoice? = entries.firstOrNull { it.key == key }

        /**
         * The choices of before, one per pattern (id to id; one not named played itself), as one: any that went to the list is
         * [LIST], else any that got fewer buzzes is [BUZZ], else [ALWAYS]. So nothing is louder than it was. Pure.
         */
        fun fold(old: Map<String, String>): DndChoice {
            val quieter = old.filter { (from, to) -> from in buzzes && to in buzzes && buzzes.getValue(to) < buzzes.getValue(from) }
            return when {
                quieter.values.any { it == BuzzPattern.LIST } -> LIST
                quieter.isNotEmpty() -> BUZZ
                else -> ALWAYS
            }
        }

        /** Whether [fold] put something only in the list that still buzzed with the choices of before. Pure. */
        fun quieter(old: Map<String, String>): Boolean =
            fold(old) == LIST && buzzes.any { (id, n) -> (buzzes[old[id]] ?: n) > 0 }

        private val buzzes = mapOf(BuzzPattern.LIST to 0, BuzzPattern.NORMAL to 1, BuzzPattern.IMPORTANT to 2, BuzzPattern.URGENT to 3)
    }
}

/**
 * The three, app-wide, with the person's one choice for Do Not Disturb ([DND_KEY], in the app's settings: backed up and
 * exported with them). An id that is not one of them reads as Buzz, so do the ones of before ([BuzzPattern.current]).
 */
class BuzzPatterns(private val store: KeyValueStore) {
    /** Only in the list, Buzz, Ring like a call, each with what it plays during Do Not Disturb. */
    fun all(): List<BuzzPattern> = dnd().let { d -> BuzzPattern.DEFAULTS.map { it.copy(dnd = d.of(it.id)) } }

    /** The pattern [id]; Buzz when there is none such. */
    fun get(id: String?): BuzzPattern = all().let { l -> l.firstOrNull { it.id == BuzzPattern.current(id) } ?: l[1] }

    /** The choice for Do Not Disturb; one kept per pattern by an older version (or its backup) is folded ([DndChoice.fold]). */
    fun dnd(): DndChoice {
        val kept = store.get(DND_KEY) ?: return DndChoice.ALWAYS
        return DndChoice.named(kept) ?: DndChoice.fold(ofBefore(kept))
    }

    private fun ofBefore(kept: String): Map<String, String> = runCatching {
        val o = JsonParser.parseString(kept).asJsonObject
        o.keySet().mapNotNull { k -> runCatching { o.get(k).asString }.getOrNull()?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    /** The choice was made from those of before and is quieter for some ([DndChoice.quieter]); until the person picks one ([setDnd]). */
    fun dndQuieter(): Boolean = store.get(QUIETER_KEY) == "on" ||
        store.get(DND_KEY)?.takeIf { DndChoice.named(it) == null }?.let { DndChoice.quieter(ofBefore(it)) } == true

    fun setDnd(to: DndChoice) {
        if (to == DndChoice.ALWAYS) store.delete(DND_KEY) else store.put(DND_KEY, to.key)
        store.delete(QUIETER_KEY)
    }

    /** "Vibrate only during Do Not Disturb" ([DndVibrate]): off until turned on. */
    fun vibrateOnlyInDnd(): Boolean = store.get(VIBRATE_KEY) == "on"

    fun setVibrateOnlyInDnd(on: Boolean) {
        if (on) store.put(VIBRATE_KEY, "on") else store.delete(VIBRATE_KEY)
    }

    companion object {
        /** What the app's own messages do during Do Not Disturb: a [DndChoice] key, or a JSON object from before. */
        const val DND_KEY = "buzz_patterns.dnd"
        /** "on": [dndQuieter]. */
        const val QUIETER_KEY = "buzz_patterns.dnd_quieter"
        /** "Vibrate only during Do Not Disturb". */
        const val VIBRATE_KEY = "buzz_patterns.dnd_vibrate"
    }
}

/**
 * How a watch gives a pattern, from its model's vibrate flag ([io.github.excusemi.pulsesquared.watchvalues.ModelCaps]):
 * [BUZZ] with a vibration motor, else [BEEP]: the watch's own alert sound for each write. (The
 * button tone flag says nothing of a notification's sound: a watch without vibration is taken to beep.) One
 * list for all: no second set.
 */
enum class AlertWay(val key: String, val did: String) {
    BUZZ("buzz", "buzzed"), BEEP("beep", "beeped");

    companion object {
        /** From the kept model flags of a watch; nothing known (never connected): the buzz, as before. Pure. */
        fun of(flags: Map<String, String>): AlertWay = if (flags["vibrate"] == "0") BEEP else BUZZ

        /**
         * The App log line of a pattern played on a watch that cannot buzz ("Alert normal: watch GW-B5600 has no vibration,
         * beeped"); null on a watch that buzzes or for a silent one. [watch]: its label, null: "this watch" (the line is tagged with it).
         */
        fun line(p: BuzzPattern, watch: String?, way: AlertWay): String? =
            if (way == BUZZ || p.silent) null
            else "Alert ${p.id}: ${watch?.let { "watch $it" } ?: "this watch"} has no vibration, beeped"
    }
}
