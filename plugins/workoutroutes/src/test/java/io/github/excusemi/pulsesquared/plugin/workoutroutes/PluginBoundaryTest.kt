package io.github.excusemi.pulsesquared.plugin.workoutroutes

import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugin sees the app only through plugin-api, ships the map, reads routes only, and has a card only where there is a line. */
class PluginBoundaryTest {
    private val module = File(".").canonicalFile
    private val sources = File(module, "src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test fun sourcesImportNoAppClass() {
        assertTrue("found no sources in ${module.path}", sources.size >= 4)
        val allowed = listOf("io.github.excusemi.pulsesquared.plugin.api.", "io.github.excusemi.pulsesquared.plugin.workoutroutes.")
        val hits = sources.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val t = l.trim()
                (t.startsWith("import ") && t.removePrefix("import ").let { it.startsWith("io.github.excusemi.pulsesquared.") && allowed.none(it::startsWith) }) ||
                    Regex("io\\.github\\.excusemi\\.pulsesquared\\.(ui|history|theme|i18n|runlocation)\\.").containsMatchIn(t)
            }.map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }
        assertTrue("reach-in past plugin-api:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    @Test fun theOnlyProjectDependencyIsPluginApiAndTheMapIsHere() {
        val build = File(module, "build.gradle").readText()
        assertEquals(listOf(":plugin-api"), Regex("""project\('([^']+)'\)""").findAll(build).map { it.groupValues[1] }.toList())
        assertTrue(build.contains("libs.osmdroid"))
        val app = File(module, "../../app/build.gradle").readText()
        assertTrue("osmdroid left the app", !app.contains("libs.osmdroid"))
    }

    @Test fun theHostFindsThePluginThroughServiceLoader() {
        val service = File(module, "src/main/resources/META-INF/services/io.github.excusemi.pulsesquared.plugin.api.WatchPlugin")
        assertEquals(WorkoutRoutesPlugin::class.java.name, service.readText().trim())
    }

    @Test fun itReadsRoutesOnly() {
        assertEquals(setOf(DataUse.ROUTES), WorkoutRoutesPlugin().access.reads)
    }

    @Test fun aCardOnlyWhereThereIsALine() {
        val ui = WorkoutRoutesPlugin().ui
        fun pos(t: Long) = RoutePosition(Instant.ofEpochMilli(t), 51.0 + t * 1e-8, -30.0)
        assertNull(ui.workoutCard(WorkoutView(WatchId("w"), null)))
        assertEquals("Route", ui.workoutCard(WorkoutView(WatchId("w"), null, current = pos(0))))
        val past = io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord("1", Instant.EPOCH, sport = 1, sportName = "Running")
        assertNull(ui.workoutCard(WorkoutView(WatchId("w"), past, phoneRoute = listOf(listOf(pos(0))))))
        assertEquals("Route", ui.workoutCard(WorkoutView(WatchId("w"), past, phoneRoute = listOf(listOf(pos(0), pos(3_000))))))
    }
}
