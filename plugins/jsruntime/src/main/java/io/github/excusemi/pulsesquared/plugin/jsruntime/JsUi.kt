package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.ChartRange
import io.github.excusemi.pulsesquared.plugin.api.InputType
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.ScanFormat
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UiEvent
import io.github.excusemi.pulsesquared.plugin.api.UiOption
import io.github.excusemi.pulsesquared.plugin.api.UiTone
import java.time.LocalDate
import java.time.LocalTime

/** What a JS plugin shows now: its blocks as it gave them ([json], checked) and whether they are also a card on Today. */
data class UiShown(val json: String, val blocks: List<UiBlock>, val today: Boolean,
    /** When it was shown (epoch ms); its page marks it as old while the plugin is off. */
    val at: Long? = null)

/** A `ui.show` ([shown]) or `ui.clear` (null) of one call: the last of a call counts. */
data class UiRequest(val shown: UiShown?) {
    fun describe(): String = shown?.let { "show ${it.blocks.size} block" + (if (it.blocks.size == 1) "" else "s") + if (it.today) " (also on Today)" else "" } ?: "clear its blocks"
}

/**
 * `ui.show(blocks, options)` and `ui.clear()` of a JS plugin: blocks of a small set the app draws in its own design
 * (never HTML), on the plugin's page and, with `permissions.ui: [today]` approved, as a card on Today. Checked here
 * ([parse]: an unknown type or a bad field is refused with the block and the field), kept as `<id>.ui` in the
 * runtime's storage so they show after a restart without the plugin running. What the person does with them comes
 * back as a `ui:*` event ([eventOf]), checked against the blocks shown.
 */
object JsUi {
    const val SHOW = "ui.show"
    const val CLEAR = "ui.clear"

    /** `permissions.ui` in manifest.yaml: [PAGE] is implied (no permission), [TODAY] is the permission [PERMISSION_TODAY]. */
    const val PAGE = "page"
    const val TODAY = "today"
    val PLACES = listOf(PAGE, TODAY)
    const val PREFIX = "ui:"
    const val PERMISSION_TODAY = PREFIX + TODAY

    /** The event a tapped button gives its plugin (`on("ui:button", (e) => e.id)`): no permission, its own button. */
    const val BUTTON_KIND = "ui:button"
    /** A saved field (`e.id`, `e.value`), plugin interface 0.4.27. */
    const val INPUT_KIND = "ui:input"
    const val CHOICE_KIND = "ui:choice"
    const val TOGGLE_KIND = "ui:toggle"
    /** A tapped row of a list with an id (`e.list`, `e.id`, `e.action` when picked from the row's menu). */
    const val ITEM_KIND = "ui:item"
    /** A code the camera read (`e.id`, `e.value`, `e.format`). */
    const val SCAN_KIND = "ui:scan"

    /** Every `ui:*` event: no permission, only the plugin's own blocks give them. */
    val KINDS = listOf(BUTTON_KIND, INPUT_KIND, CHOICE_KIND, TOGGLE_KIND, ITEM_KIND, SCAN_KIND)

    const val SUFFIX = "ui"
    const val MAX_BYTES = 256 * 1024
    const val MAX_BLOCKS = 30
    const val MAX_POINTS = 500
    const val MAX_SERIES = 2
    const val MAX_ITEMS = 50
    const val MAX_ACTIONS = 4
    const val MAX_OPTIONS = 20
    const val MAX_ID = 40
    /** The longest text an input holds (and delivers). */
    const val MAX_TEXT = 500

    /** A number of a meter or a chart is at most this, either way: the screen draws with Floats, and 1e39 is infinite there. */
    const val MAX_NUMBER = 1e15

    /** `ui.show` calls a second that reach the screen; more are coalesced to the last ([UiThrottle]). */
    const val PER_SECOND = 2

