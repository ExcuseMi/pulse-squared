package io.github.excusemi.pulsesquared.surf

import io.github.excusemi.pulsesquared.log.Words

/**
 * The surf texts: a window, the alert's settings, the watch's alert. Pure; worded through [Words] (keys in
 * strings_surf.xml), [clock] gives a time of day ("09:10") for a moment in epoch seconds.
 */
object SurfText {
    fun phase(p: TidePhase, w: Words): String = when (p) {
        TidePhase.LOW -> w.t("surf_low_tide", "low tide")
        TidePhase.MID -> w.t("surf_mid_tide", "mid tide")
        TidePhase.HIGH -> w.t("surf_high_tide", "high tide")
    }

    fun direction(rising: Boolean, w: Words): String = if (rising) w.t("surf_rising", "rising") else w.t("surf_falling", "falling")

    /** "1.2 m" with the language's decimal mark; in feet ("4 ft") when the app shows miles ([feet]). */
    fun metres(m: Double, w: Words, feet: Boolean = io.github.excusemi.pulsesquared.utils.AppUnits.miles.value): String =
        if (feet) w.t("surf_feet", "%1\$d ft", Math.round(Math.abs(m) / 0.3048).toInt())
        else w.t("surf_metres", "%1\$s m", w.decimal(Math.round(Math.abs(m) * 10) / 10.0))

    /** "mid tide rising", "low to mid tide rising", "high tide" (when it turns inside the window). */
    fun windowTide(win: SurfWindow, w: Words): String {
        val phases = when (win.phases.size) {
            0 -> ""
            1 -> phase(win.phases[0], w)
            else -> w.t("surf_phase_range", "%1\$s to %2\$s", phaseWord(win.phases.first(), w), phase(win.phases.last(), w))
        }
        return win.rising?.let { w.t("surf_tide_dir", "%1\$s %2\$s", phases, direction(it, w)) } ?: phases
    }

    private fun phaseWord(p: TidePhase, w: Words): String = when (p) {
        TidePhase.LOW -> w.t("surf_low", "low")
        TidePhase.MID -> w.t("surf_mid", "mid")
        TidePhase.HIGH -> w.t("surf_high", "high")
    }

    /** "09:10 to 11:40, mid tide rising, 1.2 m waves". */
    fun window(win: SurfWindow, w: Words, clock: (Long) -> String): String {
        val head = w.t("surf_window", "%1\$s to %2\$s, %3\$s", clock(win.startSec), clock(win.endSec), windowTide(win, w))
        return win.waveM?.let { w.t("surf_window_waves", "%1\$s, %2\$s waves", head, metres(it, w)) } ?: head
    }

    fun alertTitle(a: SurfAlert, w: Words): String = if (a.tomorrow) w.t("surf_alert_tomorrow", "Surf tomorrow") else w.t("surf_alert_today", "Surf today")

    /** The watch's text: the windows of the day, the first two (a watch screen is small). */
    fun alertText(a: SurfAlert, w: Words, clock: (Long) -> String): String =
        a.windows.take(2).joinToString("; ") { window(it, w, clock) }

    /** The App log line (always English); no spot name: where the person surfs is a place, and places stay out of the log. */
    fun logLine(a: SurfAlert, clock: (Long) -> String): String =
        "Surf alert sent to the watch for ${a.day} at the chosen spot: ${alertText(a, Words.English, clock)}"

    /** The alert's settings in one line: "Mid tide, rising, from 1.0 m, 07:00 to 20:00". */
    fun prefsLine(p: SurfPrefs, w: Words, clock: (Int) -> String): String {
        val phases = TidePhase.entries.filter { it in p.phases }.joinToString(", ") { phase(it, w) }.replaceFirstChar { it.uppercase() }
        val dir = when (p.direction) {
            TideDirection.RISING -> direction(true, w)
            TideDirection.FALLING -> direction(false, w)
            TideDirection.EITHER -> null
        }
        val waves = p.minWaveM?.let { w.t("surf_from_height", "from %1\$s", metres(it, w)) }
        val hours = w.t("surf_hours", "%1\$s to %2\$s", clock(p.fromMin), clock(p.toMin))
        return listOfNotNull(phases, dir, waves, hours).joinToString(", ")
    }
}
