package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.readsThroughWatch
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.HistoryMapper
import io.github.excusemi.pulsesquared.history.WorkoutStore
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.log.RecentStepsMark
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal suspend fun PluginHub.onHealthRead(of: String) {
    val key = of.takeIf { it.isNotBlank() } ?: return
    val data = H5600Session.dataOf(key)
    // The plugins read the stored history: wait until this read is in it, else its new hours come one read late.
    io.github.excusemi.pulsesquared.history.HistoryStore.settled()
    runCatching {
        val batch = HistoryMapper.map(data)
        val dates = (batch.days.map { it.date } + batch.hours.map { it.date } + batch.nights.map { it.date } + batch.hrSlots.map { it.date } + batch.spo2.map { it.date })
            .mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
        val kinds = buildSet<DataKind<*>> {
            if (batch.days.isNotEmpty()) add(DataKind.Days)
            if (batch.hours.isNotEmpty()) add(DataKind.Hours)
            if (batch.hrSlots.isNotEmpty()) add(DataKind.HeartRate)
            if (batch.nights.isNotEmpty()) add(DataKind.Nights)
            if (batch.spo2.isNotEmpty()) add(DataKind.Oxygen)
        }
        val range = HistoryRange.days(dates.minOrNull() ?: LocalDate.now(), dates.maxOrNull() ?: LocalDate.now())
        runtime.dispatch(WatchEvent.HealthRead(WatchId(key), range, kinds))
        run {
            // Which watch's data went to Health Connect (it de-duplicates per app, not per watch).
            val hc = PluginWatches.on(context, io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.ID, key)
            AppLog.log(LogSource.App, "Health read of $key (${kinds.joinToString { it.javaClass.simpleName }} $range): ${if (hc) "to" else "not to"} Health Connect")
        }
    }.onFailure { AppLog.failure(LogSource.App, "Plugins: the health read event failed", it) }
    readValues(ValueCause.HEALTH_READ, liveAddressOf(key))
}

/**
 * The phone's GPS session as live events ([io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents]), in the
 * one event order; only plugins that declared [io.github.excusemi.pulsesquared.plugin.api.DataUse.WORKOUT_LOCATION] get them.
 */
internal fun PluginHub.liveWorkoutEvents() {
    val feed = io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents(
        watchKey = { k -> io.github.excusemi.pulsesquared.history.RouteHistory.keyOf(k) { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) } },
        sink = { e -> post { runtime.dispatch(e) } },
    )
    io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents.current = feed
    scope.launch {
        io.github.excusemi.pulsesquared.runlocation.PhoneDistance.state.collect { st ->
            runCatching { feed.onState(st) }.onFailure { AppLog.failure(LogSource.App, "Plugins: the live workout event failed", it) }
        }
    }
}

internal suspend fun PluginHub.onWorkoutStored(of: String) {
    val key = of.takeIf { it.isNotBlank() } ?: return
    WorkoutStore.newest(context, key)?.let { runtime.dispatch(WatchEvent.WorkoutStored(WatchId(key), HistoryRecords.workout(it))) }
    readValues(ValueCause.WORKOUT, liveAddressOf(key))
}

/** The address of the watch with key [key] while it has an active session; null otherwise. */
internal fun PluginHub.liveAddressOf(key: String): String? =
    sessionManager.activeAddresses().firstOrNull { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == key }

/**
 * A plugin's [WatchCommand.RefreshValues] for [watch]: joins a read of that watch already asked for (its asker,
 * reason and cause stay), and gives its result. NOT_CONNECTED while [watch] has no Ready session.
 */
internal suspend fun PluginHub.joinValuesRead(watch: WatchId, asker: Actor? = null, reason: String? = null, causedBy: String? = null): WriteResult {
    val address = addressOf(watch) ?: return CommandScheduler.NOT_CONNECTED
    val (d, mine) = synchronized(readLock) {
        pendingRead[watch.key]?.let { it to false } ?: CompletableDeferred<WriteResult>().also { pendingRead[watch.key] = it } to true
    }
    if (mine) post {
        var r: WriteResult = CommandScheduler.NOT_CONNECTED
        try { r = readValuesResult(ValueCause.REQUEST, address, asker, reason, causedBy).second } finally {
            synchronized(readLock) { if (pendingRead[watch.key] === d) pendingRead.remove(watch.key) }
            d.complete(r)
        }
    }
    return d.await()
}

