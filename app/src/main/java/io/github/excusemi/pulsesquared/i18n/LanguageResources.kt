package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import android.content.res.Resources
import android.os.LocaleList
import android.os.SystemClock

/**
 * The resources of the application and of each service, in the app's language ([AppLanguage.wrap]), so a plain
 * getString outside an activity is right everywhere. They are Android's own for that language: colours, font size and
 * screen follow the phone. The language is asked again when Android changed the languages of the plain ones, when the
 * app's was set ([AppLanguage.changed]) and otherwise after [CHECK_MS]: one set in Android's settings is not always told.
 * Before the first unlock nothing kept by the app is needed; where the language cannot be read the plain ones are given.
 */
internal class LanguageResources {
    private class Held(val plain: Resources, val was: LocaleList, val change: Int, val at: Long, val res: Resources)

    @Volatile private var held: Held? = null

    /** [plain]: what [base], the context below the application or the service, has by itself. */
    fun of(base: Context, plain: Resources): Resources {
        val was = plain.configuration.locales
        val change = AppLanguage.change
        val now = SystemClock.elapsedRealtime()
        held?.let { if (it.plain === plain && it.was == was && it.change == change && now - it.at < CHECK_MS) return it.res }
        val res = runCatching { AppLanguage.wrap(base).resources }.getOrDefault(plain)
        held = Held(plain, was, change, now, res)
        return res
    }

    companion object {
        const val CHECK_MS = 2_000L
    }
}
