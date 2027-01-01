package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonObject
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType

/**
 * The `list_test` command: what the watch does with one made-up entry of its notification list. op send: event 0 (add) or
 * 1 (changed) and the flags byte, 0 (silent) or 1 (alert), the ones the app itself sends; delete: takes it off, with form
 * ([Form]) the delete frame to try, never with flags above 1; type, for send and the forms timed and full: the frame's kind byte
 * ([TYPES], the ones the app itself sends), else 4 (message; timed: 0); hold: the app sends nothing again after a new link for
 * [HOLD_MS]; release: it does again, now; put_back: how the app's own go back after a new link, until the app starts
 * again: floor_ms [FLOORS] between two frames, order "pairs" (each marked read right behind itself, normal) or "adds" (all, then
 * all marks, as 0.1.523 did, at its own times); one left out stays as it is. send and delete are refused until the connection setup is over ([NOT_YET]). Entries are never kept for sending again. Pure here.
 */
object RemoteListTest {
    const val KIND = "list_test"
    const val HOLD_MS = 20 * 60_000L

    val FLOORS = 0..2_000
    /** The kinds of the library's own list, 0 to 6. Casio's 7 is not in it: the library has no way to send it. */
    val TYPES = NotificationType.entries.map { it.value }
    private val ORDERS = listOf("pairs", "adds")

    /** The answer to send and delete on a link whose setup is held or not done: the app itself writes nothing there. */
    const val NOT_YET = "not sent: the connection setup of this link is held or not done yet, try again later"

    enum class Op { SEND, DELETE, HOLD, RELEASE, PUT_BACK }

    /**
     * What a delete (event 2) of an entry looks like. ZEROS: the id and event, 25 zero bytes, as the app sends it. FLAG: the same with
     * flags 1. TIMED: flags 1, kind 0, the time now, four empty fields. FULL: flags 0, the kind, time and words of the entry as it was sent (needs its time and label).
     */
    enum class Form { ZEROS, FLAG, TIMED, FULL }

    /** The delete forms that carry a kind. */
    private val TYPED = setOf(Form.TIMED, Form.FULL)

    data class Args(val op: Op, val id: Int, val event: Int, val flags: Int, val label: String, val time: String?, val floorMs: Long? = null, val pairs: Boolean? = null, val form: Form = Form.ZEROS, val type: NotificationType? = null)

    fun parse(args: JsonObject): Result<Args> = runCatching {
        val op = Op.entries.firstOrNull { it.name.equals(args.str("op"), ignoreCase = true) } ?: throw IllegalArgumentException("op must be send, delete, hold, release or put_back")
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
        val floor = args.int("floor_ms")
        require(floor == null || floor in FLOORS) { "floor_ms must be ${FLOORS.first} to ${FLOORS.last}" }
        val order = args.str("order")
        require(order == null || order in ORDERS) { "order must be ${ORDERS.joinToString(" or ")}" }
        if (op == Op.PUT_BACK) require(floor != null || order != null) { "needs floor_ms or order" }
        val formName = args.str("form")
        val form = if (formName == null) Form.ZEROS else Form.entries.firstOrNull { it.name.equals(formName, ignoreCase = true) } ?: throw IllegalArgumentException("form must be zeros, flag, timed or full")
        require(formName == null || op == Op.DELETE) { "form is for delete" }
        if (form == Form.FULL) require(time != null) { "form full needs the time (and label) the entry was sent with" }
        val typeGiven = args.get("type")
        val type = if (typeGiven == null) null else NotificationType.entries.firstOrNull { it.value == args.int("type") }
        require(typeGiven == null || type != null) { "type must be ${TYPES.first()} to ${TYPES.last()}" }
        require(type == null || op == Op.SEND || (op == Op.DELETE && form in TYPED)) { "type is for send and for delete with form timed or full" }
        Args(op, id ?: 0, event, flags, label, time, floor?.toLong(), order?.let { it == ORDERS[0] }, form, type)
    }

    /** A test line for the developer, not a screen text. Its number stands where the app's name goes (the watch's list shows only the first word of that), its label on the second line. */
    fun message(a: Args, now: String): AppNotification =
        AppNotification.create(a.type ?: NotificationType.MESSAGE, a.time ?: now, "${a.id}", a.label.ifEmpty { "Test" }, "").copy(id = a.id, alert = false)

    /** The delete frame of [a]'s form as (the notification, its flags); null: the app's own delete ([Form.ZEROS]). Event 2 goes with it. */
    fun delete(a: Args, now: String): Pair<AppNotification, Int>? {
        fun empty(time: String) = AppNotification(a.type ?: NotificationType.GENERIC, time, "", "", "", id = a.id, alert = false)
        return when (a.form) {
            Form.ZEROS -> null
            Form.FLAG -> empty("\u0000".repeat(15)) to 1
            Form.TIMED -> empty(now) to 1
            Form.FULL -> message(a, now) to 0
        }
    }

    private fun JsonObject.int(k: String): Int? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}
