package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.catalog.FamilyProfile
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles

/**
 * The watch's own manual on support.casio.com, by its 4-digit module number (on the back of the watch). Opened in
 * the browser; Android-free.
 */
object WatchManual {

    /** Languages the manuals exist in (test fixture manual/casio_manual_languages.txt); others get English. */
    val LANGUAGES: Set<String> = setOf("en", "de", "fr", "es", "it", "pt", "ko", "ru", "tr")

    /** The module of the family [name] belongs to, from the definitions (only families whose module is certain have one). */
    fun moduleFor(name: String, profiles: List<FamilyProfile>): String? = FamilyProfiles.family(profiles, name)?.module

    fun isModule(text: String): Boolean = text.length == 4 && text.all { it in '0'..'9' }

    /** What the module field keeps of the typed text: ASCII digits, at most 4. */
    fun digits(input: String): String = input.filter { it in '0'..'9' }.take(4)

    /** The manual of [module] in [language] (a tag like "de" or "fr-BE"), English when it is not there; null for a bad module. */
    fun url(module: String, language: String): String? {
        if (!isModule(module)) return null
        val lang = language.lowercase().substringBefore('-').substringBefore('_').takeIf { it in LANGUAGES } ?: "en"
        return "https://support.casio.com/global/$lang/wat/manual/${module}_$lang/"
    }
}
