package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.app.LocaleManager
import android.os.LocaleList
import io.github.excusemi.pulsesquared.R
import java.util.Locale

/**
 * The app's language: the phone's (Automatic) or one the person picks in Settings. Android 13 and newer keep it as
 * the per-app language (also shown in the system's app settings); older phones keep it here and the activity wraps
 * its context ([wrap]). English is the default resource set, Dutch the first translation.
 */
enum class AppLanguage(val tag: String?, @androidx.annotation.StringRes val nameRes: Int) {
    AUTO(null, R.string.language_automatic), ENGLISH("en", R.string.language_english), DUTCH("nl", R.string.language_dutch), GERMAN("de", R.string.language_german);

    companion object {
        private const val PREFS = "app_language"
        private const val KEY = "tag"

        fun of(tag: String?): AppLanguage = entries.firstOrNull { it.tag != null && it.tag == tag?.substringBefore('-') } ?: AUTO

        fun current(context: Context): AppLanguage {
            if (Build.VERSION.SDK_INT >= 33) {
                // Android keeps the language here: an empty list is the phone's (a stored tag, say from a restored
                // backup or an older install, does not count: the screen would name a language the app is not in).
                val tags = context.getSystemService(LocaleManager::class.java)?.applicationLocales
                if (tags != null) return if (tags.isEmpty) AUTO else of(tags[0]?.language)
            }
            return of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
        }

        /** Sets the language; true when the caller must recreate the activity itself (before Android 13). */
        fun set(context: Context, language: AppLanguage): Boolean {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).commit()
            // The routines' declarations (Ideas) were named in the old language: named again at their next use.
            io.github.excusemi.pulsesquared.routine.live.LiveRoutines.languageChanged()
            if (Build.VERSION.SDK_INT >= 33) {
                // Android's own per-app language. AppCompatDelegate.setApplicationLocales does nothing here: it needs an
                // AppCompat activity to reach the system, and the app's activities are ComponentActivity.
                context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                    if (language.tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
                AppLocale.languageSet(context)
                return false
            }
            AppLocale.languageSet(context)
            return true
        }

        /** [base] in English (US numbers): the App log's texts made from the app's strings. */
        fun english(base: Context): Context =
            base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.US) })

        /**
         * The app's resources in the chosen language, read anew on each call: for texts made outside an activity (the
         * built-in actions and kinds), which the application context alone gives in the phone's language before Android 13.
         */
        fun resources(base: Context): android.content.res.Resources = wrap(base).resources

        /** [base] in the chosen language before Android 13 (newer ones do it themselves). */
        fun wrap(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val tag = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return base
            val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            return base.createConfigurationContext(config)
        }
    }
}
