package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.Part

/**
 * An upcoming moment a MOMENT trigger's provider published: [key] is the provider's own key for the thing
 * ("cal:<calendar>:<uid>", "prayer:dhuhr", "spell:<id>"), [at] the real instant (epoch ms), [end] when it is over.
 * [attrs]: what the app matches the routine's params against (param id to ids); [values]: the placeholders it carries.
 */
data class Moment(
    val key: String,
    val at: Long,
    val end: Long? = null,
    val attrs: Map<String, List<String>> = emptyMap(),
    val values: Map<String, String> = emptyMap(),
    /** A whole day (an all-day event): [at] is its day's midnight, the trigger's [TriggerDef.dayTime] places it. */
    val wholeDay: Boolean = false,
)

/** What a MIRROR's post under a [Fire.key] is next to the one before. */
enum class News {
    /** No post before it is known: new, unless it is what a kept occurrence already told (the phone started again). */
    FIRST,
    /** As a new one: the routine starts again. */
    NEW,
    /** A new message or other words, but too soon after the last: no alert, and what the routine sends on still goes. */
    SOON,
    /** Its text changed, and it asks for no second alert: silent where it alerted, news where it did not yet. */
    CHANGED,
    /** Its text changed, and it asks for no alert at all. */
    QUIET,
    /** Nothing to tell. */
    SAME,
}

/** Something that happens now (EVENT), or begins or changes (MIRROR, the same [key] again is an update). */
data class Fire(
    val key: String,
    val at: Long,
    val attrs: Map<String, List<String>> = emptyMap(),
    val values: Map<String, String> = emptyMap(),
    /** When it is of no use any more (a waiting routine gives up then); null: the trigger's default. */
    val until: Long? = null,
    /** The watch it is about, when it is about one (a button press, a connection). */
    val watch: String? = null,
    /** The event that caused it, for chains of reactions. */
    val causedBy: String? = null,
    /** A MIRROR's: whether it is news when [key] fired before; null: not known, then an update alerts nothing. */
    val news: News? = null,
    /** A MIRROR's own time (epoch ms), 0: none. */
    val time: Long = 0,
)

enum class OccState { PENDING, WAITING, FIRED, SKIPPED, MISSED, EXPIRED, CANCELLED;
    val open: Boolean get() = this == PENDING || this == WAITING
}

/**
 * One occurrence of a routine's trigger: fires once. Its identity is the routine, the watch, the provider's [source]
 * key, the real [instant] and the [lead] in minutes: never a date and a name, so the same prayer at two instants is
 * two occurrences and a moved event is a new one. [fireAt]: when it is due; [deadline]: after it, it is of no use.
 */
data class Occurrence(
    val routine: String,
    val watch: String,
    val trigger: String,
    val source: String,
    val instant: Long,
    val lead: Int,
    val fireAt: Long,
    val deadline: Long?,
    val state: OccState = OccState.PENDING,
    val values: Map<String, String> = emptyMap(),
    val end: Long? = null,
    val run: String? = null,
    val causedBy: String? = null,
    /** When it last changed state (a waiting one: since when). */
    val changedAt: Long = 0,
    /**
     * The watch whose fire made it (a connection, a button press), when the fire was about one: a routine for every
     * watch waits per watch, and only that watch's opposite fire ends its wait. Null: no watch (a place, sleep).
     */
    val firedBy: String? = null,
) {
    val id: String get() = idOf(routine, watch, source, instant, lead)

    companion object {
        /** A short hash: the run records and the log carry it, never the source key (a calendar's event id). */
        fun idOf(routine: String, watch: String, source: String, instant: Long, lead: Int): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val b = md.digest("$routine|$watch|$source|$instant|$lead".toByteArray())
            return b.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}

/** How a run ended; [code] in the log and the records. */
enum class RunEnd(val code: String) {
    /** The steps ran (see the step records for each one's result). */
    FIRED("fired"),
    /** A condition did not hold: it waits ([Part.Condition] says which). */
    HELD("held"),
    /** A condition did not hold and the routine skips then. */
    SKIPPED("skipped"),
    /** It waited for a condition until its deadline. */
    EXPIRED("expired"),
    /** Due while the phone could not run it, and found past its late window. */
    MISSED("missed"),
    /** A reference, a provider or a param is missing: the routine does not work. */
    BROKEN("broken"),
    /** It ran, and a step failed. */
    FAILED_STEP("failed_step"),
    /** The app was stopped while its steps ran: not run again, what they did after that is not known. */
    CUT_OFF("cut_off"),
    /** More than [RoutineEngine.PER_MINUTE] runs a minute. */
    RATE("rate"),
    /** A chain of reactions too deep. */
    TOO_DEEP("too_deep");

    companion object { fun of(code: String?) = entries.firstOrNull { it.code == code } }
}

/** What one step did: [ok] null when it did not run. [code]: English reason code ("sent", "queued_for_link"). */
data class StepRecord(val step: String, val ok: Boolean?, val code: String, val message: Int? = null)

/**
 * One outcome of a routine, kept for its page, the "why did I get this" page and Remote help. [why]: a code
 * ("condition:app:sleep/asleep", "ref_gone:calendar"); [values]: the fire's values (on the phone only, never logged).
 */
data class Run(
    val id: String,
    val routine: String,
    val watch: String,
    val at: Long,
    val occurrence: String,
    val end: RunEnd,
    val part: Part? = null,
    val why: String = "",
    val steps: List<StepRecord> = emptyList(),
    val values: Map<String, String> = emptyMap(),
)

/** A message a routine put on the watch: which routine, run and step, so "why did I get this" can say. */
data class WatchMessageRecord(
    val id: Int,
    val key: String,
    val routine: String?,
    val run: String?,
    val step: String?,
    val watch: String,
    val sentAt: Long,
    val outcome: String,
    val title: String,
    val text: String,
    val until: Long,
) {
    companion object {
        /** Kept for the watch's next link. */
        const val QUEUED = "queued"
        const val SENT = "sent"
        /** Its deadline passed, or it left the phone, before a link: never sent. */
        const val EXPIRED = "expired"
        const val FAILED = "failed"
        const val PAUSED = "paused"
        /** A forwarded phone notification while no watch was connected: the mirror layer sends it on the next link. */
        const val MIRROR_LATER = "mirror_later"
    }
}
