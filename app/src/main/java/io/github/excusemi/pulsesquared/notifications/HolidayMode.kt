package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Holiday mode: from [from] to [until], both local days and both inside; a null [until] means until the person turns it
 * off. Pure.
 */
data class Holiday(val from: LocalDate, val until: LocalDate? = null) {
    /** True on [today]: from the start day, through the end day. */
    fun isOn(today: LocalDate): Boolean = !today.isBefore(from) && (until == null || !today.isAfter(until))

    /** True once the end day has passed: the holiday is over and is dropped. */
    fun isOver(today: LocalDate): Boolean = until != null && today.isAfter(until)

    fun encode(): String = "$from,${until ?: ""}"

    companion object {
        fun decode(text: String?): Holiday? {
            val p = text?.split(',', limit = 2) ?: return null
            val from = runCatching { LocalDate.parse(p[0].trim()) }.getOrNull() ?: return null
            val until = p.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
            return Holiday(from, until)
        }
    }
}

/** The holiday of the person (one for the phone, not per watch), in the app's settings, so Export data carries it. */
class HolidaySettings(private val store: KeyValueStore) {
    /** What is stored, over or not; null for none. */
    fun stored(): Holiday? = Holiday.decode(store.get(KEY))

    /** The holiday that is on at [today]; one whose end day has passed is dropped (a past end turns it off). */
    fun active(today: LocalDate): Holiday? {
        val h = stored() ?: return null
        if (h.isOver(today)) { store.delete(KEY); return null }
        return h.takeIf { it.isOn(today) }
    }

    /** What the card shows: the holiday that is on or still to come; null for none (an over one is dropped). */
    fun current(today: LocalDate): Holiday? {
        val h = stored() ?: return null
        if (h.isOver(today)) { store.delete(KEY); return null }
        return h
    }

    /** Sets it; an end day before the start or already past is the same as off. */
    fun set(h: Holiday, today: LocalDate) {
        store.delete(LAST_KEY)
        if (h.isOver(today) || (h.until != null && h.until.isBefore(h.from))) store.delete(KEY) else store.put(KEY, h.encode())
    }

    /** Turned off by hand; its dates are kept for turning it on again ([again]). */
    fun clear() {
        store.get(KEY)?.let { store.put(LAST_KEY, it) }
        store.delete(KEY)
    }

    /**
     * What turning it on gives at [today]: the dates it had when it was turned off while their last day is not past, else
     * a week from [today]. One that was open ended is not brought back: its first day can be long ago.
     */
    fun again(today: LocalDate): Holiday =
        Holiday.decode(store.get(LAST_KEY))?.takeIf { it.until != null && !it.isOver(today) } ?: Holiday(today, today.plusDays(6))

    companion object {
        const val KEY = "holiday.period"
        /** The dates of the holiday last turned off by hand. */
        const val LAST_KEY = "holiday.last"
    }
}

/** Why work things are quiet now: the weekend or the holiday, and the window it is (one name per weekend or holiday). */
data class WorkQuiet(val holiday: Boolean, val window: String) {
    companion object {
        /** Holiday wins over the weekend; null when work goes on. */
        fun at(t: LocalDateTime, weekend: WeekendWindow, holiday: Holiday?): WorkQuiet? {
            if (holiday != null && holiday.isOn(t.toLocalDate())) return WorkQuiet(true, "holiday:${holiday.from}")
            return weekend.startDate(t)?.let { WorkQuiet(false, it.toString()) }
        }
    }
}

/** A day as the lines say it: "Sun 30 Nov", "zo 30 nov" in Dutch. */
object HolidayText {
    fun day(d: LocalDate, locale: java.util.Locale = java.util.Locale.getDefault()): String =
        io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH).format(d).let(io.github.excusemi.pulsesquared.i18n.DateText::noDots)
}