    val TYPES = listOf("value", "meter", "chart", "list", "text", "note", "button", "input", "choice", "toggle", "scan")
    val TONES = mapOf("normal" to UiTone.NORMAL, "good" to UiTone.GOOD, "warn" to UiTone.WARN, "bad" to UiTone.BAD)
    val INPUT_TYPES = mapOf("number" to InputType.NUMBER, "text" to InputType.TEXT, "date" to InputType.DATE, "time" to InputType.TIME)
    val SCAN_FORMATS = mapOf("ean13" to ScanFormat.EAN13, "ean8" to ScanFormat.EAN8, "upca" to ScanFormat.UPCA, "upce" to ScanFormat.UPCE, "code128" to ScanFormat.CODE128, "qr" to ScanFormat.QR)
    val RANGES = mapOf("week" to ChartRange.WEEK, "month" to ChartRange.MONTH, "year" to ChartRange.YEAR)
    private val ID = Regex("[A-Za-z0-9_.-]{1,$MAX_ID}")
    private val TIME = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")

    private val FIELDS = mapOf(
        "value" to setOf("label", "value", "unit", "sub", "tone"),
        "meter" to setOf("label", "value", "max", "sub"),
        "chart" to setOf("label", "kind", "points", "series", "yUnit", "goal", "ranges", "range"),
        "list" to setOf("label", "items", "id"),
        "text" to setOf("text"),
        "note" to setOf("text", "tone"),
        "button" to setOf("id", "label"),
        "input" to setOf("id", "label", "kind", "value", "unit", "min", "max", "step", "placeholder", "button"),
        "choice" to setOf("id", "label", "options", "value"),
        "toggle" to setOf("id", "label", "value"),
        "scan" to setOf("id", "label", "formats"),
    )

    /** The blocks of [json] (a JSON array, as `ui.show` got it); [JsRefused] names the block and the field that is wrong. */
    fun parse(json: String): List<UiBlock> {
        if (json.toByteArray().size > MAX_BYTES) throw JsRefused("ui.show: more than ${MAX_BYTES / 1024} KB of blocks")
        val list = runCatching { JsonParser.parseString(json) }.getOrNull() as? JsonArray ?: throw JsRefused("ui.show(blocks): a list of blocks")
        if (list.size() > MAX_BLOCKS) throw JsRefused("ui.show: more than $MAX_BLOCKS blocks")
        val blocks = list.mapIndexed { i, e -> block(i + 1, e) }
        val ids = blocks.mapNotNull { idOf(it) }
        ids.firstOrNull { id -> ids.count { it == id } > 1 }?.let { id ->
            val types = blocks.filter { idOf(it) == id }.map { typeOf(it) }.distinct()
            throw JsRefused(if (types.size == 1) "ui.show: two ${types[0]}s with the id $id" else "ui.show: two blocks with the id $id")
        }
        return blocks
    }

    /** The id a block is known by in its events; null for one without. */
    fun idOf(b: UiBlock): String? = when (b) {
        is UiBlock.Button -> b.id
        is UiBlock.Input -> b.id
        is UiBlock.Choice -> b.id
        is UiBlock.Toggle -> b.id
        is UiBlock.Scan -> b.id
        is UiBlock.Rows -> b.id
        else -> null
    }

    private fun typeOf(b: UiBlock): String = when (b) {
        is UiBlock.Button -> "button"
        is UiBlock.Input -> "input"
        is UiBlock.Choice -> "choice"
        is UiBlock.Toggle -> "toggle"
        is UiBlock.Scan -> "scan"
        is UiBlock.Rows -> "list"
        else -> "block"
    }

