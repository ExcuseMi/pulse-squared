package io.github.excusemi.pulsesquared.almanac

import io.github.excusemi.pulsesquared.phoneevents.PlaceCheck

/** Where the place for the watch's sunrise and sunset comes from now; [words] for the log. */
enum class AlmanacSource(val words: String) {
    CHOSEN("a chosen place"), PHONE("the phone"),
    /** The city of the time zone the sync writes: needs no permission, less exact. */
    ZONE("the time zone's city"), NONE("none"),
}

/** How the last write of the place to the watch ended. */
enum class AlmanacWrite { CONFIRMED, REFUSED, NO_RESULT }

/** What the row "Place for sunrise and sunset" says. [place]: the chosen place's or the time zone's city's name. */
data class AlmanacStatus(
    val source: AlmanacSource,
    val place: String? = null,
    /** The chosen place was removed: Automatic is used. */
    val gone: Boolean = false,
    /** When the phone's position was taken. */
    val fixAtMs: Long? = null,
    /** How the last write of this very place ended, and when; null: it was not written yet. */
    val write: AlmanacWrite? = null,
    val writtenAtMs: Long? = null,
) {
    /** Nothing can be sent, or the watch refused it: the only two that are a warning. */
    val warns: Boolean get() = source == AlmanacSource.NONE || write == AlmanacWrite.REFUSED
}

/** One write as kept per watch: how it ended and what was written ([AlmanacRules.used]). */
data class AlmanacWritten(val how: AlmanacWrite, val used: String, val atMs: Long)

/** The rules of the place for sunrise and sunset. Android-free. */
object AlmanacRules {
    /** A phone position younger than this is good enough: no fresh one is asked. */
    const val YOUNG_MS = 30 * 60_000L

    /** Further than this from the place sent: sunrise and sunset are clearly others, the new place goes at once. */
    const val ELSEWHERE_M = 20_000.0

    /** After a time sync the person asked for: further than this (about 1 km, the rounding's own step) goes again. */
    const val MOVED_M = 1_000.0

    /** How long the position is looked for then, GPS included. */
    const val SEARCH_MS = 60_000L

    /** A time sync comes this soon after the person asked for it. */
    const val ASKED_MS = 2 * 60_000L

    /** A phone whose location is set to GPS alone: an automatic time sync asks it only for a position older than this. */
    const val GPS_AGE_MS = 24 * 60 * 60_000L

    /** And not this soon after GPS gave nothing. */
    const val GPS_AGAIN_MS = 6 * 60 * 60_000L

    /** An automatic sync may turn GPS on: the newest position is [ageMs] old (null: none of this time zone), GPS gave nothing [failedAgoMs] ago (null: it did not). */
    fun gpsNow(ageMs: Long?, failedAgoMs: Long?): Boolean = (ageMs ?: Long.MAX_VALUE) > GPS_AGE_MS && (failedAgoMs ?: Long.MAX_VALUE) >= GPS_AGAIN_MS

    /** What a write was of: the phone's position, a chosen place by its id or a time zone by its id. */
    fun used(source: AlmanacSource, chosenId: String?, zoneId: String): String = when (source) {
        AlmanacSource.CHOSEN -> "place:$chosenId"
        AlmanacSource.ZONE -> "zone:$zoneId"
        else -> source.name.lowercase()
    }

    /**
     * [chosenId]: the person's choice (null: Automatic), [chosenName]: its name, null when it was removed. Automatic is
     * the phone's position of [fixAtMs] (null: none, or not allowed), else the time zone's city [zoneCity] (null: the
     * zone has none). [last]: the last write to this watch; one of another place says nothing about this one.
     */
    fun status(chosenId: String?, chosenName: String?, fixAtMs: Long?, zoneId: String, zoneCity: String?, last: AlmanacWritten?): AlmanacStatus {
        val source = when {
            chosenName != null -> AlmanacSource.CHOSEN
            fixAtMs != null -> AlmanacSource.PHONE
            zoneCity != null -> AlmanacSource.ZONE
            else -> AlmanacSource.NONE
        }
        val write = last?.takeIf { it.used == used(source, chosenId, zoneId) }
        return AlmanacStatus(source, chosenName ?: zoneCity.takeIf { source == AlmanacSource.ZONE }, chosenId != null && chosenName == null,
            fixAtMs.takeIf { source == AlmanacSource.PHONE }, write?.how, write?.atMs)
    }

    /** Whether a new position [now] goes to the watch at once: nothing was [sent], or it is more than [overM] away. */
    fun sendsAgain(sent: Pair<Double, Double>?, now: Pair<Double, Double>, overM: Double = ELSEWHERE_M): Boolean =
        sent == null || PlaceCheck.distanceM(sent.first, sent.second, now.first, now.second) > overM

    /** One line for the App log: never a coordinate or a place's name. */
    fun words(s: AlmanacStatus): String = "Place for sunrise and sunset: " + s.source.words + (if (s.gone) " (the chosen place was removed)" else "") +
        when (s.write) {
            AlmanacWrite.CONFIRMED -> ", confirmed by the watch"
            AlmanacWrite.REFUSED -> ", refused by the watch"
            AlmanacWrite.NO_RESULT -> ", not confirmed by the watch"
            null -> ", not sent yet"
        }
}
