package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.di.appEntry
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.events.UserRequests
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.plugins.WatchFacts
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watchvalues.SettingCheck
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.model.Settings
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.Key
import org.avmedia.gshockapi.driver.Keys

/**
 * Reads and writes catalog settings where they live: coded settings through [WatchSettingsAccess] (read, change the
 * decoded bytes, write, read back), classic settings through the watch's settings, phone values in local storage.
 */
@Singleton
class CatalogStore @Inject constructor(
    private val access: WatchSettingsAccess,
    private val api: GShockRepository,
    private val actions: ActionContainer,
    @param:ApplicationContext private val context: Context,
) {
    /**
     * The values of [settings] as last read from the watch the app shows (the connected one, else the last one): by a
     * screen since the app started ([SeenSettings]) or kept for the plugins
     * ([io.github.excusemi.pulsesquared.plugins.WatchValuesHost.kept]), and when the newest of them was read; nothing for
     * a watch never read. Only shown, never written. No watch is asked: a page shows these at once, before its read.
     */
    fun cached(settings: List<CatalogSetting>): Pair<Map<String, Any>, Long?> = cached(context, settings)

    /** The values of [settings]; null for one that was not read. Each code is read once; coded ones through [WatchSettingsAccess.readSettings]. */
    suspend fun read(settings: List<CatalogSetting>): Map<String, Any?> {
        // The watch read, taken now: its values are its own state, whichever watch is focused when the read ends.
        val watch = watchKeyOf(targetAddress())
        val since = SettingWrites.clock()
        val out = LinkedHashMap<String, Any?>()
        val coded = settings.mapNotNull { s -> (s.source as? Source.Coded)?.let { WatchSettingRegistry.find(it.key) } }
        val codedValues = if (coded.isEmpty()) emptyMap() else access.readSettings(coded)
        runCatching { io.github.excusemi.pulsesquared.watchvalues.WristSettingsLog.read(watch, codedValues) }
        var classic: Settings? = null
        for (s in settings) {
            out[s.id] = when (val src = s.source) {
                is Source.Coded -> codedValues[src.key]
                is Source.Classic -> {
                    val viaDriver = ClassicViaDriver.read(s) { access.driverGet(it) }
                    if (viaDriver !== ClassicViaDriver.Elsewhere) viaDriver else {
                        if (classic == null) classic = runCatching { api.getSettings() }.getOrNull()
                        classic?.let { classicValue(it, src.field) }
                    }
                }
                is Source.Phone -> when (src.key) {
                    PhoneKey.TIME_ADJUSTMENT_NOTIFY -> LocalDataStorage.getTimeAdjustmentNotification(context)
                    PhoneKey.FINE_ADJUSTMENT -> LocalDataStorage.getFineTimeAdjustment(context)
                    PhoneKey.HR_SENSOR -> io.github.excusemi.pulsesquared.hrsensor.HrSensor.modeFor(context, codedValues[io.github.excusemi.pulsesquared.hrsensor.HrSensor.KEY])
                    PhoneKey.LINK_IDLE_AFTER_TRANSFER -> io.github.excusemi.pulsesquared.session.LinkIdleSetting.get(context)
                }
            }
        }
        // Written while this read ran: what was read may be the value of before it. The written one counts, and it is no change on the watch.
        val written = settings.mapNotNull { s -> WatchFacts.writtenSince(watch, s.id, since)?.let { s.id to it } }.toMap()
        out.putAll(written)
        SeenSettings.shared.seen(watch, out.filterKeys { id -> settings.first { it.id == id }.source !is Source.Phone })
        // Every catalogue setting's value is state: what the context does not hold yet is a WATCH_SETTING_CHANGED.
        runCatching { WatchFacts.settingsSeen(watch, out - written.keys, appKept = settings.filter { it.source is Source.Phone }.map { it.id }.toSet()) }
        return out
    }

    /**
     * Writes [value] to [setting] for the person's tap; checked against the codec first, so a wrong value never reaches
     * the watch. A watch setting is a request of the person (actor USER, reason "user") and its result.
     */
    suspend fun write(setting: CatalogSetting, value: Any): WriteOutcome {
        val key = when (val src = setting.source) {
            is Source.Coded -> src.key
            is Source.Classic -> setting.id
            // A setting of the phone: nothing goes to the watch.
            is Source.Phone -> return writeNow(setting, value)
        }
        // The watch of the tap, taken now: the write goes to it on its own link, its facts are its own.
        val address = targetAddress()
        // The person's tap goes to a watch in a measurement or exercise screen too (said once here); a watch busy until
        // its next link (reason 4) refuses writes, so there it waits as before.
        val through = WatchBusyGate.shared.measuring(watchKeyOf(address))
        if (through) {
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Settings: ${setting.id} written although ${org.avmedia.gshockapi.io.WatchQuiet.BUSY}: the person's tap goes through [${watchKeyOf(address)}]")
        } else busyHold(address, setting, value)?.let { return it }
        return kotlinx.coroutines.withContext(if (through) org.avmedia.gshockapi.io.WatchQuiet.Through("the person's tap") else kotlin.coroutines.EmptyCoroutineContext) { onWatchOrFail(address) {
            UserRequests.run(
                EventKind.WATCH_SETTING_CHANGE_REQUESTED, RecentWords.settingFields(mapOf(key to value)), ::outcomeOf,
                after = { request, answer ->
                    if (answer == WriteOutcome.Done) { SeenSettings.shared.seen(watchKeyOf(address), mapOf(setting.id to value)); WatchFacts.settingsWritten(watchKeyOf(address), mapOf(setting.id to value), request?.id); SettingWrites.wrote(watchKeyOf(address), setting.id) }
                },
            ) { writeNow(setting, value) }
        } }.also { if (through) queue.afterThrough(watchKeyOf(address), setting.id, it) }
    }

    /**
     * Writes [value] to [setting] for the app itself (not a tap): the request and the WATCH_SETTING_CHANGED after it
     * carry [actor] and [reason], so a plugin can tell the app's own change from the person's. Waits while a plugin's
     * write of the same setting runs ([SettingWrites]). The heart rate measurement is refused inside the night window
     * ([io.github.excusemi.pulsesquared.utils.NightGuard]): a request with that reason as its result. Every other
     * guarded setting is refused there too, without a request: not kept, never written later ([NightRefusals]).
     */
    suspend fun writeForApp(setting: CatalogSetting, value: Any, actor: io.github.excusemi.pulsesquared.events.Actor, reason: String, holdAtNight: Boolean = false): WriteOutcome {
        val key = (setting.source as? Source.Coded)?.key ?: setting.id
        // The watch, taken before the wait: a write that waits on a plugin's is never sent to a watch focused meanwhile.
        val address = targetAddress()
        val watch = watchKeyOf(address)
        val since = SettingWrites.clock()
        if (holdAtNight) {
            nightHold(watch, listOf(setting to value))?.let { return it }
            // Written now: a value held for the night before is over (it would go out after the night read otherwise).
            return writeForApp(setting, value, actor, reason).also { if (it == WriteOutcome.Done) queue.clearFor(watch, setting.id) }
        }
        if (setting.id != io.github.excusemi.pulsesquared.utils.NightGuard.SETTING) {
            io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(setOf(setting.id), watch)?.let { why ->
                NightRefusals.refused(watch, setting.id, why)
                return WriteOutcome.Failed(why)
            }
        }
        busyHold(address, setting, value, auto = true)?.let { return it }
        SettingWrites.awaitIdle(key)
        return SettingWrites.during(setOf(key)) {
            onWatchOrFail(address) {
                UserRequests.run(
                    EventKind.WATCH_SETTING_CHANGE_REQUESTED, RecentWords.settingFields(mapOf(key to value)), ::outcomeOf,
                    after = { request, answer ->
                        if (answer == WriteOutcome.Done) { SeenSettings.shared.seen(watchKeyOf(address), mapOf(setting.id to value)); WatchFacts.settingsWritten(watchKeyOf(address), mapOf(setting.id to value), request?.id, reason); SettingWrites.wrote(watchKeyOf(address), setting.id) }
                    },
                    actor = actor, reason = reason,
                ) { io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(setOf(setting.id), watchKeyOf(address))?.let { WriteOutcome.Failed(it) } ?: writeNow(setting, value) }
            }
        }.let { busyMeanwhile(address, setting, value, since, it) }
    }

    /**
     * [writeForApp] for several settings changed by one decision: the coded settings that share a packet go out as ONE
     * write of it (0x13 carries auto light, light duration and more and is written whole by each), every other one on
     * its own. The night guard refuses the shared packet as a whole. The outcome by setting id.
     */
    suspend fun writeAllForApp(values: List<Pair<CatalogSetting, Any>>, actor: io.github.excusemi.pulsesquared.events.Actor, reason: String, holdAtNight: Boolean = false): Map<String, WriteOutcome> {
        val out = LinkedHashMap<String, WriteOutcome>()
        val codeOf = values.associate { (s, _) -> s.id to (s.source as? Source.Coded)?.let { WatchSettingRegistry.find(it.key) }?.code }
        val groups = values.filter { codeOf[it.first.id] != null }.groupBy { codeOf.getValue(it.first.id) }.filterValues { it.size > 1 }
        val together = groups.values.flatten().map { it.first.id }.toSet()
        for ((s, v) in values) if (s.id !in together) out[s.id] = writeForApp(s, v, actor, reason, holdAtNight)
        for (group in groups.values) {
            val watch = watchKeyOf(targetAddress())
            val held = if (holdAtNight) nightHold(watch, group) else null
            out += held?.let { h -> group.associate { it.first.id to h } } ?: writeTogetherForApp(group, actor, reason).also { r ->
                if (holdAtNight) r.filterValues { it == WriteOutcome.Done }.keys.forEach { queue.clearFor(watch, it) }
            }
        }
        return values.associate { (s, _) -> s.id to out.getValue(s.id) }
    }

    /** One read of the watch's Bluetooth settings (0x11) for the log, after a reset; a read only, nothing is written. */
    suspend fun logBluetoothSettings() {
        val frame = access.read(0x11, fresh = true)
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Watch,
            "After the reset the watch's Bluetooth settings (0x11) are " + (frame?.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) } ?: "not answered"))
    }

    /**
     * Writes the choices per alert ([hex]: bytes 2 to 5 of 0x42, as [io.github.excusemi.pulsesquared.watchreset.WatchResets.alertsOf]
     * gave them) to the watch the running work is for: the checked write of the alert page, the modes left as they are.
     */
    suspend fun writeAlertChoices(hex: String): WriteOutcome {
        val bytes = runCatching { hex.chunked(2).map { it.toInt(16).toByte() } }.getOrNull()?.takeIf { it.size == 4 } ?: return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        val codec = org.avmedia.gshockapi.io.NotificationSoundCodec
        return outcome(access.update(codec.CODE, codec.SOUND_MASK_BYTES + codec.VIBRATION_MASK_BYTES, { f -> f.copyOf().also { n -> bytes.forEachIndexed { i, b -> n[i + 2] = b } } }))
    }

    /**
     * A routine's write of [values] to [watch] while the quiet night holds them (the sleep-hours packet 0x13, the heart
     * rate measurement: a write there can cost the night's sleep record): kept and sent once after the night is read
     * ([SettingQueue.holdUntilNightRead]), [WriteOutcome.Waiting]. Null: written now (by day, or settings outside the
     * sleep hours, whose night write is allowed and logged).
     */
    private fun nightHold(watch: String, values: List<Pair<CatalogSetting, Any>>): WriteOutcome? {
        val guarded = values.filter { it.first.id in io.github.excusemi.pulsesquared.utils.NightGuard.guarded }
        if (guarded.isEmpty() || watch.isBlank()) return null
        io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(guarded.map { it.first.id }, watch) ?: return null
        // A setting the queue cannot keep (a phone one): refused as before, never written later.
        if (guarded.any { (s, _) -> !SettingQueue.queues(s) }) return null
        guarded.forEach { (s, v) -> queue.holdUntilNightRead(s, v, watch) }
        return WriteOutcome.Waiting
    }

    private suspend fun writeTogetherForApp(values: List<Pair<CatalogSetting, Any>>, actor: io.github.excusemi.pulsesquared.events.Actor, reason: String): Map<String, WriteOutcome> {
        val ids = values.map { it.first.id }
        fun all(o: WriteOutcome) = ids.associateWith { o }
        val address = targetAddress()
        val watch = watchKeyOf(address)
        val since = SettingWrites.clock()
        val guarded = ids.filter { it != io.github.excusemi.pulsesquared.utils.NightGuard.SETTING }.toSet()
        io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(guarded, watch)?.let { why ->
            ids.forEach { NightRefusals.refused(watch, it, why) }
            return all(WriteOutcome.Failed(why))
        }
        // The watch asks not to be changed: each waits in the queue, as a single write does.
        if (queue.busyHolds(watch)) return values.associate { (s, v) -> s.id to (busyHold(address, s, v, auto = true) ?: writeForApp(s, v, actor, reason)) }
        val checked = ArrayList<Pair<io.github.excusemi.pulsesquared.watchvalues.WatchSetting, Any>>()
        for ((s, v) in values) {
            val reg = WatchSettingRegistry.find((s.source as Source.Coded).key) ?: return all(WriteOutcome.Failed(SettingReasons.UNKNOWN_SETTING))
            when (val c = WatchSettingRegistry.check(reg, v, io.github.excusemi.pulsesquared.data.repository.Watches.nameOf(address))) {
                is SettingCheck.Refused -> return all(WriteOutcome.Failed(SettingReasons.NOT_TAKEN)).also { timber.log.Timber.w("${s.id}: not taken: ${c.reason}") }
                is SettingCheck.Ok -> checked += reg to c.value
            }
        }
        val keys = checked.map { it.first.key }.toSet()
        keys.forEach { SettingWrites.awaitIdle(it) }
        val outcome = SettingWrites.during(keys) {
            onWatchOrFail(address) {
                UserRequests.run(
                    EventKind.WATCH_SETTING_CHANGE_REQUESTED, RecentWords.settingFields(checked.associate { (r, v) -> r.key to v }), ::outcomeOf,
                    after = { request, answer ->
                        if (answer == WriteOutcome.Done) { SeenSettings.shared.seen(watch, values.associate { (s, v) -> s.id to v }); WatchFacts.settingsWritten(watch, values.associate { (s, v) -> s.id to v }, request?.id, reason); values.forEach { (s, _) -> SettingWrites.wrote(watch, s.id) } }
                    },
                    actor = actor, reason = reason,
                ) {
                    io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(ids, watch)?.let { WriteOutcome.Failed(it) } ?: access.writeTogether(checked).also { r ->
                        for ((reg, v) in checked) {
                            io.github.excusemi.pulsesquared.watchvalues.WristSettingsLog.written(reg.key, v, r)
                        }
                        values.forEach { (s, _) -> lastResults[s.id] = r }
                    }.let(::outcome)
                }
            }
        }
        return values.associate { (s, v) -> s.id to busyMeanwhile(address, s, v, since, outcome) }
    }

    /**
     * The one gate of the app's catalog writes: while the watch [address] asks not to be changed
     * ([WatchBusyGate]), [value] for [setting] waits as a waiting change ([SettingQueue.holdFor]) and is sent when the
     * watch allows it again. Null: written now.
     */
    private fun busyHold(address: String, setting: CatalogSetting, value: Any, auto: Boolean = false): WriteOutcome? =
        if (queue.holdFor(watchKeyOf(address), setting, value, auto)) WriteOutcome.Waiting else null

    /**
     * [out] of the app's own write of [value] to [setting]. The watch began asking not to be changed while the write
     * waited for its turn (12-31: a face chosen a second before): it waits as one asked during the hold does
     * ([busyHold]), so it goes out when the watch is free, on this link too. Not when a newer change of it came since
     * the write was asked ([since]): that one counts, and this one is over (Waiting, so nobody tries it again).
     */
    private fun busyMeanwhile(address: String, setting: CatalogSetting, value: Any, since: Long, out: WriteOutcome): WriteOutcome =
        if (out is WriteOutcome.Failed && out.reason == SettingReasons.WATCH_ASKS_WAIT && queue.holdAsked(watchKeyOf(address), setting, value, since)) WriteOutcome.Waiting else out

    /**
     * The watch a read or write is for, taken when it is asked: the one the running work is for
     * ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]), else (a person's tap) the watch the screens show
     * ([io.github.excusemi.pulsesquared.session.ScreenWatch]): the opened one, never another connected watch.
     */
    private fun targetAddress(): String =
        io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address()

    /** The key of the watch [address] ("" none). */
    private fun watchKeyOf(address: String): String =
        if (address.isBlank()) runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }.getOrDefault("") else io.github.excusemi.pulsesquared.watch.WatchIds.of(address)

    /** [block] as the work of [address] (on its own link); without its link now, nothing is changed. */
    private suspend fun onWatchOrFail(address: String, block: suspend () -> WriteOutcome): WriteOutcome =
        api.onWatch(address) { block() } ?: WriteOutcome.Failed(SettingReasons.NO_ANSWER_UNCHANGED).also {
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Settings: a change for ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: address} was not written, the watch has no link now")
        }

    private suspend fun writeNow(setting: CatalogSetting, value: Any): WriteOutcome = when (val src = setting.source) {
        is Source.Coded -> {
            val reg = WatchSettingRegistry.find(src.key) ?: return WriteOutcome.Failed(SettingReasons.UNKNOWN_SETTING)
            when (val c = WatchSettingRegistry.check(reg, value, io.github.excusemi.pulsesquared.data.repository.Watches.name())) {
                is SettingCheck.Refused -> WriteOutcome.Failed(SettingReasons.NOT_TAKEN).also { timber.log.Timber.w("${setting.id}: not taken: ${c.reason}") }
                is SettingCheck.Ok -> access.write(reg, c.value).also {
                    io.github.excusemi.pulsesquared.watchvalues.WristSettingsLog.written(reg.key, c.value, it)
                    lastResults[setting.id] = it
                }.let(::outcome)
            }
        }
        is Source.Classic -> ClassicViaDriver.write(setting, value) { k, v -> access.driverSet(k, v) } ?: run {
            val current = runCatching { api.getSettings() }.getOrNull() ?: return WriteOutcome.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
            val changed = withClassic(current.copy(), src.field, value) ?: return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
            val action = actions.getAction(ActionContainer.SetSettingsAction::class.java)
            if (action.runWithSettings(context, changed)) WriteOutcome.Done else WriteOutcome.Failed(SettingReasons.NOT_TAKEN_BY_WATCH)
        }
        is Source.Phone -> {
            when (src.key) {
                PhoneKey.TIME_ADJUSTMENT_NOTIFY -> LocalDataStorage.setTimeAdjustmentNotification(context, value as Boolean)
                PhoneKey.FINE_ADJUSTMENT -> LocalDataStorage.setFineTimeAdjustment(context, (value as Number).toInt())
                PhoneKey.HR_SENSOR -> io.github.excusemi.pulsesquared.hrsensor.HrSensor.choose(context, value.toString())
                PhoneKey.LINK_IDLE_AFTER_TRANSFER -> io.github.excusemi.pulsesquared.session.LinkIdleSetting.set(context, value.toString())
            }
            WriteOutcome.Done
        }
    }

    private val lastResults = java.util.concurrent.ConcurrentHashMap<String, SettingWriteResult>()

    /** How the last coded write of [id] ended on the watch (confirmed, sent without result, refused), taken once; null when none. */
    fun takeResult(id: String): SettingWriteResult? = lastResults.remove(id)

    /** The check after each watch setting write ([WatchSettingsAccess.readBack]). */
    val readBack: io.github.excusemi.pulsesquared.watchvalues.SettingReadBack get() = access.readBack

    /**
     * The person's changes that wait for the watch, per watch ([SettingQueue]); written through [write] at the next
     * connection.
     */
    val queue: SettingQueue by lazy {
        SettingQueue(
            WaitingStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)), ::read, ::write,
            watch = {
                io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.connectedKey(
                    io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live, io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context))
            },
            connected = { io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live != null },
            busy = { busy },
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            busyGate = WatchBusyGate.shared,
        ).also { q ->
            // The watch's alarm list waits for the watch as the settings do.
            q.register(io.github.excusemi.pulsesquared.ui.alarms.WatchAlarms.QUEUE_ID, SettingQueue.Value { v ->
                dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.WatchEntry::class.java)
                    .alarms().writeQueued(v)
            })
            // The world time cities picked for the watch, as the alarm list.
            q.register(io.github.excusemi.pulsesquared.worldtime.WorldTime.QUEUE_ID, SettingQueue.Value { v ->
                io.github.excusemi.pulsesquared.worldtime.WorldTime.writeQueued(context, v)
            })
            // The watch's functions (its mode list), the whole list as one value.
            q.register(io.github.excusemi.pulsesquared.watchmodes.WatchModes.QUEUE_ID, SettingQueue.Value { v ->
                io.github.excusemi.pulsesquared.watchmodes.WatchModes.writeQueued(context, access, v)
            })
            // The screens of each workout (its screen list and measurement screen items), one value per activity.
            for (activity in io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreens.ACTIVITIES) {
                q.register(io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreens.queueId(activity), SettingQueue.Value { v ->
                    io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreens.writeQueued(context, access, activity, v)
                })
            }
            // The names of the Interval timer's five timers, one value per timer.
            for (n in 1..org.avmedia.gshockapi.io.TimerNameCodec.TIMERS) {
                q.register(io.github.excusemi.pulsesquared.ui.watchhealth.TimerNames.queueId(n), SettingQueue.Value { v ->
                    io.github.excusemi.pulsesquared.ui.watchhealth.TimerNames.writeQueued(context, access, n, v)
                })
            }
        }
    }

    /** Nothing to save while a LifeLog or workout transfer runs on the same link. */
    val busy: Boolean get() = access.isBusy

    companion object {
        /** [CatalogStore.cached] without the store, for a screen that only shows a kept value (the Watch tab's Timer row). */
        fun cached(context: Context, settings: List<CatalogSetting>): Pair<Map<String, Any>, Long?> = runCatching {
            val key = io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context).takeIf { it.isNotBlank() } ?: return@runCatching emptyMap<String, Any>() to null
            val kept = context.appEntry().pluginHub().values.kept(io.github.excusemi.pulsesquared.plugin.api.WatchId(key))
            val keys = settings.filter { it.source !is Source.Phone }.associate { it.id to CatalogValues.keyOf(it) }
            SeenSettings.shared.over(key, keys.keys,
                keys.mapNotNull { (id, k) -> kept.values[k]?.let { id to (it to (kept.readAtMillis[k] ?: 0L)) } }.toMap())
                .let { (values, at) -> withSensor(context, key, settings, values) to at }
        }.getOrDefault(emptyMap<String, Any>() to null)

        /** [values] with the heart rate sensor's choice for [watch], which the app keeps itself: shown beside the others, not "Not set". */
        internal fun withSensor(context: Context, watch: String, settings: List<CatalogSetting>, values: Map<String, Any>): Map<String, Any> {
            val sensor = settings.firstOrNull { (it.source as? Source.Phone)?.key == PhoneKey.HR_SENSOR } ?: return values
            return io.github.excusemi.pulsesquared.hrsensor.HrSensor.keptFor(context, watch)?.let { values + (sensor.id to it) } ?: values
        }

        fun outcomeOf(w: WriteOutcome): Outcome = when (w) {
            WriteOutcome.Done -> Outcome(OutcomeStatus.OK)
            is WriteOutcome.Failed -> Outcome(OutcomeStatus.FAILED, why = w.reason)
            // Never the answer of a write here: the queue writes it later through [write].
            WriteOutcome.Waiting -> Outcome(OutcomeStatus.FAILED, why = SettingReasons.WRITE_FAILED)
        }

        fun outcome(r: SettingWriteResult): WriteOutcome = when (r) {
            // Unconfirmed: the read-back decides later and reports only a value the watch did not keep.
            SettingWriteResult.Done, SettingWriteResult.Written, SettingWriteResult.Unconfirmed, SettingWriteResult.Unchanged -> WriteOutcome.Done
            is SettingWriteResult.Failed -> WriteOutcome.Failed(r.message)
        }

        fun classicValue(s: Settings, f: ClassicField): Any? = when (f) {
            ClassicField.LANGUAGE -> s.language.ifBlank { null }
            ClassicField.TIME_FORMAT -> s.timeFormat.ifBlank { null }
            ClassicField.DATE_FORMAT -> s.dateFormat.ifBlank { null }
            ClassicField.BUTTON_TONE -> s.buttonTone
            ClassicField.KEY_VIBRATION -> s.keyVibration
            ClassicField.AUTO_LIGHT -> s.autoLight
            ClassicField.LIGHT_DURATION -> s.lightDuration.ifBlank { null }
            ClassicField.POWER_SAVING -> s.powerSavingMode
            ClassicField.FONT -> s.font.ifBlank { null }
            ClassicField.TIME_ADJUSTMENT -> s.timeAdjustment
            ClassicField.ADJUSTMENT_MINUTES -> s.adjustmentTimeMinutes
            ClassicField.DO_NOT_DISTURB -> s.DnD
        }

        fun withClassic(s: Settings, f: ClassicField, v: Any): Settings? = runCatching {
            when (f) {
                ClassicField.LANGUAGE -> s.language = v as String
                ClassicField.TIME_FORMAT -> s.timeFormat = v as String
                ClassicField.DATE_FORMAT -> s.dateFormat = v as String
                ClassicField.BUTTON_TONE -> s.buttonTone = v as Boolean
                ClassicField.KEY_VIBRATION -> s.keyVibration = v as Boolean
                ClassicField.AUTO_LIGHT -> s.autoLight = v as Boolean
                ClassicField.LIGHT_DURATION -> s.lightDuration = v as String
                ClassicField.POWER_SAVING -> s.powerSavingMode = v as Boolean
                ClassicField.FONT -> s.font = v as String
                ClassicField.TIME_ADJUSTMENT -> s.timeAdjustment = v as Boolean
                ClassicField.ADJUSTMENT_MINUTES -> s.adjustmentTimeMinutes = (v as Number).toInt()
                ClassicField.DO_NOT_DISTURB -> s.DnD = v as Boolean
            }
            s
        }.getOrNull()
    }
}

