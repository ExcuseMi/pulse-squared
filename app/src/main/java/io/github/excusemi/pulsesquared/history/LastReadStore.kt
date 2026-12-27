package io.github.excusemi.pulsesquared.history

import android.content.Context
import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import org.avmedia.gshockapi.model.StepCounterData

/**
 * The time and step goal of the last stored LifeLog read of each watch, for the stored day shown before a new read.
 */
object LastReadStore {
    private const val W_AT = "health.last_read.at"
    private const val W_GOAL = "health.last_read.goal"
    private const val W_READ = "health.last_read.read_at"

    /** Keeps the read of [of] (the key its read named); null: the watch of the running code, as before. */
    fun save(context: Context, data: StepCounterData, of: String? = null) {
        runCatching {
            val watch = of ?: CurrentWatch.key()
            // One write; what the read did not bring keeps its value.
            AppStores.watchStore(context).putAll(watch, listOfNotNull(
                data.timestamp?.let { W_AT to it.toString() },
                data.h5600?.stepGoal?.let { W_GOAL to it.toString() },
                W_READ to readAt(java.time.OffsetDateTime.now()),
            ).toMap())
        }
    }

    fun load(context: Context): StoredHealth.LastRead? = runCatching {
        val watch = CurrentWatch.keyOrLast(context)
        val store = AppStores.watchStore(context)
        StoredHealth.LastRead(
            at = store.get(watch, W_AT)?.value?.let { LocalDateTime.parse(it) },
            stepGoal = store.get(watch, W_GOAL)?.value?.toIntOrNull(),
        )
    }.getOrNull()

    /** The watch's own time of the last stored read of [watch]; null before the first. */
    fun recordedAt(context: Context, watch: String): LocalDateTime? =
        runCatching { AppStores.watchStore(context).get(watch, W_AT)?.value?.let { LocalDateTime.parse(it) } }.getOrNull()

    /** The step goal the last stored read of [watch] carried; null before the first or when the watch gave none. */
    fun stepGoal(context: Context, watch: String): Int? =
        runCatching { AppStores.watchStore(context).get(watch, W_GOAL)?.value?.toIntOrNull() }.getOrNull()

    /** When the app last stored a LifeLog read of [watch] (phone time, ISO 8601 with offset); null before the first. */
    fun readAt(context: Context, watch: String = CurrentWatch.keyOrLast(context)): String? =
        runCatching { AppStores.watchStore(context).get(watch, W_READ)?.value }.getOrNull()

    /** A read time as it is kept and served: to the second, with the phone's offset. */
    fun readAt(now: java.time.OffsetDateTime): String = now.withNano(0).toString()
}
