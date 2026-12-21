package io.github.excusemi.pulsesquared.tide

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideUserPointCodec

/**
 * How the app fills the watch's four tide slots: [AUTOMATIC] the nearest station in the app slot and the next three
 * nearest in the free own point slots ([FixedPorts.autoPicks]), [FIXED] up to four chosen ports.
 */
enum class TideMode { AUTOMATIC, FIXED }

/** What the app last wrote into an own point slot for a fixed port: the station ([hash]), the day and summer time it was computed for, the point. */
data class WrittenPoint(val hash: String, val date: String, val summer: Boolean, val hour: Int, val minute: Int, val lat: Double, val lon: Double)

/** One write of a fixed ports run: the port record into the app slot, or an own point (1 to 3) with its high tide. */
sealed interface SlotWrite {
    data class AppPort(val station: TideStation) : SlotWrite
    data class UserPoint(val n: Int, val station: TideStation, val point: TideUserPointCodec.Point, val date: LocalDate) : SlotWrite
}

/**
 * Fixed ports: port 1 goes into the app slot (the full record, exact), ports 2 to 4 into own points 1 to 3 (one high
 * tide a day, which the watch extends with a standard cycle). Android-free.
 */
object FixedPorts {
    const val SLOTS = 4

    /** 12 h 25 min, the cycle the watch extends an own point's high tide with. */
    const val CYCLE_MIN = 12 * 60 + 25
    private const val DAY_MIN = 24 * 60

    /** The source value (`2E 02` index 0) that shows fixed port [slot] (1 to 4): 4 for the app slot, own point 1 to 3 for the others. */
    fun source(slot: Int): Int = if (slot == 1) TideSettingCodec.SOURCE_APP_PORT else slot - 1

    /** The fixed port shown for a source value, or null (preset port, unknown). */
    fun slotOf(source: Int?): Int? = when (source) {
        TideSettingCodec.SOURCE_APP_PORT -> 1
        1, 2, 3 -> source + 1
        else -> null
    }

    /**
     * The port's local time: the phone's zone when it has the port's standard offset (its summer time then follows
     * the phone's rules), else the fixed standard offset (no summer time).
     */
    fun portZone(station: TideStation, phone: ZoneId, at: Instant): ZoneId {
        val std = station.zoneQuarterHours * 15 * 60
        return if (phone.rules.getStandardOffset(at).totalSeconds == std) phone else ZoneOffset.ofTotalSeconds(std)
    }

    /** True when the port's local time is in summer time on [date] (at noon). */
    fun summer(zone: ZoneId, date: LocalDate): Boolean = zone.rules.isDaylightSavings(date.atTime(12, 0).atZone(zone).toInstant())