/**
 * The classic settings of a watch with a data-file driver, through the driver's key of their field
 * ([ClassicField.driverKey]) over the same checked reads and write as the coded settings. A watch without a driver, a
 * field without a key, or a key the driver gives only on the link (needs the link engine) go [Elsewhere]: the
 * classic settings' own path. Android-free.
 */
object ClassicViaDriver {
    /** Not through the driver: the caller's classic path. */
    object Elsewhere

    /** The driver's value of [s]: a choice's word ("MM:DD" is `mm_dd`, "Standard" is `standard`), else as it is. */
    fun toDriver(s: CatalogSetting, value: Any): Any = if (s.control is Control.Choice) Keys.word(value.toString()) else value

    /** [value] of the driver as the catalog shows [s]; null for a choice it does not have. */
    fun fromDriver(s: CatalogSetting, value: Any): Any? = when (val c = s.control) {
        is Control.Choice -> c.values.firstOrNull { toDriver(s, it) == value }
        else -> value
    }

    private fun keyOf(s: CatalogSetting): Key<Any>? {
        @Suppress("UNCHECKED_CAST")
        return ((s.source as? Source.Classic)?.field?.driverKey ?: return null) as Key<Any>
    }

    /** The value of [s] through [get] (the driver's get); null when not read; [Elsewhere] when the driver does not take it. */
    suspend fun read(s: CatalogSetting, get: suspend (Key<Any>) -> DriverResult<Any>?): Any? {
        val key = keyOf(s) ?: return Elsewhere
        return when (val r = get(key)) {
            null, is DriverResult.Unsupported -> Elsewhere
            is DriverResult.Ok -> fromDriver(s, r.value)
            else -> null
        }
    }

    /** Writes [value] to [s] through [set] (the driver's checked set); null when the driver does not take it. */
    suspend fun write(s: CatalogSetting, value: Any, set: suspend (Key<Any>, Any) -> DriverResult<Unit>?): WriteOutcome? {
        val key = keyOf(s) ?: return null
        return when (val r = set(key, toDriver(s, value))) {
            null, is DriverResult.Unsupported -> null
            // Unconfirmed: the write went out, the read-back did not answer; the next read shows what the watch kept.
            is DriverResult.Ok, is DriverResult.Unconfirmed -> WriteOutcome.Done
            is DriverResult.Failed -> WriteOutcome.Failed(r.message)
        }
    }
}
