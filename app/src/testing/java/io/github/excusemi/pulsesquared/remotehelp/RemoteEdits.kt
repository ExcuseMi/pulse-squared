package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.catalog.Access
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeAlarmCodec
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import java.time.LocalDate
import java.time.LocalTime

/** The changes of Remote help, checked before anything is written. Pure: each gives the new value or why not. */
object RemoteEdits {
    private val TIME = Regex("""^([01]\d|2[0-3]):[0-5]\d$""")
    private val DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")

    /** [value] as [setting] takes it on screen: a yes/no for a switch, one of a choice's values, a whole number in range, a time or a date. */
    fun settingValue(setting: CatalogSetting, value: JsonElement?): Result<Any> = runCatching {
        require(setting.access == Access.READ_WRITE) { "${setting.id} is read only" }
        val p = value?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: error("no value")
        when (val c = setting.control) {
            Control.Switch -> when {
                p.isBoolean -> p.asBoolean
                p.isString && p.asString.lowercase() in setOf("true", "on") -> true
                p.isString && p.asString.lowercase() in setOf("false", "off") -> false
                else -> error("${setting.id} takes true or false")
            }
            is Control.Choice -> c.values.firstOrNull { it.toString() == p.asString } ?: error("${setting.id} takes one of ${c.values.joinToString(", ")}")
            is Control.Stepper -> number(setting.id, p.asString, c.range).also { require((it - c.range.first) % c.step == 0) { "${setting.id} goes in steps of ${c.step}" } }
            is Control.Slider -> number(setting.id, p.asString, c.range).also { require((it - c.range.first) % c.step == 0) { "${setting.id} goes in steps of ${c.step}" } }
            is Control.Number -> number(setting.id, p.asString, c.range)
            Control.Time -> p.asString.takeIf { TIME.matches(it) } ?: error("${setting.id} takes HH:MM")
            Control.Date -> p.asString.takeIf { DATE.matches(it) && runCatching { LocalDate.parse(it) }.isSuccess } ?: error("${setting.id} takes YYYY-MM-DD")
            is Control.Text -> p.asString.also { t -> c.problem(t)?.let { error("${setting.id}: $it") } }
        }
    }

    private fun number(id: String, text: String, range: IntRange): Int {
        val n = text.trim().toIntOrNull() ?: error("$id takes a whole number")
        require(n in range) { "$id takes ${range.first} to ${range.last}" }
        return n
    }

    /**
     * The wake-up alarms after `{"list": [...]}` (all of them, as the app keeps them) or `{"patch": {"id": ..., field: value}}`
     * (one or a list of them; the fields of [WakeAlarmCodec], `"delete": true` removes it).
     */
    fun alarms(current: List<WakeAlarm>, args: JsonObject): Result<List<WakeAlarm>> = runCatching {
        val list = args.get("list")
        val patch = args.get("patch")
        when {
            list != null && patch != null -> error("list or patch, not both")
            list != null -> {
                require(list.isJsonArray) { "list is not a list" }
                list.asJsonArray.forEachIndexed { i, e -> require(e.isJsonObject) { "alarm ${i + 1} is not an object" }; checkFields(e.asJsonObject, full = true) }
                val out = WakeAlarmCodec.decode(list.toString())
                require(out.size == list.asJsonArray.size()) { "an alarm in the list could not be read" }
                require(out.map { it.id }.toSet().size == out.size) { "two alarms with the same id" }
                out
            }
            patch != null -> {
                val patches = if (patch.isJsonArray) patch.asJsonArray.toList() else listOf(patch)
                patches.fold(current) { acc, p ->
                    require(p.isJsonObject) { "a patch is not an object" }
                    apply(acc, p.asJsonObject)
                }
            }
            else -> error("needs list or patch")
        }
    }

