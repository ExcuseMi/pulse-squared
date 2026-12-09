package io.github.excusemi.pulsesquared.ui.alarms

import io.github.excusemi.pulsesquared.AlarmsWritten
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.scratchpad.AlarmNameStorage
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import org.avmedia.gshockapi.ProgressEvents
import org.avmedia.gshockapi.model.Alarm
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one write of the watch's alarm list: keeps the names, writes the alarms (through the watch's driver for the
 * H5600 family, checked and read back; else the library's write), the hourly chime where the watch keeps it in its
 * settings, reads the alarms back and emits "AlarmsUpdated".
 */
@Singleton
class WatchAlarms @Inject constructor(
    private val api: GShockRepository,
    private val alarmNameStorage: AlarmNameStorage,
    private val watchFeatureManager: IWatchFeatureManager,
    @param:dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    /** True when the connected watch's alarms go through its driver: [write] then says whether the watch kept them. */
    fun byDriver(): Boolean = api.alarmsByDriver()

    /** The key of the watch the alarms are written to: the running work's watch, else the shown one. */
    private fun watchKey(): String =
        (io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address())
            .takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of) ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.key()

    private fun queue() = context.appEntry().catalog().queue

    /**
     * False only when the driver's checked write did not end with the watch keeping the alarms. While the watch asks not
     * to be changed ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate]) the list waits as a waiting change and is
     * written when the watch allows it again (true: it is on its way).
     */
    suspend fun write(alarms: List<Alarm>, clearNames: Boolean = false, updateHourlyChime: Boolean = false): Boolean {
        if (runCatching { queue().holdValueFor(watchKey(), QUEUE_ID, encode(alarms)) }.getOrDefault(false)) return true
        if (clearNames) {
            alarmNameStorage.clear()
        } else {
            alarms.forEachIndexed { index, alarm ->
                alarmNameStorage.put(alarm.name ?: "", index)
            }
        }
        alarmNameStorage.save()

        val written = api.writeAlarms(alarms)

        val hasHourlyChime = watchFeatureManager.isFeatureSupported("alarms.chime")
        if (hasHourlyChime && updateHourlyChime) {
            val chimeEnabled = alarms.firstOrNull()?.hasHourlyChime ?: false
            api.setSettings(api.getSettings().copy(hourlyChime = chimeEnabled))
        }
        val settings = if (hasHourlyChime) api.getSettings() else null

        val alarmsFromWatch = api.getAlarms()
            .take(watchFeatureManager.getAlarmCount())
            .mapIndexed { index, alarm ->
                val name = alarmNameStorage.get(index)
                alarm.copy(
                    name = name,
                    hasHourlyChime = if (index == 0 && settings != null) {
                        settings.hourlyChime
                    } else alarm.hasHourlyChime
                )
            }

        ProgressEvents.onNext("AlarmsUpdated", AlarmsWritten(alarmsFromWatch))
        // Kept under the watch written to: the running work's watch, else the shown one.
        keep(context, io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address(), alarmsFromWatch)
        return written
    }

    /**
     * The waiting alarm list of the setting queue ([QUEUE_ID], [encode]) written now: done when the watch kept it, the
     * driver's refusal as not taken; a failure of the link stays one, so the queue keeps it for the next connection.
     */
    suspend fun writeQueued(value: Any): io.github.excusemi.pulsesquared.catalog.WriteOutcome {
        val list = decode(value as? String) ?: return io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        // The watch began asking not to be changed: the waiting list stays in the queue.
        if (runCatching { queue().busyHolds(watchKey()) }.getOrDefault(false)) return io.github.excusemi.pulsesquared.catalog.WriteOutcome.Waiting
        val ok = runCatching { write(list, updateHourlyChime = true) }
            .getOrElse { return io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        return if (ok) io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done else io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(SettingReasons.NOT_TAKEN_BY_WATCH)
    }

    companion object {
        /** The alarm list's id in the setting queue ([io.github.excusemi.pulsesquared.catalog.SettingQueue.register]). */
        const val QUEUE_ID = "watch_alarms"

        private val gson = com.google.gson.Gson()

        /** The alarm list as the queue keeps it: text. */
        fun encode(alarms: List<Alarm>): String = gson.toJson(alarms)

        fun decode(text: String?): List<Alarm>? = text?.let {
            runCatching { gson.fromJson(it, Array<Alarm>::class.java)?.toList() }.getOrNull()
        }

        /** The alarms as read from the watch, kept for the pages of a watch that connects only now and then. */
        fun keep(context: android.content.Context, address: String, alarms: List<Alarm>) {
            if (address.isBlank()) return
            runCatching {
                io.github.excusemi.pulsesquared.watchkept.WatchKeptStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext))
                    .alarms(address, alarms.map { io.github.excusemi.pulsesquared.watchkept.KeptAlarm(it.hour, it.minute, it.enabled, it.name) })
            }
        }
    }
}
