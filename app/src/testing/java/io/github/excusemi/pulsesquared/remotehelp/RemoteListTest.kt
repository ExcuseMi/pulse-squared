package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonObject
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType

/**
 * The `list_test` command: what the watch does with one made-up entry of its notification list. op send: event 0 (add) or
 * 1 (changed) and the flags byte, 0 (silent) or 1 (alert), the ones the app itself sends; delete: takes it off; hold: the app sends nothing again after a new link for
 * [HOLD_MS]; release: it does again, now; gap: the time between two of the app's own put back after a new link, gap_ms
 * [GAPS], until the app starts again. send and delete are refused until the connection setup is over ([NOT_YET]). Entries are never kept for sending again. Pure here.
 */
object RemoteListTest {
    const val KIND = "list_test"
    const val HOLD_MS = 20 * 60_000L

    val GAPS = 100..2_000

    /** The answer to send and delete on a link whose setup is held or not done: the app itself writes nothing there. */
    const val NOT_YET = "not sent: the connection setup of this link is held or not done yet, try again later"

    enum class Op { SEND, DELETE, HOLD, RELEASE, GAP }

    data class Args(val op: Op, val id: Int, val event: Int, val flags: Int, val label: String, val time: String?, val gapMs: Long = 0)

    fun parse(args: JsonObject): Result<Args> = runCatching {
        val op = Op.entries.firstOrNull { it.name.equals(args.str("op"), ignoreCase = true) } ?: throw IllegalArgumentException("op must be send, delete, hold, release or gap")
        val id = args.int("id")
        if (op == Op.SEND || op == Op.DELETE) require(id != null && id in 0..999) { "id must be 0 to 999" }
        val event = args.int("event") ?: 0
        require(event in 0..1) { "event must be 0 or 1" }
        val flags = args.int("flags") ?: 0
        require(flags in 0..1) { "flags must be 0 or 1" }
        val label = args.str("label").orEmpty()
        require(label.length <= 20) { "label takes up to 20 characters" }
        val time = args.str("time")
        require(time == null || Regex("^\\d{8}T\\d{6}$").matches(time)) { "time must be like 20261231T103000" }
        val gap = args.int("gap_ms")
        if (op == Op.GAP) require(gap != null && gap in GAPS) { "gap_ms must be ${GAPS.first} to ${GAPS.last}" }
        Args(op, id ?: 0, event, flags, label, time, gap?.toLong() ?: 0)
    }

    /** A test line for the developer, not a screen text. */
    fun message(a: Args, app: String, now: String): AppNotification =
        AppNotification.create(NotificationType.MESSAGE, a.time ?: now, app, "List ${a.id}", a.label.ifEmpty { "Test" }).copy(id = a.id, alert = false)

    private fun JsonObject.int(k: String): Int? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}
