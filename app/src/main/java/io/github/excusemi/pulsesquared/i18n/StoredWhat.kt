package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import androidx.annotation.StringRes
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.log.EventText

/**
 * A command's "what" for its Recent row ([EventText.what]): the English for the App log and the plugins, and the
 * string resource with its arguments, so the row reads in the language it is shown in. An argument that is a [Ref] is
 * a string resource too ("Buzz the watch" in its own language).
 */
object StoredWhat {
    class Ref(@StringRes val id: Int)

    /** A text made in the app's language ([shown], kept for Recent) with its [english] for the App log and the plugins. */
    class Worded(val shown: String, val english: String)

    fun of(context: Context, @StringRes id: Int, vararg args: Any): Map<String, EventField> {
        val res = context.resources
        val english = AppLanguage.english(context).resources
        val englishArgs = args.map { when (it) { is Ref -> english.getString(it.id); is Worded -> it.english; else -> it } }.toTypedArray()
        val stored = args.map { when (it) { is Ref -> EventText.REF + res.getResourceEntryName(it.id); is Worded -> it.shown; else -> it } }
        return EventText.what(english.getString(id, *englishArgs), res.getResourceEntryName(id), stored)
    }
}