    /**
     * The own point for [station] on [date] in [zone]: the high tide nearest the start of that day, as the port's wall
     * clock from midnight, an hour earlier in summer time (the flag of the day, at noon), and 12 h 25 min later when
     * that leaves the day. [shownHighTideMinute] is the way back. Null when the station cannot predict.
     */
    fun userPoint(station: TideStation, date: LocalDate, zone: ZoneId): TideUserPointCodec.Point? {
        if (!TideHarmonics.canPredict(station)) return null
        val start = date.atStartOfDay(zone).toEpochSecond()
        val highs = TideCurve.extremes(TideHarmonics.levels(station, start - WINDOW_SEC, start + WINDOW_SEC)).filter { it.high }
        val high = highs.minByOrNull { Math.abs(it.atSec - start) } ?: return null
        val isSummer = summer(zone, date)
        // The port's wall clock from the day's midnight, not the minutes gone by: on the two clock-change days those
        // differ by the hour, and the watch applies the day's one summer flag to the clock time it is given. The
        // 12 h 25 min step is real time, so a step across the change lands on the wall clock of that later moment.
        fun clock(sec: Long): Int = Math.floorDiv(java.time.temporal.ChronoUnit.SECONDS.between(date.atStartOfDay(),
            java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochSecond(sec), zone)), 60L).toInt() - if (isSummer) 60 else 0
        var at = high.atSec
        var minute = clock(at)
        while (minute < 0) { at += CYCLE_MIN * 60L; minute = clock(at) }
        while (minute >= DAY_MIN) { at -= CYCLE_MIN * 60L; minute = clock(at) }
        val p = TideUserPointCodec.Point(minute / 60, minute % 60, round2(station.latitude), round2(station.longitude), station.zoneQuarterHours / 4f, isSummer)
        return p.takeIf { TideUserPointCodec.valid(it) }
    }

    /** Minutes from the start of the day of the high tide to write: [fromStart] (may be before midnight), an hour earlier in summer time, kept inside the day by the cycle. */
    fun highTideMinute(fromStart: Int, summer: Boolean): Int {
        var m = fromStart - if (summer) 60 else 0
        while (m < 0) m += CYCLE_MIN
        while (m >= DAY_MIN) m -= CYCLE_MIN
        return m
    }

    /**
     * The high tide of an own point as the port's clock says it: the point holds standard time and the watch adds the
     * hour in summer time ([highTideMinute]), so the page does the same; kept inside the day by the cycle.
     */
    fun shownHighTideMinute(p: TideUserPointCodec.Point): Int {
        var m = p.hour * 60 + p.minute + if (p.summerTime) 60 else 0
        while (m >= DAY_MIN) m -= CYCLE_MIN
        return m
    }

    /** The writes for [picks] (port 1 to 4, null for an empty slot) on the day [now] in each port's zone. */
    fun plan(picks: List<TideStation?>, phone: ZoneId, now: Instant): List<SlotWrite> = picks.take(SLOTS).mapIndexedNotNull { i, s ->
        s ?: return@mapIndexedNotNull null
        if (i == 0) {
            SlotWrite.AppPort(s)
        } else {
            val zone = portZone(s, phone, now)
            val date = now.atZone(zone).toLocalDate()
            userPoint(s, date, zone)?.let { SlotWrite.UserPoint(i, s, it, date) }
        }
    }

    /** True when the point on the watch is the one the app wrote (the watch keeps latitude and longitude to 0.01). */
    fun matches(p: TideUserPointCodec.Point, w: WrittenPoint): Boolean =
        p.hour == w.hour && p.minute == w.minute && Math.abs(p.latitude - w.lat) < 0.006 && Math.abs(p.longitude - w.lon) < 0.006

    /** Own points (1 to 3) on the watch that the person set (not the factory values, not written by the app). */
    fun foreign(points: List<TideUserPointCodec.Point?>, written: Map<Int, WrittenPoint>): List<Int> = points.mapIndexedNotNull { i, p ->
        val n = i + 1
        if (p == null || TideUserPointCodec.isFactory(p)) null else if (written[n]?.let { matches(p, it) } == true) null else n
    }

    /**
     * The daily refresh: in fixed mode, when an own point slot with a port holds a high tide of another day, of
     * another summer time, of another station, or none written yet.
     */
    fun refreshDue(mode: TideMode, picks: List<TideStation?>, written: Map<Int, WrittenPoint>, phone: ZoneId, now: Instant): Boolean =
        mode == TideMode.FIXED && pointsDue(picks, written, phone, now)

    /** An own point slot with a port ([picks] 2 to 4) holds a high tide of another day, summer time or station, or none yet. */
    fun pointsDue(picks: List<TideStation?>, written: Map<Int, WrittenPoint>, phone: ZoneId, now: Instant): Boolean =
        picks.drop(1).take(SLOTS - 1).withIndex().any { (i, s) ->
            s ?: return@any false
            val zone = portZone(s, phone, now)
            val date = now.atZone(zone).toLocalDate()
            val w = written[i + 1]
            w == null || w.hash != TidePorts.hash(s) || w.date != date.toString() || w.summer != summer(zone, date)
        }

    /**
     * Automatic, four ports: port 1 (the app slot, exact) is the nearest station, as the one port was before; ports 2
     * to 4 (own points) the next nearest that can predict a high tide, leaving out one at the same place (to 0.01
     * degree, what an own point keeps) as an earlier port. Only stations within [TidePorts.USABLE_KM]; a slot with
     * none is null. All null without a position.
     */
    fun autoPicks(here: Place?, stations: List<TideStation>): List<TideStation?> {
        val none = List<TideStation?>(SLOTS) { null }
        here ?: return none
        val near = stations.map { it to SeaPoint.distanceKm(here.lat, here.lon, it.latitude, it.longitude) }
            .filter { it.second <= TidePorts.USABLE_KM }.sortedBy { it.second }.map { it.first }
        val first = near.firstOrNull() ?: return none
        val picks = mutableListOf(first)
        for (s in near.drop(1)) {
            if (picks.size == SLOTS) break
            if (!TideHarmonics.canPredict(s) || picks.any { samePlace(it, s) }) continue
            picks += s
        }
        return picks + List(SLOTS - picks.size) { null }
    }

    private fun samePlace(a: TideStation, b: TideStation) = round2(a.latitude) == round2(b.latitude) && round2(a.longitude) == round2(b.longitude)

    /**
     * Automatic keeps the own points up to date while the person stays with it: the mode is automatic, the app port was
     * sent automatically, and the watch shows it or an own point the app wrote.
     */
    fun autoActive(mode: TideMode, setting: TideSettingCodec.Setting?, sent: SentPort?, written: Map<Int, WrittenPoint>): Boolean =
        mode == TideMode.AUTOMATIC && sent?.auto == true && when (val src = setting?.source) {
            TideSettingCodec.SOURCE_APP_PORT -> setting.appPort == sent.id
            1, 2, 3 -> written.containsKey(src)
            else -> false
        }

    /** The station list of a pick: with no [query] the port list (nearest first and the person's own), else every match by name, nearest first. */
    fun search(query: String, here: Place?, all: List<TideStation>, own: List<TideStation>, limit: Int = 50): List<TideStation> {
        val q = query.trim()
        if (q.isEmpty()) return TidePorts.pickList(here, all, own)
        val found = (own + all.filter { a -> own.none { it.name == a.name } }).filter { it.name.contains(q, ignoreCase = true) }
        val sorted = if (here == null) found.sortedBy { it.name } else found.sortedBy { SeaPoint.distanceKm(here.lat, here.lon, it.latitude, it.longitude) }
        return sorted.take(limit)
    }

    /** A pick as kept: name and position (two stations may share a name). */
    fun key(s: TideStation): String = "${s.name}|${round2(s.latitude)}|${round2(s.longitude)}"

    fun find(key: String?, stations: List<TideStation>): TideStation? = key?.let { k -> stations.firstOrNull { key(it) == k } }

    private fun round2(v: Double) = Math.round(v * 100) / 100.0

    /** Hours of curve on each side of midnight: the nearest high is always within one cycle. */
    private const val WINDOW_SEC = 9 * 3600L
}

