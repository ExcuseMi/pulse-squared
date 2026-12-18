package io.github.excusemi.pulsesquared.watchkept

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.DayOfWeek
import java.time.LocalDate

/** One alarm as last read from the watch. */
data class KeptAlarm(val hour: Int, val minute: Int, val enabled: Boolean, val name: String? = null)

/**
 * One reminder as last read from the watch: its title, its first and last day, how it repeats ("never", "daily",
 * "weekly", "monthly", "yearly") and on which weekdays (weekly).
 */
data class KeptReminder(
    val title: String,
    val start: String? = null,
    val end: String? = null,
    val repeat: String = "never",
    val days: List<String> = emptyList(),
    val enabled: Boolean = true,
) {
    val startDate: LocalDate? get() = start?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val endDate: LocalDate? get() = end?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: startDate
    val weekdays: List<DayOfWeek> get() = days.mapNotNull { d -> runCatching { DayOfWeek.valueOf(d) }.getOrNull() }

    companion object {
        /** From the library's reminder (its fields are private: read through its JSON form). */
        fun of(event: Any): KeptReminder? = runCatching {
            val o = Gson().toJsonTree(event).asJsonObject
            fun date(name: String): String? = (o.get(name) as? JsonObject)?.let { d ->
                LocalDate.of(d.get("year").asInt, java.time.Month.valueOf(d.get("month").asString), d.get("day").asInt).toString()
            }
            KeptReminder(
                title = o.get("title")?.asString.orEmpty().trim(),
                start = date("startDate"),
                end = date("endDate"),
                repeat = o.get("repeatPeriod")?.asString?.lowercase() ?: "never",
                days = o.getAsJsonArray("daysOfWeek")?.map { it.asString }.orEmpty(),
                enabled = o.get("enabled")?.asBoolean ?: true,
            )
        }.getOrNull()
    }
}

/**
 * The last values of a watch that connects only now and then (alarms, world cities, reminders, the timer), each with
 * when it was read: its pages show them, with "read at", while the watch is away. A list is null when never read.
 */
data class WatchKept(
    val alarms: List<KeptAlarm>? = null,
    val alarmsAt: Long = 0L,
    val cities: List<String>? = null,
    val citiesAt: Long = 0L,
    /** The world cities by slot (slot 1 first, "" for an empty one), read with [cities]; null when not read so. */
    val citySlots: List<String>? = null,
    val reminders: List<KeptReminder>? = null,
    val remindersAt: Long = 0L,
    /** The timer's length in seconds. */
    val timer: Int? = null,
    val timerAt: Long = 0L,
    /** Today's steps of a watch that counts them but keeps no health log (the ABL family), as of [stepsAt]. */
    val steps: Int? = null,
    val stepsAt: Long = 0L,
)

/** Keeps one [WatchKept] per watch address. Android-free. */
class WatchKeptStore(private val store: KeyValueStore, private val clock: () -> Long = System::currentTimeMillis) {
    private val gson = Gson()

    /** By the watch's id ([KeptIds.of]), the same on both sides whether a caller has its address or its id. */
    fun load(address: String): WatchKept? {
        if (address.isBlank()) return null
        val text = store.get(KEY + KeptIds.of(address))
        return runCatching { gson.fromJson(text, WatchKept::class.java) }.getOrNull()
    }

    private fun save(address: String, kept: WatchKept) {
        if (address.isBlank()) return
        store.put(KEY + KeptIds.of(address), gson.toJson(kept))
        KeptChanges.changed()
    }

    fun alarms(address: String, alarms: List<KeptAlarm>) = update(address) { it.copy(alarms = alarms, alarmsAt = clock()) }
    fun cities(address: String, cities: List<String>, slots: List<String>? = null) =
        update(address) { it.copy(cities = cities, citiesAt = clock(), citySlots = slots) }
    fun reminders(address: String, reminders: List<KeptReminder>) = update(address) { it.copy(reminders = reminders, remindersAt = clock()) }
    fun timer(address: String, seconds: Int) = update(address) { it.copy(timer = seconds, timerAt = clock()) }
    fun steps(address: String, steps: Int) = update(address) { it.copy(steps = steps, stepsAt = clock()) }

    private fun update(address: String, change: (WatchKept) -> WatchKept) {
        if (address.isBlank()) return
        save(address, change(load(address) ?: WatchKept()))
    }

    companion object {
        private const val KEY = "watch.kept."
    }
}

/** The last sync of each watch ([io.github.excusemi.pulsesquared.sync.SyncVisits.Kept]) in a key-value store. */
class KeptSyncs(private val store: KeyValueStore) : io.github.excusemi.pulsesquared.sync.SyncVisits.Kept {
    override fun load(address: String): Long? =
        store.get(KEY + KeptIds.of(address))?.toLongOrNull()
    override fun save(address: String, ms: Long) {
        if (address.isNotBlank()) store.put(KEY + KeptIds.of(address), ms.toString())
    }

    override fun loadVisit(address: String): Long? = store.get(VISIT + KeptIds.of(address))?.toLongOrNull()

    override fun saveVisit(address: String, ms: Long) {
        if (address.isNotBlank()) store.put(VISIT + KeptIds.of(address), ms.toString())
    }

    private companion object {
        const val KEY = "sync.last."
        const val VISIT = "sync.visit."
    }
}

/**
 * The key a watch's kept values are stored under: its id ([io.github.excusemi.pulsesquared.watch.WatchIds]) whether the
 * caller has the watch's address or its id, so the writer (a connection, by address) and the reader (a page, by the
 * opened watch) meet.
 */
object KeptIds {
    fun of(addressOrId: String): String =
        if (addressOrId.startsWith("gshock-", ignoreCase = true)) addressOrId.lowercase() else io.github.excusemi.pulsesquared.watch.WatchIds.of(addressOrId)
}
