package io.github.excusemi.pulsesquared.history

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutExportTest {
    private val b = WorkoutMapper.map(WorkoutTestData.session(kcal = null), 1L)

    @Test fun csvHasThreeTablesAndGapsAreEmptyCells() {
        val lines = WorkoutExport.csv(listOf(b.workout), b.laps, b.samples).lines()
        assertEquals("# workouts", lines[0])
        assertEquals("start_utc_ms,sport,sport_name,end_utc_ms,total_sec,distance_km,avg_pace_s_per_km,best_pace_s_per_km,avg_speed_kmh,kcal,hr_avg,hr_max,hr_min,ascent,descent,cadence_avg_spm,cadence_max_spm,laps,has_gps,cardio_load,hr_highest_set", lines[1])
        assertEquals("1763800000000,1,Running,1763801800000,1800,5.25,343,,,,142,171,98,,,,,2,false,,", lines[2])
        assertEquals("", lines[3])
        assertEquals("# laps", lines[4])
        assertEquals("1763800000000,1,0,600,true,1.75,340,,140,160,,,,", lines[6])
        assertEquals("# minute_laps", lines[9])
        assertEquals("", lines[11])
        assertEquals("# samples", lines[12])
        assertEquals("1763800000000,1,2,20,false,332,,,,,,,", lines[16])
        // Best pace and highest cadence, when the watch gave them.
        val more = WorkoutExport.csv(listOf(b.workout.copy(bestPace = 318, cadenceMax = 186)), emptyList(), emptyList()).lines()[2].split(",")
        assertEquals(listOf("343", "318"), more.subList(6, 8))
        assertEquals("186", more[16])
    }

    private val walk = WorkoutMapper.map(
        WorkoutTestData.session(sport = 5, laps = 2).copy(
            minuteLaps = List(3) { org.avmedia.gshockapi.model.WorkoutLap(index = it, atSeconds = 60 * (it + 1), lapSeconds = 60, manual = false, distance = 0.08, pace = 750) },
        ),
        1L,
    )

    @Test fun minuteLapsAreTheirOwnTableNumberedFromZero() {
        val lines = WorkoutExport.csv(listOf(walk.workout), walk.laps, walk.samples).lines()
        val laps = lines.subList(lines.indexOf("# laps") + 2, lines.indexOf("# minute_laps") - 1)
        val minutes = lines.subList(lines.indexOf("# minute_laps") + 2, lines.indexOf("# samples") - 1)
        assertEquals(listOf("0", "1"), laps.map { it.split(',')[2] })
        assertEquals(listOf("0", "1", "2"), minutes.map { it.split(',')[2] })
        val o = JsonParser.parseString(WorkoutExport.json(listOf(walk.workout), walk.laps, walk.samples)).asJsonObject
        assertEquals(2, o.getAsJsonArray("laps").size())
        assertEquals(listOf(0, 1, 2), o.getAsJsonArray("minuteLaps").map { it.asJsonObject.get("idx").asInt })
    }

    @Test fun jsonKeepsGapsAsNullAndNamesTheUnconfirmedUnits() {
        val o = JsonParser.parseString(WorkoutExport.json(listOf(b.workout), b.laps, b.samples)).asJsonObject
        assertTrue(o.getAsJsonArray("workouts")[0].asJsonObject.get("kcal").isJsonNull)
        assertEquals(2, o.getAsJsonArray("laps").size())
        assertEquals(4, o.getAsJsonArray("samples").size())
        val unconfirmed = o.getAsJsonObject("unconfirmed")
        assertTrue(unconfirmed.get("stride").asString.contains("unconfirmed"))
        listOf("distance", "pace", "speed", "cadence").forEach { assertTrue("$it is confirmed", !unconfirmed.has(it)) }
    }
}
