package io.github.excusemi.pulsesquared.providers.builtin.automations

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.SettingWrites
import io.github.excusemi.pulsesquared.di.appEntry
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
import io.github.excusemi.pulsesquared.routine.live.ActionRun
import io.github.excusemi.pulsesquared.routine.live.StepResult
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
    suspend fun write(c: Context, hub: PluginHub, watchKey: String?, values: Map<String, String>, ctx: ActionRun): StepResult {
        val w = watchKey ?: return StepResult.failed(io.github.excusemi.pulsesquared.log.StepReasons.NO_WATCH)
        val watch = WatchId(w)
        if (values.isEmpty()) return StepResult.failed(io.github.excusemi.pulsesquared.log.StepReasons.NO_SETTING_PICKED)
        val catalog = hub.settingCatalog(watch)
        val parsed = LinkedHashMap<String, Any>()
        values.forEach { (key, raw) ->
            val info = catalog.firstOrNull { it.key == key } ?: return StepResult.failed(io.github.excusemi.pulsesquared.log.StepReasons.notOnWatch(key))
            if (raw.isBlank()) return StepResult.failed(io.github.excusemi.pulsesquared.log.StepReasons.noValue(key))
            parsed[key] = AutomationsProvider.parse(info, raw).getOrElse { return StepResult.failed(it.message ?: io.github.excusemi.pulsesquared.log.StepReasons.notAValue(info.label)) }
        }
        // A While routine keeps one of them all the time: this would not stay, so it is not written.
        owned(c, w, values.keys)?.let { (key, name) -> return StepResult.failed(io.github.excusemi.pulsesquared.log.StepReasons.keptBy(key, name)) }
        val checked = when (val chk = WatchSettingRegistry.checkAll(parsed, hub.watchName(watch))) {
            is SettingsCheck.Refused -> return StepResult.failed(chk.message)
            is SettingsCheck.Ok -> chk.values
        }
        // Routines run at night too. In the quiet night the sleep-hours settings (the basic packet 0x13, the heart rate
        // measurement) are held until the night is read and sent once after it; the others are written now ("night
        // write allowed"). The other refusals (the heart rate sensor sets it, a "When" rule owns it) come first.
        val held = NightHold.of(checked, w)
        if (held.isNotEmpty()) {
            if (io.github.excusemi.pulsesquared.hrsensor.HrSensor.refusesPlugin(held.keys)) return StepResult.failed(AppPluginHost.HR_SENSOR)
            io.github.excusemi.pulsesquared.conditions.WhenRunner.refusal(w, held.keys)?.let { return StepResult.failed(it) }
            NightHold.hold(c, w, held)
        }
        val now = checked - held.keys
        val heldWords = if (held.isEmpty()) "" else io.github.excusemi.pulsesquared.routines.SettingValue.group(values.filterKeys { it in held }) + " held until the night is read"
        if (now.isEmpty()) return StepResult.done(heldWords)
        AppPluginHost.refusedAtRun(now.keys, w)?.let { return StepResult.failed(it.message) }
        if (now.keys.any { it in FacePin.KEYS } && FacePin.holds(FacePin.until.value, System.currentTimeMillis())) return StepResult.failed(io.github.excusemi.pulsesquared.log.StepReasons.FACE_PINNED)
        val keys = now.keys.sorted().joinToString("+")
        val sent = java.util.concurrent.atomic.AtomicReference<Map<String, Any>>(emptyMap())
        val r = hub.scheduler.submit(CommandScheduler.HOST, watch, Delivery.NextConnection(key = "automation.setting.$keys"), "settings $keys", timeoutMs = 60_000,
            request = EventKind.WATCH_SETTING_CHANGE_REQUESTED, fields = RecentWords.settingFields(now),
            reason = "Routine ${ctx.routine}", causedBy = ctx.causedBy, actor = Actor.app("Automations"),
            // Only what reached the watch now is its new value: not one kept for the next connection, held for the night or by a busy watch.
            after = { res, req -> sent.get().takeIf { WatchFacts.writtenNow(res) && it.isNotEmpty() }?.let { WatchFacts.settingsWritten(w, it, req?.id) } }) {
            // Sent at a next connection that falls in the quiet night: the sleep-hours ones are held then too.
            val later = NightHold.of(now, w)
            if (later.isNotEmpty()) NightHold.hold(c, w, later)
            val rest = now - later.keys
            sent.set(emptyMap())
            if (rest.isEmpty()) PluginResult.Ok(io.github.excusemi.pulsesquared.plugin.api.Delivered.NOW)
            else (AppPluginHost.refusedAtRun(rest.keys, w) ?: SettingWrites.during(rest.keys) { hub.writeSettings("Automations", watch, rest) })
                .also { if (WatchFacts.writtenNow(it)) sent.set(rest) }
        }
        return when (r) {
            is PluginResult.Ok -> StepResult.done(io.github.excusemi.pulsesquared.routines.SettingValue.group(values.filterKeys { it in now }) + " (stays)" +
                (if (r.value == io.github.excusemi.pulsesquared.plugin.api.Delivered.NOW) "" else ", at the next connection") +
                (if (heldWords.isEmpty()) "" else "; $heldWords"))
            is PluginResult.Failed -> StepResult.failed(r.message)
        }
    }

    /**
     * A routine's settings the quiet night holds: the sleep-hours ones ([io.github.excusemi.pulsesquared.utils.NightGuard.guarded])
     * while the night guard holds them on the watch; they go into the waiting changes and are sent once after the night read.
     */
    object NightHold {
        /** The values of [values] the quiet night holds on [watch] now; none by day. */
        fun of(values: Map<String, Any>, watch: String): Map<String, Any> {
            val guarded = values.filterKeys { it in io.github.excusemi.pulsesquared.utils.NightGuard.guarded }
            if (guarded.isEmpty()) return emptyMap()
            io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(guarded.keys, watch) ?: return emptyMap()
            return guarded
        }

        /** Keeps [values] for [watch] until the night is read ([io.github.excusemi.pulsesquared.catalog.SettingQueue.holdUntilNightRead]). */
        fun hold(c: Context, watch: String, values: Map<String, Any>) {
            val queue = runCatching { c.applicationContext.appEntry().catalog().queue }.getOrNull() ?: return
            values.forEach { (k, v) -> io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(k)?.let { queue.holdUntilNightRead(it, v, watch) } }
        }
    }

    /** The first of [keys] a While routine that is on keeps on [watch], with the routine's name; null when none. */
    fun owned(c: Context, watch: String, keys: Collection<String>): Pair<String, String>? = runCatching {
        val owners = io.github.excusemi.pulsesquared.routines.WhileRules.owners(
            io.github.excusemi.pulsesquared.routines.WhileStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(c)).all(watch))
        keys.firstNotNullOfOrNull { k -> owners[k]?.let { k to it.name } }
    }.getOrNull()
}
