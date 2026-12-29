package io.github.excusemi.pulsesquared.battery

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthProvider
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchIdentity

/**
 * Versions before this one read the H5600 family's battery one step too high. What they kept of it goes one step down,
 * once per store: [MARKER] is written in the same write as the corrected values, and it travels in every backup, so a
 * file without it is from such a version. Other watches keep theirs. Android-free.
 */
object BatteryCorrection {
    /** In the store (and in its backups): the kept H5600 levels are on the watch's scale. */
    const val MARKER = "battery_scale"
    private const val SNAPSHOT = "home.snapshot."
    private const val DEVICE_NAME = "DeviceName_"

    /** Before anything reads the store's battery; the App log line, null when nothing was corrected. */
    fun runAtStart(kv: KeyValueStore): String? = runCatching {
        if (kv.get(MARKER) != null) return null
        val changes = changes(kv.keys().mapNotNull { k -> kv.get(k)?.let { k to it } }.toMap())
        kv.putAll(changes + (MARKER to "1"))
        val watches = changes.keys.count { it.startsWith(BatteryHistoryStore.KEY + "@") }
        if (watches == 0) null else "Battery: the kept levels of $watches H5600 watch(es) corrected, one step down"
    }.getOrNull()

    /** The values of a store or a backup's settings to replace; none when [all] has the [MARKER]. Pure. */
    fun changes(all: Map<String, String>): Map<String, String> {
        if (MARKER in all) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, value) in all) runCatching {
            when {
                key.startsWith(BatteryHistoryStore.KEY + "@") -> key.substringAfter('@').let { if (isH5600(all, it)) history(all, it, value, out) }
                key.startsWith(BatteryDaysStore.KEY + "@") -> if (isH5600(all, key.substringAfter('@'))) out[key] = inEnvelope(value) { days(it.asJsonObject) }
                // The first frame's level: 100 there can be 4 bars or High, so it is none until the next read.
                key.startsWith(SNAPSHOT) -> JsonParser.parseString(value).asJsonObject.let { s ->
                    val name = s["watchName"]?.asString?.takeIf { it.isNotBlank() } ?: deviceName(all, setOf(norm(key.removePrefix(SNAPSHOT))))
                    if (BatteryScale.isH5600(name)) out[key] = s.apply { addProperty("batteryLevel", 0) }.toString()
                }
            }
        }
        return out
    }

    /** One step down, not under 0 (CHG). */
    internal fun lower(percent: Int): Int = BatteryScale.percent((BatteryScale.step(percent) - 1).coerceAtLeast(0))

    private fun history(all: Map<String, String>, watch: String, value: String, out: MutableMap<String, String>) {
        var last: Int? = null
        out["${BatteryHistoryStore.KEY}@$watch"] = inEnvelope(value) { list ->
            JsonArray().apply {
                for (r in list.asJsonArray.map { it.asJsonObject }) {
                    val percent = lower(r["percent"].asInt)
                    last = percent
                    // CHG is no reading, as in WatchBattery.percentOf.
                    if (percent > 0) add(r.apply { addProperty("percent", percent) })
                }
            }
        }
        // A level now at Low or almost empty was there before the update too: told, so that the next read does not tell
        // it. "Watch battery low" at 1 bar is not marked: it was shown as 2 bars and never told, and it is worth telling.
        val now = last ?: return
        if (now <= SoonEmptyAlert.LEVEL_AT) out["${WatchBattery.SOON_ALERTED}@$watch"] = told()
        if (BatteryScale.step(now) <= BatteryScale.LOW) {
            out["${WatchBattery.ALERTED}@$watch"] = told()
            val health = HealthProvider.KEY + watch
            all[health]?.let { s -> out[health] = JsonParser.parseString(s).asJsonObject.apply { addProperty("batteryAlerted", true) }.toString() }
        }
    }

    /** A day's levels and the roll-up's floor; the drain is a difference and stays. */
    private fun days(s: JsonObject): JsonObject {
        s["days"]?.asJsonArray?.map { it.asJsonObject }?.forEach { d ->
            for (f in listOf("first", "last", "min", "max")) d[f]?.takeIf { !it.isJsonNull }?.let { v ->
                lower(v.asInt).let { if (it > 0) d.addProperty(f, it) else d.remove(f) }
            }
        }
        s["floor"]?.takeIf { !it.isJsonNull }?.let { s.addProperty("floor", lower(it.asInt)) }
        return s
    }

    /** [value] as [io.github.excusemi.pulsesquared.watch.WatchStore] keeps it (the text "v" with its time) with its content changed. */
    private fun inEnvelope(value: String, change: (JsonElement) -> JsonElement): String =
        JsonParser.parseString(value).asJsonObject.apply { addProperty("v", change(JsonParser.parseString(this["v"].asString)).toString()) }.toString()

    private fun told() = JsonObject().apply { addProperty("v", "1"); addProperty("at", 0L) }.toString()

    /** By the name kept with the battery, else the one its address says. */
    private fun isH5600(all: Map<String, String>, watch: String): Boolean {
        val kept = all["${WatchBattery.NAME}@$watch"]?.let { runCatching { JsonParser.parseString(it).asJsonObject["v"].asString }.getOrNull() }
        return BatteryScale.isH5600(kept?.takeIf { it.isNotBlank() }
            ?: deviceName(all, all.filter { (k, v) -> k.startsWith(WatchIdentity.KEY) && v == watch }.keys.map { norm(it.removePrefix(WatchIdentity.KEY)) }.toSet() + norm(watch.removePrefix("gshock-"))))
    }

    private fun deviceName(all: Map<String, String>, addresses: Set<String>): String? =
        all.entries.firstOrNull { (k, v) -> k.startsWith(DEVICE_NAME) && v.isNotBlank() && norm(k.removePrefix(DEVICE_NAME)) in addresses }?.value

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()
}