    private fun block(n: Int, e: JsonElement): UiBlock {
        val o = e as? JsonObject ?: throw JsRefused("ui.show: block $n: an object with a type")
        val type = (o.get("type") as? com.google.gson.JsonPrimitive)?.takeIf { it.isString }?.asString
        val known = FIELDS[type] ?: throw JsRefused("ui.show: block $n: unknown type ${type ?: o.get("type")} (${TYPES.joinToString()})")
        val at = "ui.show: block $n ($type)"
        o.keySet().firstOrNull { it != "type" && it !in known }?.let { throw JsRefused("$at: unknown field $it (${known.joinToString()})") }
        fun bad(field: String, what: String): Nothing = throw JsRefused("$at: $field $what")
        fun prim(from: JsonObject, k: String) = from.get(k)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
        fun missing(from: JsonObject, k: String) = from.get(k).let { it == null || it.isJsonNull }
        fun text(from: JsonObject, k: String, field: String = k): String = prim(from, k)?.takeIf { it.isString }?.asString?.takeIf { it.isNotBlank() } ?: bad(field, "a text")
        fun textOrNull(from: JsonObject, k: String, field: String = k): String? = if (missing(from, k)) null else text(from, k, field)
        fun number(from: JsonObject, k: String, field: String = k): Double {
            val d = prim(from, k)?.takeIf { it.isNumber }?.asDouble?.takeIf { it.isFinite() } ?: bad(field, "a number")
            if (Math.abs(d) > MAX_NUMBER) bad(field, "a number of at most 1e15")
            return d
        }
        fun numberOrNull(k: String): Double? = if (missing(o, k)) null else number(o, k)
        fun id(from: JsonObject, k: String = "id", field: String = k): String = text(from, k, field).takeIf { ID.matches(it) } ?: bad(field, "1 to $MAX_ID letters, digits, _ . or -")
        fun tone(): UiTone = if (missing(o, "tone")) UiTone.NORMAL else TONES[prim(o, "tone")?.takeIf { it.isString }?.asString] ?: bad("tone", "one of ${TONES.keys.joinToString()}")
        fun array(from: JsonObject, k: String, max: Int, field: String = k): List<JsonElement> {
            val a = from.get(k) as? JsonArray ?: bad(field, "a list")
            if (a.size() > max) bad(field, "at most $max")
            return a.toList()
        }
        fun options(from: JsonObject, k: String, max: Int, field: String): List<UiOption> {
            val list = array(from, k, max, field).mapIndexed { i, oe ->
                val f = "$field[$i]"
                val opt = oe as? JsonObject ?: bad(f, "an object {id, label}")
                opt.keySet().firstOrNull { it !in OPTION_FIELDS }?.let { bad(f, "unknown field $it (id, label)") }
                UiOption(id(opt, "id", "$f.id"), text(opt, "label", "$f.label"))
            }
            list.map { it.id }.let { ids -> ids.firstOrNull { id -> ids.count { it == id } > 1 }?.let { bad(field, "two with the id $it") } }
            return list
        }
        fun points(from: JsonObject, field: String): List<UiBlock.Chart.Point> {
            val points = array(from, "points", MAX_POINTS, field).mapIndexed { i, pe ->
                val f = "$field[$i]"
                val p = pe as? JsonObject ?: bad(f, "an object {t or x, y}")
                p.keySet().firstOrNull { it !in POINT_FIELDS }?.let { bad(f, "unknown field $it (t, x, y)") }
                val time = !missing(p, "t")
                if (time == !missing(p, "x")) bad(f, "one of t (epoch milliseconds) and x (a number)")
                UiBlock.Chart.Point(number(p, if (time) "t" else "x", "$f.${if (time) "t" else "x"}"), time, if (missing(p, "y")) null else number(p, "y", "$f.y"))
            }
            if (points.any { it.time } && points.any { !it.time }) bad(field, "all with t or all with x")
            return points
        }
        return when (type) {
            "value" -> {
                val v = prim(o, "value") ?: bad("value", "a text or a number")
                val shown = when {
                    v.isString -> v.asString.takeIf { it.isNotBlank() } ?: bad("value", "a text or a number")
                    v.isNumber && v.asDouble.isFinite() -> plain(v.asDouble)
                    else -> bad("value", "a text or a number")
                }
                UiBlock.Value(text(o, "label"), shown, textOrNull(o, "unit"), textOrNull(o, "sub"), tone())
            }
            "meter" -> {
                val max = number(o, "max")
                if (max <= 0) bad("max", "a number above 0")
                UiBlock.Meter(text(o, "label"), number(o, "value"), max, textOrNull(o, "sub"))
            }
            "chart" -> chart(o, ::bad, ::text, ::textOrNull, ::missing, ::number, ::points, ::array)
            "list" -> {
                val listId = if (missing(o, "id")) null else id(o)
                val items = array(o, "items", MAX_ITEMS).mapIndexed { i, ie ->
                    val f = "items[$i]"
                    val item = ie as? JsonObject ?: bad(f, "an object {title, sub, trailing, id, actions}")
                    item.keySet().firstOrNull { it !in ITEM_FIELDS }?.let { bad(f, "unknown field $it (${ITEM_FIELDS.joinToString()})") }
                    val itemId = if (missing(item, "id")) null else id(item, "id", "$f.id")
                    val actions = if (missing(item, "actions")) emptyList() else options(item, "actions", MAX_ACTIONS, "$f.actions")
                    if ((itemId != null || actions.isNotEmpty()) && listId == null) bad("id", "a text: a list with row ids or actions needs its own id")
                    if (actions.isNotEmpty() && itemId == null) bad("$f.id", "a text: a row with actions needs its id")
                    UiBlock.Rows.Item(text(item, "title", "$f.title"), textOrNull(item, "sub", "$f.sub"), textOrNull(item, "trailing", "$f.trailing"), itemId, actions)
                }
                items.mapNotNull { it.id }.let { ids -> ids.firstOrNull { id -> ids.count { it == id } > 1 }?.let { bad("items", "two rows with the id $it") } }
                UiBlock.Rows(textOrNull(o, "label"), items, listId)
            }
            "text" -> UiBlock.Text(text(o, "text"))
            "note" -> UiBlock.Note(text(o, "text"), tone())
            "button" -> UiBlock.Button(id(o), text(o, "label"))
            "input" -> {
                val kind = INPUT_TYPES[prim(o, "kind")?.takeIf { it.isString }?.asString] ?: bad("kind", "one of ${INPUT_TYPES.keys.joinToString()}")
                val number = kind == InputType.NUMBER
                if (!number) listOf("unit", "min", "max", "step").firstOrNull { !missing(o, it) }?.let { bad(it, "only with type number") }
                val min = numberOrNull("min")
                val max = numberOrNull("max")
                if (min != null && max != null && min > max) bad("max", "a number not below min")
                val step = numberOrNull("step")?.also { if (it <= 0) bad("step", "a number above 0") }
                val value = if (missing(o, "value")) null else {
                    val v = prim(o, "value") ?: bad("value", valueWhat(kind))
                    when (kind) {
                        InputType.NUMBER -> v.takeIf { it.isNumber }?.asDouble?.takeIf { it.isFinite() && Math.abs(it) <= MAX_NUMBER }?.let(::plain) ?: bad("value", valueWhat(kind))
                        else -> v.takeIf { it.isString }?.asString?.takeIf { checked(kind, it) != null } ?: bad("value", valueWhat(kind))
                    }
                }
                UiBlock.Input(id(o), text(o, "label"), kind, value, textOrNull(o, "unit"), min, max, step, textOrNull(o, "placeholder"), textOrNull(o, "button"))
            }
            "choice" -> {
                val opts = options(o, "options", MAX_OPTIONS, "options")
                if (opts.isEmpty()) bad("options", "at least one")
                val value = if (missing(o, "value")) null else text(o, "value").takeIf { v -> opts.any { it.id == v } } ?: bad("value", "the id of one of its options")
                UiBlock.Choice(id(o), text(o, "label"), opts, value)
            }
            "toggle" -> UiBlock.Toggle(id(o), text(o, "label"), prim(o, "value")?.takeIf { it.isBoolean }?.asBoolean ?: if (missing(o, "value")) false else bad("value", "true or false"))
            else -> {
                val formats = if (missing(o, "formats")) emptySet() else array(o, "formats", SCAN_FORMATS.size).mapIndexed { i, fe ->
                    SCAN_FORMATS[(fe as? com.google.gson.JsonPrimitive)?.takeIf { it.isString }?.asString] ?: bad("formats[$i]", "one of ${SCAN_FORMATS.keys.joinToString()}")
                }.toSet()
                UiBlock.Scan(id(o), text(o, "label"), formats)
            }
        }
    }