/**
 * Reads the values the active plugins want of the watch [address] and sends them, with the read's result: the
 * watch is named by the caller when the work starts, the read runs on its own link. Null [address]: one watch at a
 * time, the one link (several watches: nothing, no watch named). A watch that is connected is read through the
 * write queue (one exchange at a time); the values that need no watch are read without it.
 */
internal suspend fun PluginHub.readValuesResult(cause: ValueCause, address: String?, asker: Actor? = null, reason: String? = null, causedBy: String? = null): Pair<WatchEvent.ValuesUpdated?, WriteResult> {
    // The health read's own Recent line already named the new steps; taken first so a read that stops early clears it too.
    val skip = if (cause == ValueCause.HEALTH_READ) RecentStepsMark.take() else emptySet()
    if (runtime.states.value.values.none { it == PluginState.Active }) return null to CommandScheduler.DONE
    val key = keyOf(address).takeIf { it.isNotBlank() } ?: return null to CommandScheduler.NOT_CONNECTED
    val w = WatchId(key)
    val wanted = runtime.needs().values
    if (wanted != null && wanted.isEmpty()) return null to CommandScheduler.DONE
    val linked = runCatching { if (address.isNullOrBlank()) api.isConnected() else api.isConnectedTo(address) }.getOrDefault(false)
    // A watch in a measurement or exercise screen is not read (0x28 b8 bit 04): the values kept and the phone's own.
    val measuring = linked && io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.measuring(key)
    if (measuring) io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.held(key, io.github.excusemi.pulsesquared.catalog.WatchBusyGate.VALUES_READ)
    // The quiet night: no automatic read through the watch until the night is read; the kept values and the phone's own.
    val night = if (linked && !measuring) NightValueReads.held(cause, runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(key) }.getOrNull()) else null
    if (night != null) {
        val wanters = asker?.takeIf { it.type == io.github.excusemi.pulsesquared.events.ActorType.PLUGIN }?.let { listOf(it.id) } ?: runtime.wanting()
        NightValueReads.line(key, cause, night, wanters, System.currentTimeMillis())?.let { AppLog.log(LogSource.App, it) }
    }
    val connected = linked && !measuring && night == null
    var event: WatchEvent.ValuesUpdated? = null
    var before: Map<String, Any?> = emptyMap()
    val read: suspend () -> WriteResult = {
        // As the watch's own work: its reads are on its link, whichever watch is focused meanwhile.
        api.onWatch(address.orEmpty()) {
            before = values.kept(w).values
            event = values.read(w, cause, wanted, connected); CommandScheduler.DONE
        } ?: CommandScheduler.NOT_CONNECTED
    }
    // The values that changed are a watch event; a read that changed nothing named adds none.
    val changed: (WriteResult, Event?) -> Unit = { r, req ->
        val f = WatchFacts.valueFields(w.key, before, event?.fresh().orEmpty(), skip)
        if (r is PluginResult.Ok && f.isNotEmpty()) {
            Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch(w.key), f, watch = w.key, causedBy = req?.id)
        }
        // A setting the read found changed, that the app did not write: changed on the watch itself.
        if (r is PluginResult.Ok) WatchFacts.settingsRead(w.key, before, event?.fresh().orEmpty())
    }
    // A Ready session whose link already went (the watch walked away): read without it, no "Sync failed" for it.
    val result = if (readsThroughWatch(isConnected(w), connected)) scheduler.submit(
        CommandScheduler.HOST, w, Delivery.Now, "read values", timeoutMs = 120_000, request = EventKind.WATCH_READ_REQUESTED,
        fields = mapOf("cause" to EventField(cause.name)), reason = reason, causedBy = causedBy, actor = asker, after = changed, work = read,
    )
    else runCatching { read() }.getOrElse {
        // The work that asked is cancelled: that is no failure of the read.
        currentCoroutineContext().ensureActive()
        AppLog.failure(LogSource.App, "Reading the watch values failed", it)
        PluginResult.Failed(FailReason.INTERNAL, it.javaClass.simpleName)
    }.also { r -> changed(r, null) } // read without the watch: those values are state too
    val ev = event ?: return null to result
    runtime.dispatch(ev)
    return ev to result
}