    private fun apply(current: List<WakeAlarm>, p: JsonObject): List<WakeAlarm> {
        val id = p.str("id") ?: error("a patch needs the alarm's id")
        val i = current.indexOfFirst { it.id == id }
        if (p.get("delete")?.let { it.isJsonPrimitive && it.asBoolean } == true) {
            require(i >= 0) { "no alarm $id" }
            return current.filter { it.id != id }
        }
        checkFields(p, full = false)
        val base = (if (i >= 0) JsonParser.parseString(WakeAlarmCodec.encode(listOf(current[i]))).asJsonArray[0].asJsonObject
        else { require(p.has("time")) { "a new alarm needs a time" }; JsonObject() })
        p.entrySet().forEach { (k, v) -> if (k != "delete") base.add(k, v) }
        val made = WakeAlarmCodec.decode(JsonArray().apply { add(base) }.toString()).singleOrNull() ?: error("alarm $id could not be made")
        return if (i >= 0) current.toMutableList().also { it[i] = made } else current + made
    }

    private val FIELDS = setOf("id", "name", "on", "time", "days", "appointment", "free", "holiday", "level", "window", "heavy", "awakeCheck", "alsoWhenUp", "delete")

    /** The fields the codec would drop or bend quietly are refused out loud. */
    private fun checkFields(o: JsonObject, full: Boolean) {
        o.keySet().firstOrNull { it !in FIELDS }?.let { error("unknown field $it (known: ${FIELDS.sorted().joinToString(", ")})") }
        if (full) require(o.str("id") != null && o.str("time") != null) { "each alarm needs an id and a time" }
        o.str("id")?.let { require(it.isNotBlank() && it.length <= 64) { "bad id" } }
        o.get("time")?.let { require(it.isJsonPrimitive && TIME.matches(it.asString)) { "time takes HH:MM" } }
        o.get("days")?.let { d ->
            require(d.isJsonPrimitive && d.asString.split(',').filter { it.isNotBlank() }.all { it.trim().toIntOrNull() in 1..7 }) { "days takes \"1,2,3\" (1 Monday to 7 Sunday)" }
        }
        o.get("level")?.let { l -> require(l.isJsonPrimitive && WakeLevel.entries.any { it.name == l.asString }) { "level takes ${WakeLevel.entries.joinToString(" or ")}" } }
        o.get("window")?.let { w -> require(w.isJsonPrimitive && w.asString.toIntOrNull() in WakeAlarm.WINDOWS) { "window takes ${WakeAlarm.WINDOWS.joinToString(", ")}" } }
        for (k in listOf("on", "heavy", "awakeCheck", "alsoWhenUp")) o.get(k)?.let { require(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) { "$k takes true or false" } }
        for (k in listOf("free", "holiday")) o.get(k)?.takeIf { !it.isJsonNull }?.let { f ->
            require(f.isJsonPrimitive && f.asString.split(',').let { p -> p.size == 2 && Mode.entries.any { it.name == p[0] } && p[1].toIntOrNull() in 0 until 1440 }) {
                "$k takes \"SAME,540\", \"OFF,540\" or \"OTHER,<minutes>\""
            }
        }
        o.get("appointment")?.takeIf { !it.isJsonNull }?.let { a ->
            require(a.isJsonObject) { "appointment is an object {before, calendars, earliest, fallback}" }
            a.asJsonObject.get("earliest")?.let { require(it.isJsonPrimitive && TIME.matches(it.asString)) { "earliest takes HH:MM" } }
            a.asJsonObject.get("before")?.let { b ->
                val r = io.github.excusemi.pulsesquared.wakeup.WakeAlarm.BEFORE_RANGE
                require(b.isJsonPrimitive && runCatching { b.asInt }.getOrNull() in r) { "before takes minutes, ${r.first} to ${r.last}" }
            }
        }
    }

    /**
     * The one-off days after `{"date": "YYYY-MM-DD", "time": "HH:MM" | "skip" | "clear", "alarm": id?}`: that day at
     * another time, no wake-up that day, or back to the plan. Without an alarm it holds for every alarm.
     */
    fun oneOff(current: List<OneOff>, alarms: List<WakeAlarm>, args: JsonObject, today: LocalDate): Result<List<OneOff>> = runCatching {
        val date = args.str("date")?.takeIf { DATE.matches(it) }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: error("date takes YYYY-MM-DD")
        require(!date.isBefore(today)) { "$date is over" }
        val alarm = args.str("alarm")?.also { a -> require(alarms.any { it.id == a }) { "no alarm $a" } }
        val what = args.str("time") ?: error("time takes HH:MM, skip or clear")
        val kept = current.filter { !(it.date == date && it.alarmId == alarm) }
        when {
            what == "clear" -> kept
            what == "skip" -> kept + OneOff(date, alarm, null)
            TIME.matches(what) -> kept + OneOff(date, alarm, LocalTime.parse(what))
            else -> error("time takes HH:MM, skip or clear")
        }
    }

