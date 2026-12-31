package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.FORGET_WAIT_MS
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.data.repository.Watches

/**
 * The addresses that are a watch now: paired ones (also [alsoPaired], Android's associations) and those on a link
 * or a sync visit. Their watches are never listed as removed nor deleted.
 */
internal fun PluginHub.pairedNow(alsoPaired: Collection<String>): List<String> =
    (runCatching { LocalDataStorage.getDeviceAddresses(context) }.getOrDefault(emptyList()) + alsoPaired +
        io.github.excusemi.pulsesquared.watch.PerWatch.live() + io.github.excusemi.pulsesquared.watch.PerWatch.visitingFlow.value)
        .filter { it.isNotBlank() }.distinctBy { it.uppercase() }

internal fun PluginHub.removedData() = io.github.excusemi.pulsesquared.watch.RemovedWatchData(kv, identity)

/**
 * The watches not paired now that still have data here (Watches > Removed watches), newest first. The old address of a
 * watch paired again is no watch of its own: it is listed only while a history file of it holds something. Blocking.
 */
internal fun PluginHub.listRemovedWithData(alsoPaired: Collection<String> = emptyList()): List<io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry> = runCatching {
    val data = removedData()
    val databases = context.databaseList().toList()
    data.list(pairedNow(alsoPaired), databases).filterNot { e ->
        data.joinedAnother(e.id) && runCatching { HistoryDb.countsOf(context, data.historyFiles(e.id, databases)).isEmpty }.getOrDefault(false)
    }
}.getOrElse { AppLog.failure(LogSource.App, "Removed watches: listing them failed", it); emptyList() }

/**
 * What deleting the data of removed watch [id] would take ([forgetWatch]): the history in its own files only (a
 * history that joined the paired watch is not counted), its values and its Home Assistant device. Blocking: it
 * reads the history files. Null when it cannot be counted (the screen then names the kinds only).
 */
internal fun PluginHub.countRemovedKept(id: String, alsoPaired: Collection<String> = emptyList()): io.github.excusemi.pulsesquared.watch.RemovedWatchData.Kept? = runCatching {
    val data = removedData()
    val paired = pairedNow(alsoPaired)
    if (data.isPaired(id, paired)) return@runCatching io.github.excusemi.pulsesquared.watch.RemovedWatchData.Kept()
    val files = data.historyFiles(id, context.databaseList().toList())
    io.github.excusemi.pulsesquared.watch.RemovedWatchData.Kept(HistoryDb.countsOf(context, files), data.keptValues(id, paired), data.hasHomeAssistantDevice(id))
}.getOrElse { AppLog.failure(LogSource.App, "Removed watches: counting the data of $id failed", it); null }

/**
 * The person deleted the data of removed watch [id]: the running plugins are told and handled it first (Home
 * Assistant drops its device), then its history files, every value of it in the app's store (its own, the
 * plugins' per-watch ones, the features', those kept from its addresses, its id marks) go. Health
 * Connect's records stay. Paired again later, it is a new watch. False, deleting nothing, for a paired watch.
 */
internal suspend fun PluginHub.deleteRemovedWatchData(id: String, alsoPaired: Collection<String> = emptyList()): Boolean = withContext(Dispatchers.IO) {
    val data = removedData()
    if (data.isPaired(id, pairedNow(alsoPaired)) || !io.github.excusemi.pulsesquared.watch.RemovedWatchData.ID.matches(id)) {
        AppLog.log(LogSource.App, "Watch data of $id not deleted: it is paired")
        return@withContext false
    }
    val w = WatchId(id)
    scheduler.forget(w)
    // In the plugins' event order: a WatchRemoved just posted (Remove and delete its data) reaches them first.
    val handled = kotlinx.coroutines.CompletableDeferred<List<String>>()
    post { handled.complete(runCatching { runtime.dispatchAndWait(WatchEvent.WatchForgotten(w), FORGET_WAIT_MS) }.getOrDefault(emptyList())) }
    val told = kotlinx.coroutines.withTimeoutOrNull(FORGET_WAIT_MS + 5_000) { handled.await() } ?: emptyList()
    // Checked again: the watch may have been paired while the plugins cleaned up.
    val paired = pairedNow(alsoPaired)
    if (data.isPaired(id, paired)) {
        AppLog.log(LogSource.App, "Watch data of $id not deleted: it was paired meanwhile")
        return@withContext false
    }
    val databases = context.databaseList().toList()
    val files = data.historyFiles(id, databases)
    val bytes = runCatching { HistoryDb.delete(context, id, files) }
        .onFailure { AppLog.failure(LogSource.App, "Watch data of $id: deleting its history failed", it) }.getOrDefault(0L)
    io.github.excusemi.pulsesquared.battery.WatchUse.forget(id)
    io.github.excusemi.pulsesquared.watchreset.WatchResets.forget(id)
    val d = runCatching { data.delete(id, paired) }
        .onFailure { AppLog.failure(LogSource.App, "Watch data of $id: deleting its values failed", it) }.getOrNull()
    runCatching { io.github.excusemi.pulsesquared.widget.HomeWidgetWatch.forget(context, id) }
    AppLog.log(LogSource.App, "Watch data of $id deleted: history ${files.size} file${if (files.size == 1) "" else "s"} (${bytes / 1024} KB), " +
        "${d?.values ?: 0} values, ${d?.pluginValues ?: 0} plugin values, ${d?.featureValues ?: 0} feature values, ${d?.addressValues ?: 0} address values, " +
        "${d?.identity ?: 0} id marks; plugins told: ${told.joinToString().ifEmpty { "none" }}; Health Connect records kept")
    true
}
