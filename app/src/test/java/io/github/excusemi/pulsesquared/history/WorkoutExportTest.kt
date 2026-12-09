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
        assertEquals("start_utc_ms,sport,sport_name,end_utc_ms,total_sec,distance_km,avg_pace_s_per_km,avg_speed_kmh,kcal,hr_avg,hr_max,hr_min,ascent,descent,cadence_avg_spm,laps,has_gps,cardio_load,hr_highest_set", lines[1])
        assertEquals("1763800000000,1,Running,1763801800000,1800,5.25,343,,,142,171,98,,,,2,false,,", lines[2])
        assertEquals("", lines[3])
        assertEquals("# laps", lines[4])
        assertEquals("1763800000000,1,0,600,true,1.75,340,,140,160,,,,", lines[6])
        assertEquals("# samples", lines[9])
        assertEquals("1763800000000,1,2,20,false,332,,,,,,,", lines[13])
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
