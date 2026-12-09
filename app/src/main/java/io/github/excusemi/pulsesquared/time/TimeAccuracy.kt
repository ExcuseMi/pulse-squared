package io.github.excusemi.pulsesquared.time

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * How close the watch was to the right time when it was set, from what the sync itself measured. The parts add up
 * (each a worst case, not an average):
 *  - internet time: half its round trip (the answer may have spent all of it on one way);
 *  - the phone's clock since that answer: up to [PHONE_PPM] millionths of the answer's age;
 *  - the way to the watch: the frame was stamped `lead` ahead and arrived somewhere between being sent and being
 *    acknowledged, so it is off by at most max(lead, ack - lead); without a measured ack, [UNMEASURED_WAY_MS];
 *  - a frame that could not be sent on the second carries a fraction the watch may drop: up to one more second.
 * Set from the phone's clock there is no bound: how right that clock is, is not known.
 */
object TimeAccuracy {
    const val PHONE_PPM = 50L
    const val UNMEASURED_WAY_MS = 500L

    /** The worst case in ms for [r], or null when it was set from the phone's clock. */
    fun boundMs(r: TimeSyncRecord): Long? {
        if (r.source != TimeSource.NTP) return null
        val rtt = r.roundTripMs ?: return null
        val net = (rtt + 1) / 2
        val phone = ((r.ageMs ?: 0L) * PHONE_PPM + 999_999) / 1_000_000
        val lead = r.leadMs ?: 0L
        val way = r.ackMs?.let { max(lead, it - lead) } ?: UNMEASURED_WAY_MS
        val fraction = if (r.onSecond == false) 1000L else 0L
        return net + phone + way + fraction
    }

    /** "0.1" for 1..100 ms, "0.3" for 201..300 ms: tenths of a second, rounded up, never below 0.1. */
    fun seconds(ms: Long, locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%.1f", max(1.0, ceil(ms / 100.0)) / 10.0)
}
