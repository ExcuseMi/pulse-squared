package io.github.excusemi.pulsesquared.worldtime

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.WatchDecoders
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.WorldCity
import org.avmedia.gshockapi.driver.WorldCityFrames
import org.avmedia.gshockapi.driver.WorldCityWrite

/**
 * The world time cities a person picks for a watch: they wait in the setting queue as one value ([QUEUE_ID], the picks
 * of every slot, the last pick per slot wins) and go to the watch through its driver ([WorldCityWrite]), then the names
 * are read back and kept ([io.github.excusemi.pulsesquared.watchkept.WatchKeptStore]). Each write, skip and read-back
 * is one App log line; the last of each watch is in Remote help's state ([state]).
 */
object WorldTime {
    /** The picks' id in the setting queue ([io.github.excusemi.pulsesquared.catalog.SettingQueue.register]). */
    const val QUEUE_ID = "world_cities"

    private val gson = Gson()

    /** How many world cities the app can set on the watch [name] (0: none, the page is read-only). */
    fun slots(name: String): Int = if (name.isBlank()) 0 else runCatching { WorldCityWrite.slots(name) }.getOrDefault(0)

    /** Whether setting the world cities of the watch [name] was checked on a watch (false: not checked on a watch yet). */
    fun checked(name: String): Boolean = name.isBlank() || runCatching { WorldCityWrite.checked(name) }.getOrDefault(true)

    fun encode(picks: List<WorldCity>): String = gson.toJson(picks.sortedBy { it.slot })

    fun decode(text: String?): List<WorldCity>? = text?.let {
        runCatching { gson.fromJson(it, Array<WorldCity>::class.java)?.toList()?.filter { c -> c.slot > 0 && c.zone.isNotBlank() } }.getOrNull()
    }

    /** [waiting] with [pick] added: one pick per slot, the newest wins. */
    fun merge(waiting: List<WorldCity>, pick: WorldCity): List<WorldCity> = (waiting.filter { it.slot != pick.slot } + pick).sortedBy { it.slot }

    /** "1 Tokyo (Asia/Tokyo), 2 Osaka (Asia/Tokyo, city 211)", for a log line: the city number when one was picked. */
    fun describe(picks: List<WorldCity>): String =
        picks.joinToString(", ") { "${it.slot} ${it.name} (${it.zone}${it.number?.let { n -> ", city $n" }.orEmpty()})" }

    /** The last write per watch, for Remote help: when, what, how it ended. */
    data class Last(val atMs: Long, val picks: String, val outcome: String)

    private val last = java.util.concurrent.ConcurrentHashMap<String, Last>()

