package io.github.excusemi.pulsesquared.history

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The files one workout can be exported as. GPX only with a route. */
enum class WorkoutFormat(val ext: String, val mime: String) {
    GPX("gpx", "application/gpx+xml"), TCX("tcx", "application/vnd.garmin.tcx+xml"), FIT("fit", "application/vnd.ant.fit"), CSV("csv", "text/csv");

    companion object {
        fun offered(hasRoute: Boolean): List<WorkoutFormat> = if (hasRoute) entries else entries - GPX
    }
}

/** One workout as GPX 1.1, TCX v2 or CSV text, and its file name. Unknown values are left out. Pure. */
object WorkoutFiles {
    private const val CREATOR = "Pulse Squared"
    private val NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.US)

    /** "pulse-squared-running-2026-11-22-0826.gpx": the sport and the start in [zone]. */
    fun name(w: WorkoutRow, format: WorkoutFormat, zone: ZoneId): String {
        val sport = w.sportName.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "workout" }
        return "pulse-squared-$sport-${NAME_TIME.format(Instant.ofEpochMilli(w.startMs).atZone(zone))}.${format.ext}"
    }

    fun bytes(format: WorkoutFormat, t: WorkoutTrack): ByteArray? = when (format) {
        WorkoutFormat.GPX -> gpx(t)?.toByteArray()
        WorkoutFormat.TCX -> tcx(t).toByteArray()
        WorkoutFormat.FIT -> WorkoutFit.write(t)
        WorkoutFormat.CSV -> csv(t).toByteArray()
    }

    /** UTC with Z: "2026-11-22T08:26:00Z" (milliseconds only when there are any). */
    fun time(ms: Long): String = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))

    /** The route with a time per point and the heart rate as Garmin's TrackPointExtension; null without a route. */
    fun gpx(t: WorkoutTrack): String? {
        val placed = t.points.filter { it.lat != null && it.lon != null }
        if (placed.isEmpty()) return null
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<gpx version=\"1.1\" creator=\"$CREATOR\" xmlns=\"http://www.topografix.com/GPX/1/1\"")
            append(" xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\"")
            append(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
            append(" xsi:schemaLocation=\"http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd")
            append(" http://www.garmin.com/xmlschemas/TrackPointExtension/v1 http://www.garmin.com/xmlschemas/TrackPointExtensionv1.xsd\">\n")
            append("  <metadata>\n    <name>").append(xml(t.workout.sportName)).append("</name>\n    <time>").append(time(t.workout.startMs)).append("</time>\n  </metadata>\n")
            append("  <trk>\n    <name>").append(xml(t.workout.sportName)).append("</name>\n    <type>").append(t.sport.gpx).append("</type>\n")
            placed.groupBy { it.segment }.toSortedMap().values.forEach { seg ->
                append("    <trkseg>\n")
                seg.forEach { p ->
                    append("      <trkpt lat=\"").append(deg(p.lat!!)).append("\" lon=\"").append(deg(p.lon!!)).append("\">")
                    append("<time>").append(time(p.timeMs)).append("</time>")
                    p.hr?.let { append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>").append(it).append("</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions>") }
                    append("</trkpt>\n")
                }
                append("    </trkseg>\n")
            }
            append("  </trk>\n</gpx>\n")
        }
    }

    /**
     * Training Center Database v2: one Activity, one Lap per watch lap (one for the whole without), each with its
     * Track of the points in its time. Elements in the schema's order; DistanceMeters and Calories are required, 0 when unknown.
     */
    fun tcx(t: WorkoutTrack): String = buildString {
        val bike = t.sport == TrackSport.BIKING
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\"")
        append(" xmlns:ns3=\"http://www.garmin.com/xmlschemas/ActivityExtension/v2\"")
        append(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
        append(" xsi:schemaLocation=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2 http://www.garmin.com/xmlschemas/TrainingCenterDatabasev2.xsd\">\n")
        append("  <Activities>\n    <Activity Sport=\"").append(t.sport.tcx).append("\">\n")
        append("      <Id>").append(time(t.workout.startMs)).append("</Id>\n")
        val totals = t.lapTotals()
        t.laps.forEachIndexed { i, lap ->
            val s = totals[i]
            append("      <Lap StartTime=\"").append(time(lap.fromMs)).append("\">\n")
            append("        <TotalTimeSeconds>").append(s.timerSec).append("</TotalTimeSeconds>\n")
            append("        <DistanceMeters>").append(metres(s.distanceM ?: 0.0)).append("</DistanceMeters>\n")
            append("        <Calories>").append((s.kcal ?: 0).coerceAtMost(65535)).append("</Calories>\n")
            s.hrAvg?.takeIf { it in 1..255 }?.let { append("        <AverageHeartRateBpm><Value>").append(it).append("</Value></AverageHeartRateBpm>\n") }
            s.hrMax?.takeIf { it in 1..255 }?.let { append("        <MaximumHeartRateBpm><Value>").append(it).append("</Value></MaximumHeartRateBpm>\n") }
            append("        <Intensity>Active</Intensity>\n")
            if (bike) s.cadence?.takeIf { it <= 254 }?.let { append("        <Cadence>").append(it).append("</Cadence>\n") }
            append("        <TriggerMethod>").append(if (lap.lap == null || lap.lap.manual) "Manual" else "Distance").append("</TriggerMethod>\n")
            val last = i == t.laps.lastIndex
            val points = t.points.filter { it.timeMs >= lap.fromMs && (it.timeMs < lap.toMs || last && it.timeMs <= lap.toMs) }
            if (points.isNotEmpty()) {
                append("        <Track>\n")
                points.forEach { p ->
                    append("          <Trackpoint><Time>").append(time(p.timeMs)).append("</Time>")
                    if (p.lat != null && p.lon != null) append("<Position><LatitudeDegrees>").append(deg(p.lat)).append("</LatitudeDegrees><LongitudeDegrees>").append(deg(p.lon)).append("</LongitudeDegrees></Position>")
                    p.distanceM?.let { append("<DistanceMeters>").append(metres(it)).append("</DistanceMeters>") }
                    p.hr?.let { append("<HeartRateBpm><Value>").append(it).append("</Value></HeartRateBpm>") }
                    p.cadence?.let { c ->
                        if (bike) { if (c <= 254) append("<Cadence>").append(c).append("</Cadence>") }
                        else append("<Extensions><ns3:TPX><ns3:RunCadence>").append(t.sport.cadence(c).coerceAtMost(254)).append("</ns3:RunCadence></ns3:TPX></Extensions>")
                    }
                    append("</Trackpoint>\n")
                }
                append("        </Track>\n")
            }
            if (!bike) s.cadence?.let { append("        <Extensions><ns3:LX><ns3:AvgRunCadence>").append(t.sport.cadence(it).coerceAtMost(254)).append("</ns3:AvgRunCadence></ns3:LX></Extensions>\n") }
            append("      </Lap>\n")
        }
        append("    </Activity>\n  </Activities>\n</TrainingCenterDatabase>\n")
    }

    /** One row per point: time (UTC), seconds since the start, heart rate, position, distance and cadence (steps per minute); empty where unknown. */
    fun csv(t: WorkoutTrack): String = buildString {
        append("time_utc,elapsed_s,heart_rate_bpm,latitude,longitude,distance_m,cadence_spm\n")
        t.points.forEach { p ->
            append(time(p.timeMs)).append(',').append((p.timeMs - t.workout.startMs) / 1000).append(',')
            append(p.hr ?: "").append(',').append(p.lat?.let(::deg) ?: "").append(',').append(p.lon?.let(::deg) ?: "").append(',')
            append(p.distanceM?.let(::metres) ?: "").append(',').append(p.cadence ?: "").append('\n')
        }
    }

    private fun deg(v: Double) = "%.7f".format(Locale.US, v)
    private fun metres(v: Double) = "%.1f".format(Locale.US, v)
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
