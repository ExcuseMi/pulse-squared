package io.github.excusemi.pulsesquared.notifications

import android.app.NotificationManager
import android.content.Context

/** How something sent to the watch meets the phone's Do Not Disturb ([DndPatterns]). */
enum class DndWay {
    /** Made by the app (calendar, routines, insights, plug-ins, battery): its pattern's Do Not Disturb pattern. */
    APP,
    /** A phone notification Android lets through (its interruption filter matches): its own pattern. */
    PHONE_LET_THROUGH,
    /** A phone notification Android silenced: only in the watch's list (the phone already judged it). */
    PHONE_SILENCED,
    /** An incoming call Android lets through (a starred contact, a repeat caller): as always. */
    CALL_LET_THROUGH,
    /** An incoming call Android silenced: only in the watch's list. */
    CALL_SILENCED,
    /** Always as chosen: the wake-up alarm, a test send ("Try on the watch", Test notification). */
    ALWAYS;

    companion object {
        /**
         * A phone notification ([call]: Android's call category) with Android's verdict [letThrough]
         * (Ranking.matchesInterruptionFilter; null: not known, treated as made by the app).
         */
        fun phone(call: Boolean, letThrough: Boolean?): DndWay = when (letThrough) {
            null -> APP
            true -> if (call) CALL_LET_THROUGH else PHONE_LET_THROUGH
            false -> if (call) CALL_SILENCED else PHONE_SILENCED
        }
    }
}

/** The phone's Do Not Disturb: Android's interruption filter, read when something is sent. */
object PhoneDnd {
    // The values of NotificationManager.INTERRUPTION_FILTER_*, written out so the rule runs in a plain unit test.
    const val UNKNOWN = 0
    const val ALL = 1
    const val PRIORITY = 2
    const val NONE = 3
    const val ALARMS = 4

    /** The filter now; set at the app's start ([install]), [ALL] (off) until then and in tests. */
    @Volatile var filter: () -> Int = { ALL }

    fun install(context: Context) {
        val nm = context.applicationContext.getSystemService(NotificationManager::class.java) ?: return
        filter = { runCatching { nm.currentInterruptionFilter }.getOrDefault(UNKNOWN) }
    }

    /** Do Not Disturb is on: any filter but [ALL] (and one Android did not say). */
    fun on(f: Int = filter()): Boolean = f != ALL && f != UNKNOWN

    /** The mode in the App log's words. */
    fun mode(f: Int = filter()): String = when (f) {
        ALL -> "off"
        PRIORITY -> "priority only"
        ALARMS -> "alarms only"
        NONE -> "total silence"
        else -> "unknown"
    }
}

/** The pattern to play and the App log line that says why it changed (null: as asked). */
data class DndPick(val pattern: BuzzPattern, val line: String? = null)

/**
 * The pattern used while the phone's Do Not Disturb is on. Phone notifications and calls follow the phone: let
 * through by Android, their own pattern; silenced by Android, only in the watch's list. The app's own items play their
 * pattern's Do Not Disturb pattern ([BuzzPattern.dnd], itself until the person picks another). The wake-up alarm and
 * test sends always play as chosen. Pure.
 */
object DndPatterns {
    fun pick(asked: BuzzPattern, filter: Int, way: DndWay, patternOf: (String) -> BuzzPattern): DndPick {
        if (!PhoneDnd.on(filter) || way == DndWay.ALWAYS) return DndPick(asked)
        val mode = "Do Not Disturb (${PhoneDnd.mode(filter)})"
        return when (way) {
            DndWay.PHONE_LET_THROUGH, DndWay.CALL_LET_THROUGH ->
                DndPick(asked, if (asked.dnd != asked.id) "$mode: ${asked.id} kept, let through by the phone" else null)
            DndWay.CALL_SILENCED, DndWay.PHONE_SILENCED -> DndPick(patternOf(BuzzPattern.LIST),
                if (asked.silent) null else "$mode: ${if (way == DndWay.CALL_SILENCED) "call" else asked.id} silenced by the phone, only in the watch's list")
            else -> {
                if (asked.dnd == asked.id) return DndPick(asked)
                val to = patternOf(asked.dnd)
                DndPick(to, "$mode: ${asked.id} sent as ${to.id}")
            }
        }
    }
}
