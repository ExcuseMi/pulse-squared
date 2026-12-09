package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.log.Words
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.avmedia.gshockapi.model.BodyReadings

/**
 * The Health screen lines for blood oxygen (0x59), cardio load (0x65 today, else the newest 0x5B day) and breathing exercises
 * (0x58). A line only where the watch sent a value; no lines = no card. Pure.
 */
internal object BodyLines {
    fun lines(body: BodyReadings?, w: Words = Words.English, locale: Locale = Locale.getDefault(), hour24: Boolean = true): List<Pair<String, String>> {
        val at: DateTimeFormatter = io.github.excusemi.pulsesquared.i18n.DateText.withTime(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH, hour24) // the order and words of the locale
        if (body == null) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        body.spo2.lastOrNull()?.let { out += w.t("body_spo2", "Blood oxygen") to "${it.percent}% (${it.time.format(at)})" }
        (body.cardioNow ?: body.cardio)?.let { c ->
            val today = body.cardioNow != null
            c.loadRatio?.let { out += w.t("body_cardio_ratio", "Cardio load ratio") to "%.2f".format(locale, it) + if (today) " " + w.t("body_today", "today") else " (${c.date})" }
            c.feedback?.let { out += w.t("body_cardio_status", "Cardio status") to w.t("body_of_four", "%1\$d of 4", it) }
            c.strain?.let { out += w.t("body_strain", "Strain") to "$it" }
            c.tolerance?.let { out += w.t("body_tolerance", "Tolerance") to "$it" }
        }
        body.breathingSessions.lastOrNull()?.let { s ->
            val n = body.breathingSessions.size
            out += w.t("body_breathing", "Breathing exercise") to s.time.format(at) + if (n > 1) " " + w.t("body_in_this_read", "(%1\$d in this sync)", n) else ""
        }
        return out
    }
}
