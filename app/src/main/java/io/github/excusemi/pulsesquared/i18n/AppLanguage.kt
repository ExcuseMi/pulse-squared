package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.app.LocaleManager
import android.os.LocaleList
import io.github.excusemi.pulsesquared.R
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/**
 * The app's language: the phone's (Automatic, no tag: null) or one the person picks in Settings, by its language tag.
 * Which there are is said in one place, res/xml/locales_config.xml, which Android 13 and newer read too: a new language
 * is a line there and its values-xx folders. Android 13 and newer keep the choice as the per-app language (also shown in
 * the system's app settings); older phones keep it here. The activities, the application and the services are in it ([wrap], [LanguageResources]); a receiver's own context is not. English is
 * the default resource set.
 */
object AppLanguage {
    private const val PREFS = "app_language"
    private const val KEY = "tag"
    private const val ANDROID = "http://schemas.android.com/apk/res/android"

    @Volatile private var read: List<String>? = null

    /** The languages of the app by tag, in the order of locales_config.xml. */
    fun tags(context: Context): List<String> = read ?: buildList {
        context.resources.getXml(R.xml.locales_config).use { x ->
            while (true) when (x.next()) {
                XmlPullParser.START_TAG -> if (x.name == "locale") x.getAttributeValue(ANDROID, "name")?.let { add(it) }
                XmlPullParser.END_DOCUMENT -> break
            }
        }
    }.also { read = it }

    /** The one of [tags] that [tag] means: the whole tag, else its language alone, else a region of it; null: none (Automatic). Pure. */
    fun match(tag: String?, tags: List<String>): String? {
        if (tag.isNullOrBlank()) return null
        val language = Locale.forLanguageTag(tag).language
        return tags.firstOrNull { it.equals(tag, ignoreCase = true) }
            ?: tags.firstOrNull { it.equals(language, ignoreCase = true) }
            ?: tags.firstOrNull { Locale.forLanguageTag(it).language == language }
    }

    /** A language's name in that language, with a capital ("Nederlands"): who cannot read the current one still finds theirs. */
    fun name(tag: String): String = Locale.forLanguageTag(tag).let { l -> l.getDisplayName(l).replaceFirstChar { it.titlecase(l) } }

    /** The language's tag; null: Automatic. */
    fun current(context: Context): String? {
        if (Build.VERSION.SDK_INT >= 33) {
            // Android keeps the language here: an empty list is the phone's (a stored tag, say from a restored
            // backup or an older install, does not count: the screen would name a language the app is not in).
            val set = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (set != null) return if (set.isEmpty) null else match(set[0]?.toLanguageTag(), tags(context))
        }
        return match(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null), tags(context))
    }

    /** Sets the language ([tag] null: Automatic); true when the caller must recreate the activity itself (before Android 13). */
    fun set(context: Context, tag: String?): Boolean {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).commit()
        // The routines' declarations (Ideas) were named in the old language: named again at their next use.
        io.github.excusemi.pulsesquared.routine.live.LiveRoutines.languageChanged()
        if (Build.VERSION.SDK_INT >= 33) {
            // Android's own per-app language. AppCompatDelegate.setApplicationLocales does nothing here: it needs an
            // AppCompat activity to reach the system, and the app's activities are ComponentActivity.
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
            changed()
            AppLocale.languageSet(context)
            return false
        }
        changed()
        AppLocale.languageSet(context)
        return true
    }

    /** Goes up when the language may have changed: [LanguageResources] asks again. */
    @Volatile internal var change = 0
        private set
    internal fun changed() { synchronized(this) { change++ } }

    /** [base] in English (US numbers): the App log's texts made from the app's strings. */
    fun english(base: Context): Context =
        base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.US) })

    /**
     * The app's resources in the chosen language, read anew on each call: for texts made outside an activity (the
     * built-in actions and kinds, the home screen widget), which the application context alone may give in another ([wrap]).
     */
    fun resources(base: Context): android.content.res.Resources = wrap(base).resources

    /**
     * [base] in the app's language, only that: the colours, font size and screen keep following the phone. From Android 13 the system does this for an activity, but not lastingly for the
     * application context: its resources go between the app's language and the phone's as a window of the app opens and
     * closes. So the language is set from what the system keeps, never from what [base] happens to have.
     */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) {
            return inLocales(base, locales(base) ?: return base)
        }
        // Not readable before the first unlock.
        val tag = runCatching { base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) }.getOrNull() ?: return base
        return inLocales(base, LocaleList(Locale.forLanguageTag(tag)))
    }

    /** [base] in the phone's language from Android 13 on, whatever the app's; as it is before. */
    fun inPhoneLanguage(base: Context): Context =
        if (Build.VERSION.SDK_INT >= 33) inLocales(base, phoneLocales(base)) else base

    /** Only the languages are set: the colours, font size and screen keep following the phone. */
    private fun inLocales(base: Context, locales: LocaleList): Context =
        if (locales == base.resources.configuration.locales) base
        else base.createConfigurationContext(Configuration().apply { fontScale = 0f; setLocales(locales) })

    /** The app's languages from Android 13 on: the chosen one first, then the phone's, as the system lists them; null: not known. */
    private fun locales(context: Context): LocaleList? {
        if (Build.VERSION.SDK_INT < 33) return null
        val chosen = runCatching { context.getSystemService(LocaleManager::class.java)?.applicationLocales }.getOrNull() ?: return null
        val all = listOf(chosen, phoneLocales(context)).flatMap { l -> (0 until l.size()).map { l[it] } }.distinct()
        return if (all.isEmpty()) null else LocaleList(*all.toTypedArray())
    }

    @Volatile private var phone: LocaleList? = null

    /**
     * The phone's own languages, not the app's: they hold the region and the regional preferences. From Android 13
     * asked of the system; the process's own system resources go along with the app's language there.
     */
    fun phoneLocales(context: Context): LocaleList {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { context.getSystemService(LocaleManager::class.java)?.systemLocales }.getOrNull()
                ?.takeIf { !it.isEmpty }?.let { phone = it; return it }
        }
        return Resources.getSystem().configuration.locales
    }

    /** [phoneLocales] as last read (at the start and at each change, [AppLocale]), where there is no context. */
    fun phoneLocales(): LocaleList = phone ?: Resources.getSystem().configuration.locales

    /**
     * Keeps Locale.getDefault() (numbers, times) in the app's language from Android 13 on: the system sets it anew at
     * each configuration change of the process, to the language that change came with.
     */
    fun keepDefault(context: Context) {
        changed()
        if (Build.VERSION.SDK_INT < 33) return
        val now = resources(context.applicationContext).configuration.locales
        if (now != LocaleList.getDefault()) LocaleList.setDefault(now)
    }
}
