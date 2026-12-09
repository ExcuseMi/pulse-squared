package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.utils.NightGuard

/** The night window ([NightGuard]) in the app's language, times as the phone shows them: "22:00 to 09:30". */
object NightWindowText {
    fun of(context: Context, spans: List<NightGuard.Span>, hour24: Boolean): String {
        val locale = context.resources.configuration.locales[0]
        fun t(m: Int) = ClockText.time(m / 60, m % 60, hour24, locale)
        return spans.joinToString(", ") { context.getString(R.string.night_window_span, t(it.start), t(it.end)) }
    }

    /** A text with a [NightGuard.reason] in it (a refusal in Recent) with that part in the app's language; null without one. */
    fun reason(context: Context, text: String, hour24: Boolean): String? {
        val (range, spans) = NightGuard.parse(text) ?: return null
        return text.replaceRange(range, context.getString(R.string.night_refused, of(context, spans, hour24)))
    }
}
