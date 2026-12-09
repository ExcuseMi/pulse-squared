package io.github.excusemi.pulsesquared.autolight

import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** [AutoLightSettings] on the phone (one for every watch), and the last place and status. Android-free. */
class AutoLightStore(private val kv: KeyValueStore) {
    fun load(): AutoLightSettings {
        val d = AutoLightSettings()
        fun bool(k: String, def: Boolean) = kv.get(k)?.toBooleanStrictOrNull() ?: def
        fun int(k: String, def: Int) = kv.get(k)?.toIntOrNull() ?: def
        return AutoLightSettings(
            on = bool(ON, d.on),
            onDuration = int(ON_DURATION, d.onDuration),
            offDuration = int(OFF_DURATION, d.offDuration),
            offAsleep = bool(ASLEEP, d.offAsleep),
            offsetMin = int(OFFSET, d.offsetMin).coerceIn(AutoLightSettings.OFFSET_RANGE),
            onlyWorn = bool(WORN, d.onlyWorn),
        )
    }

    /** The settings were ever kept: the person changed them once (turned it on, at least). */
    val touched: Boolean get() = kv.get(ON) != null

    fun save(s: AutoLightSettings) = kv.putAll(mapOf(
        ON to s.on.toString(), ON_DURATION to s.onDuration.toString(), OFF_DURATION to s.offDuration.toString(),
        ASLEEP to s.offAsleep.toString(), OFFSET to s.offsetMin.toString(), WORN to s.onlyWorn.toString(),
    ))

    /** The last place the phone gave, so a phone that gives none for a while (in the background) still knows the sun. */
    fun place(): Place.At? = kv.get(PLACE)?.split(',')?.takeIf { it.size == 2 }?.let { (a, b) ->
        val lat = a.toDoubleOrNull() ?: return null
        val lon = b.toDoubleOrNull() ?: return null
        Place.At(lat, lon)
    }

    fun savePlace(p: Place.At) = kv.put(PLACE, "${p.lat},${p.lon}")

    /** The rules ([LightRules]); null before they were made from the settings, or when the kept ones do not read ([rulesKept]). */
    var rules: io.github.excusemi.pulsesquared.conditions.ValueRules<LightValue>?
        get() = io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.read(kv, RULES, LightRules::decode)
        set(v) { if (v == null) kv.delete(RULES) else kv.put(RULES, LightRules.save(v)) }

    /** Rules are kept (read or not): they are never made again from the settings over them. */
    val rulesKept: Boolean get() = io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.kept(kv, RULES)

    companion object {
        const val RULES = "auto_light_dark.rules"
        const val ON = "auto_light_dark.on"
        const val ON_DURATION = "auto_light_dark.on_duration"
        const val OFF_DURATION = "auto_light_dark.off_duration"
        const val ASLEEP = "auto_light_dark.off_asleep"
        const val OFFSET = "auto_light_dark.offset_min"
        const val WORN = "auto_light_dark.only_worn"
        const val PLACE = "auto_light_dark.place"
    }
}

/** The watch's light settings, from the catalog and the watch's capabilities: the feature works the same on every watch. */
object AutoLightControls {
    /** The watch setting keys the feature owns while it is on (the keys of `watch.setSetting`). */
    val KEYS = setOf("auto_light", "light_duration")

    /** Null when the watch has no auto light setting; [LightControls.duration] null when it has no duration to pick. */
    fun of(capabilities: Set<String>): LightControls? {
        val ctx = CondContext(capabilities = capabilities)
        val light = SettingsCatalog.WATCH.sections.firstOrNull { it.id == "light" }?.settings.orEmpty().filter { Present.of(it, ctx).visible }
        val auto = light.firstOrNull { it.control == Control.Switch && it.id.endsWith("auto_light") } ?: return null
        val duration = light.firstOrNull { it.id.endsWith("light_duration") && it.control is Control.Choice }
        return LightControls(auto.id, duration?.id, (duration?.control as? Control.Choice)?.values.orEmpty())
    }
}