    private fun chart(
        o: JsonObject,
        bad: (String, String) -> Nothing,
        text: (JsonObject, String, String) -> String,
        textOrNull: (JsonObject, String, String) -> String?,
        missing: (JsonObject, String) -> Boolean,
        number: (JsonObject, String, String) -> Double,
        points: (JsonObject, String) -> List<UiBlock.Chart.Point>,
        array: (JsonObject, String, Int, String) -> List<JsonElement>,
    ): UiBlock.Chart {
        val kind = (o.get("kind") as? com.google.gson.JsonPrimitive)?.takeIf { it.isString }?.asString
        if (kind != "line" && kind != "bar") bad("kind", "line or bar")
        val hasPoints = !missing(o, "points")
        val hasSeries = !missing(o, "series")
        if (hasPoints == hasSeries) bad("points", "a list, or series in its place (not both)")
        val single = if (hasPoints) points(o, "points") else emptyList()
        val series = if (!hasSeries) emptyList() else {
            val list = array(o, "series", MAX_SERIES, "series").mapIndexed { i, se ->
                val f = "series[$i]"
                val s = se as? JsonObject ?: bad(f, "an object {label, points}")
                s.keySet().firstOrNull { it !in SERIES_FIELDS }?.let { bad(f, "unknown field $it (label, points)") }
                UiBlock.Chart.Series(text(s, "label", "$f.label"), points(s, "$f.points"))
            }
            if (list.isEmpty()) bad("series", "at least one")
            if (list.map { it.points.size }.distinct().size > 1) bad("series", "points of the same number (the same slots)")
            if (list.flatMap { it.points }.let { p -> p.any { it.time } && p.any { !it.time } }) bad("series", "all with t or all with x")
            list
        }
        val all = single + series.flatMap { it.points }
        val goal = if (missing(o, "goal")) null else {
            val g = o.get("goal") as? JsonObject ?: bad("goal", "an object {y, label}")
            g.keySet().firstOrNull { it !in GOAL_FIELDS }?.let { bad("goal", "unknown field $it (y, label)") }
            UiBlock.Chart.Goal(number(g, "y", "goal.y"), textOrNull(g, "label", "goal.label"))
        }
        val ranges = if (missing(o, "ranges")) emptyList() else array(o, "ranges", RANGES.size, "ranges").mapIndexed { i, re ->
            RANGES[(re as? com.google.gson.JsonPrimitive)?.takeIf { it.isString }?.asString] ?: bad("ranges[$i]", "one of ${RANGES.keys.joinToString()}")
        }.distinct()
        if (ranges.isNotEmpty() && all.any { !it.time }) bad("ranges", "only with points with t (a time)")
        val range = if (missing(o, "range")) null else RANGES[(o.get("range") as? com.google.gson.JsonPrimitive)?.takeIf { it.isString }?.asString]?.takeIf { it in ranges }
            ?: bad("range", "one of its ranges")
        return UiBlock.Chart(text(o, "label", "label"), kind == "bar", single, textOrNull(o, "yUnit", "yUnit"), series, goal, ranges, range)
    }

