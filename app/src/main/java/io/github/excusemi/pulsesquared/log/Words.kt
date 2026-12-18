package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.catalog.CatalogValueText
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import java.util.Locale

/**
 * The words the event texts are made of, so one stored event reads in the app's language when it is shown. [t] gives
 * the text of a key (strings_recent.xml) with its %1$s values, [plural] the form of a `<plurals>` key; [english] is the same text in the code, used by
 * [English] (the App log, the plugins' activity log, tests) and checked against the resources by RecentStringsTest.
 * Pure: the app's resources come in through [io.github.excusemi.pulsesquared.ui.recent.ResWords].
 */
interface Words {
    fun t(key: String, english: String, vararg args: Any): String

    /** The form of the `<plurals>` [key] for [count], with its %1$s values; [one] and [other] are its English. */
    fun plural(key: String, count: Int, one: String, other: String, vararg args: Any): String

    /** 8000 as "8,000" (English) or "8.000" (Dutch). */
    fun number(n: Number): String

    /** 1.2 as "1.2" (English) or "1,2" (Dutch): one decimal. */
    fun decimal(v: Double): String = String.format(Locale.US, "%.1f", v)

    /**
     * A catalog setting's name outside its section (its event title, else its title), else the key in words
     * ("light_duration" as "Light duration").
     */
    fun settingTitle(key: String): String

    /** A catalog setting's value as the settings screen shows it. */
    fun settingValue(key: String, value: Any): String

    /** A catalog reason ("Connect the watch to change this") in this language; another text as it is. */
    fun reason(text: String): String

    /**
     * A text stored with an event as a string resource [key] and its [args] (an arg "@string/<key>" is that resource's
     * text, [EventText.what]), in this language; [english] is the same text in English, as it was stored.
     */
    fun stored(key: String, args: List<Any?>, english: String): String = english

    /** The English of the code, US number format. */
    object English : Words {
        override fun t(key: String, english: String, vararg args: Any) = if (args.isEmpty() && '%' !in english) english else String.format(Locale.US, english, *args)
        override fun plural(key: String, count: Int, one: String, other: String, vararg args: Any) = t(key, if (count == 1) one else other, *args)
        override fun number(n: Number) = CatalogValueText.whole(n)
        override fun settingTitle(key: String) = SettingsCatalog.find(key)?.let { it.eventTitle ?: it.title } ?: key.replace('_', ' ').replaceFirstChar { it.uppercase() }
        override fun settingValue(key: String, value: Any) = SettingsCatalog.find(key)?.let { CatalogValueText.of(it, value) } ?: value.toString()
        override fun reason(text: String) = text
    }
}
