package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType

/**
 * The `buzz` command: n call notifications ("Buzz test") to the watch, [gapMs] apart, each with an id by [mode], then a
 * delete frame for every id used, so the watch's list is left clean. Tells, from what the watch did, whether a
 * notification sent again with the same id buzzes again. Never kept for sending again after a new link. Pure here.
 */
object RemoteBuzz {
    enum class Mode { NEW, SAME, PAIR }

    data class Args(val n: Int, val mode: Mode, val watch: String?, val gapMs: Long)

    const val TITLE = "Buzz test"

    /** The arguments: n 1..10 (3), mode new, same or pair (new), watch an address (each connected watch), gap_ms 200..10000 (1500). */
    fun parse(args: JsonObject): Result<Args> = runCatching {
        val n = args.int("n") ?: 3
        require(n in 1..10) { "n must be 1 to 10" }
        val mode = args.str("mode")?.let { m -> Mode.entries.firstOrNull { it.name.equals(m, ignoreCase = true) } ?: throw IllegalArgumentException("mode must be new, same or pair") } ?: Mode.NEW
        val watch = args.str("watch")?.uppercase()?.also { require(Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(it)) { "watch must be a Bluetooth address" } }
        val gap = (args.int("gap_ms") ?: 1500).toLong()
        require(gap in 200..10_000) { "gap_ms must be 200 to 10000" }
        Args(n, mode, watch, gap)
    }

    /** The text of buzz [i] (from 0): a test line for the developer, not a screen text. */
    fun line(i: Int, a: Args): String = "${i + 1}/${a.n} ${a.mode.name.lowercase()}"

    /** Buzz [i]: [TITLE] first, the only words the watch's list shows. */
    fun message(i: Int, a: Args, id: Int, now: String): AppNotification =
        AppNotification.create(NotificationType.PHONE_CALL, now, TITLE, line(i, a), "").copy(id = id)

    /** The id of each buzz: new ids each, one id for all, or two ids in turn. */
    fun ids(mode: Mode, n: Int, next: () -> Int): List<Int> = when (mode) {
        Mode.NEW -> List(n) { next() }
        Mode.SAME -> next().let { id -> List(n) { id } }
        Mode.PAIR -> listOf(next(), next()).let { two -> List(n) { two[it % 2] } }
    }

    /** One buzz or delete of the result: its id, when (ms) and whether its frame was written. */
    data class Step(val what: String, val id: Int, val atMs: Long, val written: Boolean)

    fun output(watch: String, steps: List<Step>): JsonObject = JsonObject().apply {
        addProperty("watch", watch)
        add("steps", JsonArray().apply {
            steps.forEach { s -> add(JsonObject().apply { addProperty("what", s.what); addProperty("id", s.id); addProperty("at_ms", s.atMs); addProperty("written", s.written) }) }
        })
    }

    private fun JsonObject.int(k: String): Int? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}