    /** The one-off days of alarms that are gone are gone too. */
    fun oneOffsOf(oneOffs: List<OneOff>, alarms: List<WakeAlarm>): List<OneOff> = oneOffs.filter { o -> o.alarmId == null || alarms.any { it.id == o.alarmId } }

    /**
     * A calendar's reminder setup after `{"patch": {k: v}}`, keys: on, leadMinutes (minutes before the start,
     * 0..[CalendarSetup.MAX_LEAD]: one number, a list "10,0" or a JSON list, at most [CalendarSetup.MAX_LEADS], each its own reminder),
     * eveningBefore, eveningMinutes, allDay, waitUntil (start|end|morning), remindOn (watch|phone|both),
     * earlyHomeMinutes (one of [CalendarSetup.EARLY_HOME]). Anything else, or a value out of range, is refused.
     */
    fun calendarSetup(before: io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup, args: JsonObject):
        Result<io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup> = runCatching {
        val patch = args.get("patch")?.takeIf { it.isJsonObject }?.asJsonObject ?: error("no patch")
        require(patch.size() > 0) { "empty patch" }
        var s = before
        fun bool(e: JsonElement): Boolean = e.asJsonPrimitive.let { p -> if (p.isBoolean) p.asBoolean else p.asString.lowercase().let { v -> require(v in setOf("true", "false", "on", "off")) { "not a yes/no: $v" }; v == "true" || v == "on" } }
        fun int(e: JsonElement): Int = e.asJsonPrimitive.let { p -> if (p.isNumber) p.asInt else p.asString.toIntOrNull() ?: error("not a number: ${p.asString}") }
        /** One number, "10,0" or [10, 0]: each 0..MAX_LEAD, at most MAX_LEADS, each once. */
        fun leads(v: JsonElement): List<Int> {
            val C = io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup.Companion
            val list = if (v.isJsonArray) v.asJsonArray.map(::int)
                else if (v.asJsonPrimitive.isNumber) listOf(v.asInt)
                else v.asString.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: error("leadMinutes: not a number: $it") }
            require(list.isNotEmpty()) { "leadMinutes: at least one" }
            require(list.all { it in 0..C.MAX_LEAD }) { "leadMinutes: each 0..${C.MAX_LEAD}" }
            require(list.distinct().size <= C.MAX_LEADS) { "leadMinutes: at most ${C.MAX_LEADS}" }
            return C.leads(list)
        }
        for ((k, v) in patch.entrySet()) {
            require(v.isJsonPrimitive || (k == "leadMinutes" && v.isJsonArray)) { "$k: not a value" }
            s = when (k) {
                "on" -> s.copy(on = bool(v))
                "leadMinutes" -> s.copy(leads = leads(v))
                "eveningBefore" -> s.copy(eveningBefore = bool(v))
                "eveningMinutes" -> int(v).also { require(it in 0 until 24 * 60) { "eveningMinutes: 0..1439" } }.let { s.copy(eveningMinutes = it) }
                "allDay" -> s.copy(allDay = bool(v))
                "waitUntil" -> io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil.entries.firstOrNull { it.key == v.asString } ?.let { s.copy(waitUntil = it) } ?: error("waitUntil: start, end or morning")
                "remindOn" -> io.github.excusemi.pulsesquared.providers.core.RemindOn.entries.firstOrNull { it.key == v.asString }?.let { s.copy(remindOn = it) } ?: error("remindOn: watch, phone or both")
                "earlyHomeMinutes" -> int(v).also { require(it in io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup.EARLY_HOME) { "earlyHomeMinutes: one of ${io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup.EARLY_HOME}" } }.let { s.copy(earlyHomeMinutes = it) }
                else -> error("unknown key $k")
            }
        }
        s
    }
}