    /** The key of the watch the cities are written to: the running work's watch, else the shown one. */
    private fun watchKey(): String =
        (io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address())
            .takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of) ?: io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    private fun address(): String = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address()

    private fun log(text: String) = AppLog.log(LogSource.App, text)

    /** What the queue's driver write of [picks] means for the queue: done, refused (dropped), or on the link (kept). */
    fun outcomeOf(r: DriverResult<Unit>): WriteOutcome = when (r) {
        is DriverResult.Ok -> WriteOutcome.Done
        is DriverResult.Unsupported -> WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        is DriverResult.Unconfirmed -> WriteOutcome.Failed(SettingReasons.WRITE_FAILED)
        // The watch read back something else: it did not keep it. No answer or no write result: the link, kept for later.
        is DriverResult.Failed -> WriteOutcome.Failed(if (r.message.contains("did not keep")) SettingReasons.NOT_KEPT else SettingReasons.WRITE_FAILED)
    }

    /**
     * The waiting picks [value] written now (the setting queue's [io.github.excusemi.pulsesquared.catalog.SettingQueue.Value]):
     * through the watch's driver, then every world city name read back and kept. Waiting while the watch asks not to be
     * changed; a failure of the link stays one, so the queue keeps the picks for the next connection.
     */
    suspend fun writeQueued(context: Context, value: Any): WriteOutcome {
        val picks = decode(value as? String) ?: return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        val key = watchKey()
        val entry = context.appEntry()
        if (runCatching { entry.catalog().queue.busyHolds(key) }.getOrDefault(false)) {
            log("World time: ${describe(picks)} waits, the watch asks not to be changed [$key]")
            return WriteOutcome.Waiting
        }
        log("World time: writing ${describe(picks)} [$key]")
        val api = entry.repository()
        val r = runCatching { api.setWorldCities(picks) }.getOrElse { DriverResult.Failed(org.avmedia.gshockapi.driver.Keys.WORLD_CITY_SET.id, it.message ?: it.javaClass.simpleName) }
        val out = outcomeOf(r)
        val said = when (r) {
            is DriverResult.Ok -> "written and read back"
            is DriverResult.Failed -> "not written: ${r.message}"
            is DriverResult.Unsupported -> "not possible: ${r.reason}"
            is DriverResult.Unconfirmed -> "not confirmed by the watch"
        }
        if (out == WriteOutcome.Done) log("World time: ${describe(picks)} $said [$key]") else AppLog.failure(LogSource.App, "World time: ${describe(picks)} $said [$key]")
        last[key] = Last(System.currentTimeMillis(), describe(picks), said)
        if (out == WriteOutcome.Done) {
            val names = readBack(context, api)
            val wrong = picks.filter { p -> names.getOrNull(p.slot - 1)?.let { WorldCityFrames.watchName(p.name).equals(it, ignoreCase = true) } == false }
            if (wrong.isNotEmpty()) {
                AppLog.failure(LogSource.App, "World time: read back ${names.joinToString(" | ")}, not ${describe(wrong)} [$key]")
                return WriteOutcome.Failed(SettingReasons.NOT_KEPT)
            }
            // A city that is none of the watch's own: its summer time is checked again at each time sync.
            WorldSummerTime.written(context, key, picks, WorldCityWrite.table(io.github.excusemi.pulsesquared.session.ScreenWatch.name()))
        }
        return out
    }

    /** The world city names now on the watch (slot 1 first, "" for an empty one), kept for its pages; empty when not read. */
    suspend fun readBack(context: Context, api: io.github.excusemi.pulsesquared.data.repository.GShockRepository): List<String> {
        val name = io.github.excusemi.pulsesquared.session.ScreenWatch.name()
        val n = slots(name).takeIf { it > 0 } ?: return emptyList()
        val names = runCatching { (1..n).map { i -> WatchDecoders.worldCityName(api.getWorldCities(i), i).orEmpty() } }.getOrElse {
            log("World time: read back failed (${it.message})")
            return emptyList()
        }
        log("World time: on the watch ${names.mapIndexed { i, s -> "${i + 1} ${s.ifEmpty { "-" }}" }.joinToString(", ")}")
        keep(context, address(), names)
        return names
    }

    /** [names] (slot 1 first) kept for the pages of the watch [address]. */
    fun keep(context: Context, address: String, names: List<String>) {
        if (address.isBlank()) return
        runCatching {
            io.github.excusemi.pulsesquared.watchkept.WatchKeptStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext))
                .cities(address, names.filter { it.isNotBlank() }, names)
        }
    }

    /** Remote help: the last write per watch and the picks that wait. */
    fun state(context: Context): JsonObject = JsonObject().apply {
        add("last", JsonObject().apply {
            last.forEach { (w, l) ->
                add(w, JsonObject().apply {
                    addProperty("at", java.time.Instant.ofEpochMilli(l.atMs).toString()); addProperty("picks", l.picks); addProperty("outcome", l.outcome)
                })
            }
        })
        val queue = runCatching { context.appEntry().catalog().queue }.getOrNull()
        add("waiting", JsonArray().apply {
            queue?.waiting?.value?.forEach { (w, all) -> all[QUEUE_ID]?.let { add("$w: ${decode(it.value as? String)?.let(::describe)}") } }
        })
        val name = io.github.excusemi.pulsesquared.session.ScreenWatch.name()
        addProperty("slots", slots(name))
        addProperty("model", name.ifBlank { null })
    }
}
