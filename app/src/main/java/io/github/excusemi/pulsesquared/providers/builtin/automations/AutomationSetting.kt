package io.github.excusemi.pulsesquared.providers.builtin.automations

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.SettingWrites
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugins.AppPluginHost
import io.github.excusemi.pulsesquared.plugins.CommandScheduler
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.WatchFacts
import io.github.excusemi.pulsesquared.providers.core.RunContext
import io.github.excusemi.pulsesquared.providers.core.StepResult
import io.github.excusemi.pulsesquared.watchface.FacePin
import io.github.excusemi.pulsesquared.watchvalues.SettingsCheck
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry

/**
 * The action "Set watch settings": one setting or a group, through the guards every write passes (the settings' own
 * checks, the heart rate sensor, a "When" rule that owns one, the night guard, a pinned watch face, a While routine
 * that keeps one), then the write queue with its busy gate (a watch that asks to wait gets them when it allows it
 * again). Waits for the next connection when the watch is away (one waiting write per group). The values stay: nothing
 * sets them back.
 */
object AutomationSetting {
    /** [values]: catalog id to the value as kept ([io.github.excusemi.pulsesquared.routines.SettingValue]), in order. */
    suspend fun write(c: Context, hub: PluginHub, watchKey: String?, values: Map<String, String>, ctx: RunContext): StepResult {
        val w = watchKey ?: return StepResult.failed("no watch")
        val watch = WatchId(w)
        if (values.isEmpty()) return StepResult.failed("no setting picked")
        val catalog = hub.settingCatalog(watch)
        val parsed = LinkedHashMap<String, Any>()
        values.forEach { (key, raw) ->
            val info = catalog.firstOrNull { it.key == key } ?: return StepResult.failed("$key is not on this watch")
            if (raw.isBlank()) return StepResult.failed("no value picked for $key")
            parsed[key] = AutomationsProvider.parse(info, raw).getOrElse { return StepResult.failed(it.message ?: "not a value of ${info.label}") }
        }
        // A While routine keeps one of them all the time: this would not stay, so it is not written.
        owned(c, w, values.keys)?.let { (key, name) -> return StepResult.failed("$key is set by \"$name\" all the time, so this would not stay") }
        val checked = when (val chk = WatchSettingRegistry.checkAll(parsed, hub.watchName(watch))) {
            is SettingsCheck.Refused -> return StepResult.failed(chk.message)
            is SettingsCheck.Ok -> chk.values
        }
        // Inside the night window (the heart rate sensor's setting too): refused, never written later.
        AppPluginHost.refusedAtRun(checked.keys, w)?.let { return StepResult.failed(it.message) }
        if (checked.keys.any { it in FacePin.KEYS } && FacePin.holds(FacePin.until.value, System.currentTimeMillis())) return StepResult.failed("the watch face is pinned")
        val keys = checked.keys.sorted().joinToString("+")
        val r = hub.scheduler.submit(CommandScheduler.HOST, watch, Delivery.NextConnection(key = "automation.setting.$keys"), "settings $keys", timeoutMs = 60_000,
            request = EventKind.WATCH_SETTING_CHANGE_REQUESTED, fields = RecentWords.settingFields(checked),
            reason = "Automations: ${ctx.trigger}", causedBy = ctx.causedBy, actor = Actor.app("Automations"),
            after = { res, req -> if (res is PluginResult.Ok) WatchFacts.settingsWritten(w, checked, req?.id) }) {
            AppPluginHost.refusedAtRun(checked.keys, w) ?: SettingWrites.during(checked.keys) { hub.writeSettings("Automations", watch, checked) }
        }
        return when (r) {
            is PluginResult.Ok -> StepResult.done(io.github.excusemi.pulsesquared.routines.SettingValue.group(values) + " (stays)" +
                if (r.value == io.github.excusemi.pulsesquared.plugin.api.Delivered.NOW) "" else ", at the next connection")
            is PluginResult.Failed -> StepResult.failed(r.message)
        }
    }

    /** The first of [keys] a While routine that is on keeps on [watch], with the routine's name; null when none. */
    fun owned(c: Context, watch: String, keys: Collection<String>): Pair<String, String>? = runCatching {
        val owners = io.github.excusemi.pulsesquared.routines.WhileRules.owners(
            io.github.excusemi.pulsesquared.routines.WhileStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(c)).all(watch))
        keys.firstNotNullOfOrNull { k -> owners[k]?.let { k to it.name } }
    }.getOrNull()
}