    private fun valueWhat(kind: InputType) = when (kind) {
        InputType.NUMBER -> "a number"
        InputType.TEXT -> "a text of at most $MAX_TEXT characters"
        InputType.DATE -> "a date \"YYYY-MM-DD\""
        InputType.TIME -> "a time \"HH:MM\""
    }

    /** [text] as a value of an input of [kind], else null: a date, a time, a text of at most [MAX_TEXT] characters. */
    fun checked(kind: InputType, text: String): String? = when (kind) {
        InputType.TEXT -> text.takeIf { it.length <= MAX_TEXT }
        InputType.DATE -> runCatching { LocalDate.parse(text) }.getOrNull()?.toString()?.takeIf { it == text }
        InputType.TIME -> text.takeIf { TIME.matches(it) && runCatching { LocalTime.parse(it) }.isSuccess }
        InputType.NUMBER -> text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(::plain)
    }

    /**
     * Why [value] is no value for [input] (null: it is): not a number, below min or above max (the app says it before it
     * delivers, the runtime checks again), a bad date or time, a text too long. Words for the log, not for the screen.
     */
    fun refusal(input: UiBlock.Input, value: Any): String? = when (input.type) {
        InputType.NUMBER -> when {
            value !is Number || !value.toDouble().isFinite() -> "not a number"
            input.min != null && value.toDouble() < input.min!! -> "below ${plain(input.min!!)}"
            input.max != null && value.toDouble() > input.max!! -> "above ${plain(input.max!!)}"
            else -> null
        }
        else -> if (value is String && checked(input.type, value) != null) null else "not ${valueWhat(input.type)}"
    }

