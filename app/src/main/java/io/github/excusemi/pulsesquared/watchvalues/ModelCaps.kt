package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.watch.WatchStore
import org.avmedia.gshockapi.WatchInfo

/**
 * What each watch's model has (its features, its alarm slots, its name), kept per watch at each of its connections:
 * a watch that is opened while it is away shows its own sections from these, never the connected watch's.
 */
object ModelCaps {
    const val KEY = "model_features"

    /** The features kept, by the names the screens ask for ([io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager]). */
    fun flags(info: WatchInfo.ModelInfo): Map<String, String> = linkedMapOf(
        "hasDateFormat" to info.hasDateFormat, "hasTimeFormat" to info.hasTimeFormat,
        "weekLanguageSupported" to info.weekLanguageSupported, "hasPowerSavingMode" to info.hasPowerSavingMode,
        "hasMultipleFonts" to info.hasMultipleFonts, "hasAutoLight" to info.hasAutoLight, "hasLight" to info.hasLight,
        "hasOperationTone" to info.hasOperationTone, "vibrate" to info.vibrate, "hasBatteryLevel" to info.hasBatteryLevel,
        "hasWorldCities" to info.hasWorldCities, "hasHomeTime" to info.hasHomeTime, "hasTemperature" to info.hasTemperature,
        "findButtonUserDefined" to info.findButtonUserDefined, "hasReminders" to info.hasReminders,
        "hasStepCounter" to info.hasStepCounter, "chimeInSettings" to info.chimeInSettings,
        "hasTimeAdjustment" to info.hasTimeAdjustment, "alwaysConnected" to info.alwaysConnected, "hasTimer" to info.hasTimer,
        "hasScratchpad" to info.hasScratchpad,
    ).mapValues { (_, v) -> if (v) "1" else "0" } + mapOf(
        "alarmCount" to info.alarmCount.toString(),
        "shortLightDuration" to info.shortLightDuration, "longLightDuration" to info.longLightDuration,
    )

    fun encode(m: Map<String, String>): String = m.entries.joinToString(";") { "${it.key}=${it.value}" }

    fun decode(s: String?): Map<String, String> = s.orEmpty().split(';').mapNotNull { e ->
        e.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
    }.toMap()

    /** Keeps what the watch with key [watch] (named [name]) has, from its own link. */
    fun record(store: WatchStore, watch: String, name: String, info: WatchInfo.ModelInfo) {
        if (watch.isBlank()) return
        runCatching { store.put(watch, KEY, encode(flags(info) + ("name" to name))) }
    }

    /** What was kept of the watch with key [watch]; empty before its first connection. */
    fun of(store: WatchStore, watch: String): Map<String, String> =
        if (watch.isBlank()) emptyMap() else runCatching { decode(store.get(watch, KEY)?.value) }.getOrDefault(emptyMap())
}
