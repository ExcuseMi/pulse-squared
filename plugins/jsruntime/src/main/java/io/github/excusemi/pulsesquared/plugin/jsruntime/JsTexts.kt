package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.plugin.api.PluginFormat
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import java.time.Instant
import java.time.format.FormatStyle

/**
 * A JS plugin's texts and the app's locale, through the plugin interface's contract ([PluginStrings], [PluginLocale],
 * [PluginFormat]): `t()`, `locale` and `format.*` in JS are these, so a JS plugin reads texts the way a Kotlin one does.
 */
object JsTexts {
    private val gson = Gson()
    private val tableType = object : TypeToken<Map<String, String>>() {}.type

    /** `strings/<tag>.json` next to the manifest. */
    val STRINGS_FILE = Regex("""strings/([A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{2,8})*)\.json""")

    /** The events every JS plugin may listen to without a permission (nothing personal): the locale changed. */
    val LOCALE_KINDS = setOf("LOCALE_CHANGED", "UNITS_CHANGED", "TIMEZONE_CHANGED")

    /** The texts of [files]: the manifest's `strings` section, then `strings/<tag>.json` files over it, key by key. */
    fun table(m: Manifest, files: PluginFiles): Map<String, Map<String, String>> {
        val out = m.strings.mapValues { it.value.toMutableMap() }.toMutableMap()
        files.files.forEach { (name, text) ->
            val tag = STRINGS_FILE.matchEntire(name)?.groupValues?.get(1) ?: return@forEach
            val t: Map<String, String> = runCatching { gson.fromJson<Map<String, String>>(text, tableType) }.getOrNull() ?: return@forEach
            out.getOrPut(tag) { mutableMapOf() }.putAll(t)
        }
        return out
    }

    /** The `strings/<tag>.json` files that are not a JSON object of texts. */
    fun badFiles(files: PluginFiles): List<ManifestError> = files.files.filterKeys { STRINGS_FILE.matches(it) }.mapNotNull { (name, text) ->
        val ok = runCatching { gson.fromJson<Map<String, String>>(text, tableType) != null }.getOrDefault(false)
        if (ok) null else ManifestError(name, null, null, "a JSON object of keys to texts ({\"pressed\": \"Button pressed\"})")
    }

    fun t(strings: PluginStrings, key: String, argsJson: String, count: Double?): String {
        val args = runCatching { gson.fromJson(argsJson, JsonObject::class.java) }.getOrNull()?.entrySet()?.associate { (k, v) ->
            k to if (v.isJsonPrimitive && v.asJsonPrimitive.isNumber) v.asDouble.let { d -> if (d == Math.floor(d)) d.toLong() else d } else if (v.isJsonNull) null else v.asString
        }.orEmpty()
        val n: Number? = count?.let { if (it == Math.floor(it)) it.toLong() else it }
        return strings.t(key, args, n)
    }

    /** `format.<name>(...)` with the arguments as a JSON array. */
    fun format(locale: PluginLocale, name: String, argsJson: String): String {
        val a = runCatching { gson.fromJson(argsJson, com.google.gson.JsonArray::class.java) }.getOrNull() ?: com.google.gson.JsonArray()
        fun num(i: Int) = a.takeIf { it.size() > i }?.get(i)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
        fun decimals(i: Int, d: Int) = num(i)?.toInt()?.coerceIn(0, 6) ?: d
        val v = num(0) ?: throw JsRefused("format.$name: a number first")
        return when (name) {
            "number" -> PluginFormat.number(locale, v, decimals(1, 0))
            "date" -> PluginFormat.date(locale, Instant.ofEpochMilli(v.toLong()), if (a.size() > 1 && a[1].asString == "long") FormatStyle.LONG else FormatStyle.SHORT)
            "time" -> PluginFormat.time(locale, Instant.ofEpochMilli(v.toLong()))
            "distance" -> PluginFormat.distance(locale, v, decimals(1, 1))
            "temperature" -> PluginFormat.temperature(locale, v, decimals(1, 0))
            "energy" -> PluginFormat.energy(locale, v)
            else -> throw JsRefused("format.$name: unknown")
        }
    }

    /** The `locale` object of JS. */
    fun localeJson(l: PluginLocale): String = gson.toJson(
        mapOf(
            "languageTags" to l.languageTags, "appLanguage" to l.appLanguage, "region" to l.region, "timeZone" to l.timeZone,
            "hour24" to l.hour24, "firstDayOfWeek" to l.firstDayOfWeek.name, "measurementSystem" to l.measurementSystem.name,
            "temperatureUnit" to l.temperatureUnit.name, "units" to l.units,
        ),
    )

    /** A locale event as the kind and JSON the handlers get; null for other events. */
    fun localeEvent(e: WatchEvent, time: Long): Pair<String, String>? {
        val (kind, locale) = when (e) {
            is WatchEvent.LocaleChanged -> "LOCALE_CHANGED" to e.locale
            is WatchEvent.UnitsChanged -> "UNITS_CHANGED" to e.locale
            is WatchEvent.TimeZoneChanged -> "TIMEZONE_CHANGED" to e.locale
            else -> return null
        }
        val json = """{"id":"$kind-$time","kind":"$kind","family":"APP","actor":{"type":"APP","id":"app","name":"App"},"fields":{},"time":$time,"locale":${localeJson(locale)}}"""
        return kind to json
    }
}