/** The mode, the picks (station keys), the slot to show and what the app wrote into each own point slot, per watch. */
class FixedPortsStore(private val watches: WatchStore) {
    fun mode(watch: String): TideMode = if (watches.get(watch, MODE)?.value == TideMode.FIXED.name) TideMode.FIXED else TideMode.AUTOMATIC

    fun setMode(watch: String, mode: TideMode) = watches.put(watch, MODE, mode.name)

    /** Four keys, null for an empty slot. */
    fun picks(watch: String): List<String?> {
        val raw = watches.get(watch, PICKS)?.value
        val list = raw?.let { r -> runCatching { JsonParser.parseString(r).asJsonArray.map { if (it.isJsonNull) null else it.asString } }.getOrNull() } ?: emptyList()
        return List(FixedPorts.SLOTS) { list.getOrNull(it) }
    }

    fun setPicks(watch: String, keys: List<String?>) =
        watches.put(watch, PICKS, JsonArray().apply { List(FixedPorts.SLOTS) { keys.getOrNull(it) }.forEach { if (it == null) add(JsonNull.INSTANCE) else add(it) } }.toString())

    fun active(watch: String): Int = watches.get(watch, ACTIVE)?.value?.toIntOrNull()?.takeIf { it in 1..FixedPorts.SLOTS } ?: 1

    fun setActive(watch: String, slot: Int) = watches.put(watch, ACTIVE, slot.toString())

    fun written(watch: String): Map<Int, WrittenPoint> {
        val raw = watches.get(watch, WRITTEN)?.value ?: return emptyMap()
        val o = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return emptyMap()
        return o.entrySet().mapNotNull { (k, v) ->
            runCatching {
                val p = v.asJsonObject
                k.toInt() to WrittenPoint(p["hash"].asString, p["date"].asString, p["summer"].asBoolean, p["hour"].asInt, p["minute"].asInt, p["lat"].asDouble, p["lon"].asDouble)
            }.getOrNull()
        }.toMap()
    }

    fun setWritten(watch: String, n: Int, w: WrittenPoint) {
        val all = written(watch) + (n to w)
        watches.put(watch, WRITTEN, JsonObject().apply {
            all.forEach { (k, p) ->
                add(k.toString(), JsonObject().apply {
                    addProperty("hash", p.hash); addProperty("date", p.date); addProperty("summer", p.summer)
                    addProperty("hour", p.hour); addProperty("minute", p.minute); addProperty("lat", p.lat); addProperty("lon", p.lon)
                })
            }
        }.toString())
    }

    companion object {
        const val MODE = "tide.mode"
        const val PICKS = "tide.fixed_picks"
        const val ACTIVE = "tide.fixed_active"
        const val WRITTEN = "tide.fixed_written"
    }
}
