package io.github.excusemi.pulsesquared.watchkept

import android.content.Context
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchvalues.WatchCaps
import io.github.excusemi.pulsesquared.watchvalues.WatchDecoders
import org.avmedia.gshockapi.WatchInfo
import org.avmedia.gshockapi.driver.Keys

/** Whether the watch named [name] connects only now and then (all but the H5600 family): its pages show kept values. */
object ShortLink {
    fun of(name: String): Boolean = name.isNotBlank() && !runCatching { WatchInfo.keepsConnection(name) }.getOrDefault(true)
}

/**
 * At each connection of a watch that connects only now and then: its sync is kept, and what its pages show while it is
 * away (alarms, world cities, reminders, the timer) is read and kept ([WatchKeptStore]). Each read by itself: one that
 * fails leaves the others and the older kept value. Logged in one line.
 */
object ClassicRead {
    suspend fun run(context: Context, api: GShockRepository, address: String, name: String, now: () -> Long = System::currentTimeMillis) {
        if (address.isBlank()) return
        // The read watch's own model (its own link), never the focused watch's: a watch that keeps its link is never read here.
        val link = io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.info ?: return
        if (name.isBlank() || link.keepsConnection) return
        val info = link.info
        io.github.excusemi.pulsesquared.sync.SyncVisits.recordSync(address, now())
        val store = WatchKeptStore(AppStores.LocalKeyValueStore(context.applicationContext))
        val read = mutableListOf<String>()
        if (WatchCaps.has(Keys.ALARMS, name) { info.alarmCount > 0 }) step("alarms", read) {
            val count = WatchCaps.alarmCount(name) { info.alarmCount }
            val old = store.load(address)?.alarms.orEmpty()
            store.alarms(address, api.getAlarms().take(count).mapIndexed { i, a -> KeptAlarm(a.hour, a.minute, a.enabled, old.getOrNull(i)?.name) })
        }
        if (WatchCaps.has(Keys.worldCity(0), name) { info.hasWorldCities }) step("cities", read) {
            val clocks = info.worldCitiesCount
            val slots = (1 until clocks.coerceAtMost(6)).map { i -> WatchDecoders.worldCityName(api.getWorldCities(i), i).orEmpty() }
            store.cities(address, slots.filter { it.isNotBlank() }, slots)
        }
        if (WatchCaps.has(Keys.REMINDERS, name) { info.hasReminders }) step("reminders", read) {
            store.reminders(address, api.getEventsFromWatch().mapNotNull { KeptReminder.of(it) }.filter { it.title.isNotBlank() })
        }
        // Steps only for a watch that counts them without a health log (the H5600 family keeps its own).
        if (WatchCaps.has(Keys.STEPS_TODAY, name) && !WatchCaps.has(Keys.LIFELOG, name)) step("steps", read) {
            api.getStepsToday()?.let { store.steps(address, it) }
        }
        if (info.hasTimer) step("timer", read) { store.timer(address, api.getTimer()) }
        AppLog.log(LogSource.App, "Kept for the pages of ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, name)}: ${read.joinToString(", ").ifEmpty { "nothing" }}")
    }

    private suspend fun step(what: String, read: MutableList<String>, block: suspend () -> Unit) {
        val ok = runCatching { kotlinx.coroutines.withTimeout(STEP_MS) { block() } }
            .onFailure { if (it is kotlinx.coroutines.CancellationException && it !is kotlinx.coroutines.TimeoutCancellationException) throw it }
            .isSuccess
        read += if (ok) what else "$what failed"
    }

    /** One read at most this long: the watch lets go after a while. */
    private const val STEP_MS = 15_000L
}