    private val OPTION_FIELDS = setOf("id", "label")
    private val POINT_FIELDS = setOf("t", "x", "y")
    private val SERIES_FIELDS = setOf("label", "points")
    private val GOAL_FIELDS = setOf("y", "label")
    private val ITEM_FIELDS = setOf("title", "sub", "trailing", "id", "actions")

    /** 42 for 42.0, else the number as it is. */
    fun plain(d: Double): String = if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    /** The event of a tapped button with [id], at [time]: the fields of a PulseSquaredEvent, its id the button's. */
    fun buttonJson(id: String, time: Long): String = eventJson(BUTTON_KIND, id, time, emptyMap())

    private fun eventJson(kind: String, id: String, time: Long, extra: Map<String, Any?>): String = com.google.gson.Gson().toJson(
        linkedMapOf<String, Any?>(
            "id" to id, "kind" to kind, "family" to "APP", "actor" to mapOf("type" to "USER", "id" to "user", "name" to "User"),
            "fields" to (mapOf("id" to id) + extra.filterValues { it != null }), "time" to time,
        ) + extra.filterValues { it != null },
    )

    /**
     * The kind and the handlers' JSON of [event] on [blocks] (the ones shown), or why it is not taken: no such block,
     * an option it does not have, a value it refuses. A number comes as a number, a date "YYYY-MM-DD", a time "HH:MM".
     */
    fun eventOf(blocks: List<UiBlock>, event: UiEvent, time: Long): Result<Pair<String, String>> = runCatching {
        fun no(why: String): Nothing = throw IllegalArgumentException(why)
        when (event) {
            is UiEvent.Button -> blocks.filterIsInstance<UiBlock.Button>().firstOrNull { it.id == event.id }?.let { BUTTON_KIND to buttonJson(it.id, time) } ?: no("no button ${event.id}")
            is UiEvent.Input -> {
                val input = blocks.filterIsInstance<UiBlock.Input>().firstOrNull { it.id == event.id } ?: no("no input ${event.id}")
                refusal(input, event.value)?.let { no("${event.id}: $it") }
                val v: Any = if (input.type == InputType.NUMBER) (event.value as Number).toDouble() else event.value
                INPUT_KIND to eventJson(INPUT_KIND, input.id, time, mapOf("value" to v))
            }
            is UiEvent.Choice -> {
                val c = blocks.filterIsInstance<UiBlock.Choice>().firstOrNull { it.id == event.id } ?: no("no choice ${event.id}")
                if (c.options.none { it.id == event.value }) no("${event.id}: no option ${event.value}")
                CHOICE_KIND to eventJson(CHOICE_KIND, c.id, time, mapOf("value" to event.value))
            }
            is UiEvent.Toggle -> blocks.filterIsInstance<UiBlock.Toggle>().firstOrNull { it.id == event.id }
                ?.let { TOGGLE_KIND to eventJson(TOGGLE_KIND, it.id, time, mapOf("value" to event.value)) } ?: no("no toggle ${event.id}")
            is UiEvent.Item -> {
                val list = blocks.filterIsInstance<UiBlock.Rows>().firstOrNull { it.id != null && it.id == event.list } ?: no("no list ${event.list}")
                val item = list.items.firstOrNull { it.id == event.item } ?: no("${event.list}: no row ${event.item}")
                if (event.action != null && item.actions.none { it.id == event.action }) no("${event.list}: row ${event.item} has no action ${event.action}")
                ITEM_KIND to eventJson(ITEM_KIND, item.id!!, time, mapOf("list" to list.id, "action" to event.action))
            }
            is UiEvent.Scan -> {
                val s = blocks.filterIsInstance<UiBlock.Scan>().firstOrNull { it.id == event.id } ?: no("no scan ${event.id}")
                if (s.formats.isNotEmpty() && event.format !in s.formats) no("${event.id}: format ${event.format}")
                if (event.value.isEmpty() || event.value.length > MAX_SCAN) no("${event.id}: a code of 1 to $MAX_SCAN characters")
                SCAN_KIND to eventJson(SCAN_KIND, s.id, time, mapOf("value" to event.value, "format" to SCAN_FORMATS.entries.first { it.value == event.format }.key))
            }
        }
    }

