package io.github.excusemi.pulsesquared.worldtime

import android.content.Context
import com.google.gson.Gson
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.WatchDecoders
import java.time.Instant
import org.avmedia.gshockapi.driver.WorldCity
import org.avmedia.gshockapi.driver.WorldCityFrames

/**
 * The summer time of a world city that is not one of the watch's own: the watch has no rule for it and never switches
 * it. The app keeps each such city it wrote ([Custom]: its zone and what was written for it) and at each time sync
 * works its offset, summer time difference and flag out again from the phone's time zone rules. Only when that differs
 * from what was written is the city written again (one write, one App log line), never in the quiet night, and not when
 * the watch shows another city in that slot now.
 */
object WorldSummerTime {
    /** One custom city written to [slot]: its [name] and [zone], and [written] what its summer time was ([signature]). */
    data class Custom(val slot: Int, val name: String, val zone: String, val written: String) {
        fun city(): WorldCity = WorldCity(slot, name, zone)
    }

    private const val STORE_NAME = "world_time.custom"
    private val gson = Gson()

    /** "offset/difference/flags" of [p]: what the watch is given for the city's time. */
    fun signature(p: WorldCityFrames.Placed): String = "${p.offset}/${p.dstDiff}/${p.flags}"

    /**
     * [city] as the watch gets it at [now] when it is a custom city (none of [table], the watch's own); null otherwise.
     * A city that is custom with the large table is custom with the 51 too, so [due] checks with those.
     */
    fun customOf(city: WorldCity, now: Instant, table: List<WorldCityFrames.TableCity> = WorldCityFrames.TABLE): Custom? =
        WorldCityFrames.place(city, now, table)?.takeIf { it.table == null }?.let { Custom(city.slot, city.name, city.zone, signature(it)) }

    /** [kept] after [written] went to the watch at [now]: a custom city per slot is kept, a slot given one of the watch's own cities is dropped. */
    fun afterWrite(kept: List<Custom>, written: List<WorldCity>, now: Instant, table: List<WorldCityFrames.TableCity> = WorldCityFrames.TABLE): List<Custom> {
        val slots = written.map { it.slot }.toSet()
        return (kept.filter { it.slot !in slots } + written.mapNotNull { customOf(it, now, table) }).sortedBy { it.slot }
    }

    /** The kept cities whose summer time at [now] is not what was written: each with what it is now. */
    fun due(kept: List<Custom>, now: Instant): List<Pair<Custom, Custom>> = kept.mapNotNull { k ->
        val fresh = customOf(k.city(), now) ?: return@mapNotNull null
        if (fresh.written != k.written) k to fresh else null
    }

    fun encode(list: List<Custom>): String = gson.toJson(list)

    fun decode(text: String?): List<Custom> =
        text?.let { runCatching { gson.fromJson(it, Array<Custom>::class.java)?.toList() }.getOrNull() }.orEmpty()
            .filter { it.slot > 0 && it.zone.isNotBlank() && it.written.isNotBlank() }

    fun kept(store: WatchStore, watch: String): List<Custom> = decode(store.get(watch, STORE_NAME)?.value)

    fun keep(store: WatchStore, watch: String, list: List<Custom>) {
        if (list.isEmpty()) store.delete(watch, STORE_NAME) else store.put(watch, STORE_NAME, encode(list))
    }

    /** "summer time on" or "summer time off" from a [signature]. */
    private fun dstWords(signature: String): String =
        if ((signature.substringAfterLast('/').toIntOrNull() ?: 0) and WorldCityFrames.DST_ON != 0) "summer time on" else "summer time off"

    private fun log(text: String) = AppLog.log(LogSource.App, text)

    /** After a write of [picks] to the watch [watch] went through: which custom cities it has now. */
    fun written(context: Context, watch: String, picks: List<WorldCity>, table: List<WorldCityFrames.TableCity>, now: Instant = Instant.now()) {
        runCatching {
            val store = io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)
            keep(store, watch, afterWrite(kept(store, watch), picks, now, table))
        }
    }

    /**
     * After a time sync of the watch [watch] (key) on its link: each kept custom city whose summer time changed is
     * written again through the setting queue, unless the quiet night holds or the watch shows another city there now.
     */
    suspend fun recheck(context: Context, watch: String, now: Instant = Instant.now()) {
        if (watch.isBlank()) return
        val store = io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)
        val kept = kept(store, watch)
        val due = due(kept, now)
        if (due.isEmpty()) return
        val night = runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(watch) }.getOrNull()
        if (night != null) {
            log("World time: summer time of ${due.joinToString { it.first.name }} changed, written after the quiet night ($night) [$watch]")
            return
        }
        val entry = context.appEntry()
        val api = entry.repository()
        var list = kept
        for ((old, fresh) in due) {
            // The person may have picked another city on the watch itself: that one stays, the app forgets its own.
            val onWatch = runCatching { WatchDecoders.worldCityName(api.getWorldCities(old.slot), old.slot) }.getOrNull()
            if (onWatch == null) {
                log("World time: summer time of ${old.name} changed, not written: the watch did not answer [$watch]")
                continue
            }
            if (!WorldCityFrames.watchName(old.name).equals(onWatch.trim(), ignoreCase = true)) {
                log("World time: world city ${old.slot} is ${onWatch.ifBlank { "empty" }} on the watch now, not ${old.name}: its summer time is no longer followed [$watch]")
                list = list.filter { it.slot != old.slot }
                continue
            }
            val out = runCatching { entry.catalog().queue.changeValue(WorldTime.QUEUE_ID, WorldTime.encode(listOf(old.city())), null, auto = true) }
                .getOrElse { WriteOutcome.Failed(it.message ?: it.javaClass.simpleName) }
            val said = when (out) {
                WriteOutcome.Done -> "written"
                WriteOutcome.Waiting -> "waits for the watch"
                is WriteOutcome.Failed -> "not written: ${out.reason}"
            }
            log("World time: summer time of ${old.name} (${old.zone}) is now ${dstWords(fresh.written)} (${old.written} to ${fresh.written}), $said [$watch]")
        }
        // A city that was written is kept with its new summer time by [written]; only the dropped ones go here.
        if (list.size != kept.size) keep(store, watch, kept(store, watch).filter { k -> list.any { it.slot == k.slot } })
    }
}
