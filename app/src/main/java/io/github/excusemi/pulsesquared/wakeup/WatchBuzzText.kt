package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import io.github.excusemi.pulsesquared.R

/**
 * What the watch shows while it buzzes for the wake-up: what it is and what to do, in the title too (the watch may show
 * only the title of a call alert; Casio's own app sends a call with the title alone). Owner 12-19: the alarm and the
 * awake check buzzed on and on and the watch showed nothing readable; the buzz after an unanswered question even said
 * "Wake-up 11:00" like the first one. Every buzz entry has a title and a text.
 */
object WatchBuzzText {
    enum class Kind {
        /** The watch buzzes at the alarm's time. */
        ALARM,
        /** "Are you awake?" in the awake check. */
        ASK,
        /** "Are you awake?" at the alarm's time, likely up already. */
        ASK_UP,
        /** The watch buzzes again after an unanswered question. */
        AGAIN,
        /** The phone rings loud (the first ring, or again in the awake hour). */
        LOUD,
        /** "Still in bed?" rings. */
        STILL_IN_BED,
    }

    /** The watch's title field, in bytes (UTF-8): longer is cut off by the watch. */
    const val TITLE_BYTES = 40

    /** The title and text for [kind]; [time] is the alarm's time ([time]: "11:00"). */
    fun of(context: Context, kind: Kind, time: String): Pair<String, String> = inLanguage(io.github.excusemi.pulsesquared.i18n.AppLanguage.wrap(context), kind, time)

    private fun inLanguage(context: Context, kind: Kind, time: String): Pair<String, String> = when (kind) {
        Kind.ALARM -> alarmTitle(context, time) to context.getString(R.string.wakeup_watch_text_alarm)
        Kind.ASK -> context.getString(R.string.wakeup_watch_title_ask) to context.getString(R.string.wakeup_watch_text_ask)
        Kind.ASK_UP -> context.getString(R.string.wakeup_watch_title_ask) to context.getString(R.string.wakeup_watch_text_ask_up)
        Kind.AGAIN -> context.getString(R.string.wakeup_watch_title_ask) to context.getString(R.string.wakeup_watch_text_again)
        Kind.LOUD -> alarmTitle(context, time) to context.getString(R.string.wakeup_watch_text_loud)
        Kind.STILL_IN_BED -> context.getString(R.string.wakeup_watch_title_still) to context.getString(R.string.wakeup_watch_text_loud)
    }

    /** The alarm's title with its time; without it when that would not fit the watch's title (the words to the phone stay). */
    private fun alarmTitle(context: Context, time: String): String =
        context.getString(R.string.wakeup_watch_title_alarm, time).takeIf { it.toByteArray(Charsets.UTF_8).size <= TITLE_BYTES }
            ?: context.getString(R.string.wakeup_watch_title_alarm_short)

    /**
     * The alarm's time for the watch: 24 h "HH:mm" in ASCII digits whatever the phone's language (a 12 h time with a
     * long day-half word, or other digits, could push the title past the watch's field). Pure.
     */
    fun time(alarm: java.time.Instant, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT).format(alarm.atZone(zone))

    /** The kind of buzz for a ringing state. Pure. */
    fun ringing(s: WakeState.Ringing): Kind = if (s.stillInBed) Kind.STILL_IN_BED else Kind.LOUD

    /** The kind of buzz for a buzzing state: again after an unanswered question, else the alarm's. Pure. */
    fun buzzing(s: WakeState.Buzzing): Kind = if (s.awakeUntil != null) Kind.AGAIN else Kind.ALARM
}