    /** The longest code a scan delivers (a QR code holds up to about 4000 characters). */
    const val MAX_SCAN = 4096

    // Kept as <id>.ui: {"today": true, "blocks": [...]}. Read through parse: blocks it refuses now (kept by an older
    // version) are not shown, so a Today card that cannot be drawn does not come back at every start.

    fun load(storage: PluginStorage, id: String): UiShown? = load(KvStoreFile(storage, "$id.$SUFFIX"))

    fun save(storage: PluginStorage, id: String, shown: UiShown?) = save(KvStoreFile(storage, "$id.$SUFFIX"), shown)

    /** Blocks of up to [MAX_BYTES] do not fit a value of the app's settings store: on the phone each plugin's are a file. */
    fun load(file: StoreFile): UiShown? = file.read()?.let { text ->
        runCatching {
            val o = JsonParser.parseString(text).asJsonObject
            val json = o.get("blocks").toString()
            UiShown(json, parse(json), o.get("today")?.asBoolean == true, o.get("at")?.takeIf { !it.isJsonNull }?.asLong)
        }.getOrNull()
    }

    fun save(file: StoreFile, shown: UiShown?) =
        file.write(shown?.let { "{\"today\":${it.today}," + (it.at?.let { a -> "\"at\":$a," } ?: "") + "\"blocks\":${it.json}}" })
}

/**
 * At most [perSecond] changes a second reach the screen and the storage; a change over that waits, and only the last
 * one waiting is shown. Not thread safe: the runtime calls it under its lock.
 */
class UiThrottle(private val perSecond: Int = JsUi.PER_SECOND) {
    private val times = ArrayDeque<Long>()

    /** 0 when a change may show at [now] (and counts), else the milliseconds until one may. */
    fun take(now: Long): Long {
        while (times.isNotEmpty() && (times.first() <= now - 1000 || times.first() > now)) times.removeFirst()
        if (times.size < perSecond) { times.addLast(now); return 0 }
        return (times.first() + 1000 - now).coerceAtLeast(1)
    }

    /** A change that waited shows at [now]. */
    fun shown(now: Long) { times.addLast(now); while (times.size > perSecond) times.removeFirst() }
}
