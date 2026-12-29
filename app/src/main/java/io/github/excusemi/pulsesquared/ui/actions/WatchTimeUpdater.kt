package io.github.excusemi.pulsesquared.ui.actions

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.scratchpad.TimeSettingsStorage
import io.github.excusemi.pulsesquared.ui.time.SolarTimeHelper
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** Runs a time sync for a caller without a screen: false when it failed (logged), never an exception but a cancellation. */
suspend fun timeSyncOrLog(update: suspend () -> Unit): Boolean =
    try {
        update()
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Timber.w("Time sync failed: %s", e.message)
        false
    }

/**
 * The automatic time adjustment of [watch] is left out while it asks not to be changed (`0x28` b8 bit 04,
 * [io.github.excusemi.pulsesquared.catalog.WatchBusyGate]); one App log line. True: skipped.
 */
fun skipWhileBusy(
    watch: String,
    gate: io.github.excusemi.pulsesquared.catalog.WatchBusyGate = io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared,
    log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) },
): Boolean {
    if (watch.isBlank() || !gate.holds(watch)) return false
    log("Time adjustment skipped: the watch asks not to be changed (0x28 b8 bit 04), tried again later [$watch]")
    return true
}

/** The phone's zone and its offset now, as [io.github.excusemi.pulsesquared.time.connectionTimeReason] compares them. */
fun zoneNow(nowMs: Long = System.currentTimeMillis()): String =
    java.time.ZoneId.systemDefault().let { z -> "${z.id}|${z.rules.getOffset(java.time.Instant.ofEpochMilli(nowMs)).totalSeconds}" }

/** "zone|offset|ms" as kept after each sync of a watch, to the zone and the time. */
fun parseLastZone(text: String?): Pair<String, Long>? = text?.split('|')?.takeIf { it.size == 3 }?.let { (id, off, ms) ->
    ms.toLongOrNull()?.let { "$id|$off" to it }
}

@Singleton
class WatchTimeUpdater @Inject constructor(
    private val api: GShockRepository,
    private val timeSettingsStorage: TimeSettingsStorage,
    @param:ApplicationContext private val context: Context
) {
    /**
     * [updateTime] for a caller without a screen (the automatic adjustment): false when the time did not reach the watch,
     * never an exception. Left out while the watch asks not to be changed ([skipWhileBusy]).
     */
    suspend fun updateTimeOrLog(reason: String, byPerson: Boolean = false): Boolean {
        if (skipWhileBusy(actingKey())) return false
        return timeSyncOrLog { updateTime(reason, byPerson) }
    }

    /** The key of the watch the running work is for, else the one the screens show. */
    private fun actingKey(): String = runCatching {
        (io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address())
            .takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of) ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.key()
    }.getOrDefault("")

    /**
     * Sends the time to the watch with the person's offsets (Local Mean Time, Local Solar Time, the fine adjustment).
     * The time itself is read by the library at the moment of the write, from the clock of
     * [io.github.excusemi.pulsesquared.time.WatchTime] (internet time, or the phone's clock), which also keeps what was
     * sent and writes the App log line. [byPerson]: the person asked, so a new position may be looked for after it.
     */
    suspend fun updateTime(reason: String, byPerson: Boolean = false) {
        if (byPerson) io.github.excusemi.pulsesquared.almanac.AlmanacPlace.personAsked(actingKey())
        timeSettingsStorage.load()
        fineAdjustmentRetired(context)
        val timeZoneOption = timeSettingsStorage.getTimeZoneOption()
        val timeZoneOffset = SolarTimeHelper.calculateTimeOffset(context, timeZoneOption)

        Timber.d("Setting time to watch: $timeZoneOption, zone offset $timeZoneOffset")

        api.setTime(timeMs = null, offsetFormSystemTime = timeZoneOffset)
        // Said once the write went: a watch that is away throws above and is never logged as sent.
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Time: sent, $reason" + actingKey().takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty())
        // The world cities that are none of the watch's own: their summer time follows the phone's zone rules.
        try {
            io.github.excusemi.pulsesquared.worldtime.WorldSummerTime.recheck(context, actingKey())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.w("World time summer time check failed: %s", e.message)
        }
    }
}

/**
 * The fine adjustment is no longer added: each sync measures the Bluetooth delay and stamps the time ahead by it. A
 * stored value other than 0 is kept but not used; one App log line, once.
 */
internal fun fineAdjustmentRetired(context: Context): Boolean = fineAdjustmentRetired(
    LocalDataStorage.getFineTimeAdjustment(context),
    { LocalDataStorage.get(context, "fineAdjustmentRetiredLogged") == "true" },
    { LocalDataStorage.put(context, "fineAdjustmentRetiredLogged", "true") },
    { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) },
)

internal fun fineAdjustmentRetired(stored: Int, told: () -> Boolean, markTold: () -> Unit, log: (String) -> Unit): Boolean {
    if (stored == 0 || told()) return false
    log("Time: the fine adjustment (${if (stored > 0) "+" else ""}$stored ms) is no longer used; each sync measures the Bluetooth delay itself")
    markTold()
    return true
}
