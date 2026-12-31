package io.github.excusemi.pulsesquared.time

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import java.util.concurrent.ConcurrentHashMap

/**
 * A zone with summer time but no Casio rule (Africa/Cairo, America/Nuuk): the watch does not change its clock on the
 * day, so the time goes to each linked watch right after the change. Checked every 2 minutes
 * ([io.github.excusemi.pulsesquared.catalog.NightRefusals]' loop); as a zone change it goes in the quiet night too.
 */
object DstFollow {
    const val REASON = "the phone's summer time changed and the watch has no rule for this zone"

    /**
     * Whether the watch whose last sync saw [last] ("zone|offset") needs the time now, with the phone at [now]: the
     * same zone with another offset, and no Casio rule for it ([casioRule]). A zone that changed is the clock
     * broadcast's ([PhoneClock]). Pure.
     */
    fun due(last: String?, now: String, casioRule: Boolean): Boolean {
        if (casioRule || last == null) return false
        val (lastId, lastOffset) = last.split('|').takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return false
        val (nowId, nowOffset) = now.split('|').takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return false
        return lastId == nowId && lastOffset != nowOffset
    }

    /** Whether Casio has a summer time rule for zone [id] (the watch then changes its clock by itself). */
    fun casioRule(id: String): Boolean =
        runCatching { org.avmedia.gshockapi.casio.CasioTimeZoneHelper.findTimeZone(id).hasRules() }.getOrDefault(true)

    /** Per watch key: the "zone|offset" the time went out for (set only once the sync succeeded). */
    private val done = ConcurrentHashMap<String, String>()

    /** Per watch address: a sync that was busy or failed on this link; tried again once the watch is free ([freed]) or on its next link-up. */
    private val failed = ConcurrentHashMap.newKeySet<String>()

    /** The watch [address] no longer asks not to be changed: its sync is tried again at the next [tick]. */
    fun freed(address: String) { failed -= address.uppercase() }

    /**
     * Whether to try the watch now: [due], not done for [now] yet, and not failed on its current link. Pure over the
     * given sets.
     */
    internal fun tryNow(last: String?, now: String, casioRule: Boolean, done: String?, failedOnThisLink: Boolean): Boolean =
        due(last, now, casioRule) && done != now && !failedOnThisLink

    suspend fun tick(context: Context) {
        val app = context.applicationContext
        val now = io.github.excusemi.pulsesquared.ui.actions.zoneNow()
        val live = io.github.excusemi.pulsesquared.watch.PerWatch.live().map { it.uppercase() }
        // A watch that dropped its link is tried afresh at its next link-up.
        failed.retainAll(live.toSet())
        val rule = casioRule(now.substringBefore('|'))
        if (rule) return
        live.forEach { address ->
            val key = runCatching { io.github.excusemi.pulsesquared.watch.WatchIds.of(address) }.getOrDefault(address)
            val last = io.github.excusemi.pulsesquared.ui.actions.parseLastZone(LocalDataStorage.get(app, "lastTimeZone_$key"))?.first
            if (!tryNow(last, now, rule, done[key], address in failed)) return@forEach
            if (!NightTime.allows(NightTime.Cause.ZONE_CHANGED, key, REASON)) return@forEach
            val who = io.github.excusemi.pulsesquared.session.WatchLabel.of(address)
            val ok = runCatching {
                val updater = dagger.hilt.android.EntryPointAccessors.fromApplication(app, io.github.excusemi.pulsesquared.di.AppEntryPoint::class.java).watchTimeUpdater()
                var synced = false
                io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) { synced = updater.updateTimeOrLog(REASON) }
                synced
            }.onFailure { AppLog.failure(LogSource.App, "Time: the sync of $who after the summer time change failed", it) }.getOrDefault(false)
            if (ok) done[key] = now
            else {
                failed += address
                AppLog.log(LogSource.App, "Time: $who not synced after the summer time change (busy or failed); tried again when the watch is free again or at its next link")
            }
        }
    }
}
