package io.github.excusemi.pulsesquared.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every workout unit the views show is confirmed on the watch (km, kcal, steps per minute), so no workout view says
 * that units are not confirmed: such a line would only appear where nothing unconfirmed is shown.
 */
class WorkoutNoUnitsNoteTest {
    private val views = listOf(
        "ui/health/history/WorkoutModels.kt", "ui/health/history/WorkoutShare.kt",
        "ui/activities/ActivitiesScreen.kt",
    ).map { File("src/main/java/io/github/excusemi/pulsesquared/$it") }

    @Test fun noWorkoutViewSaysUnitsAreNotConfirmed() {
        assertTrue(views.all { it.isFile })
        val note = Regex("""not (yet )?confirmed|unconfirmed|units are""", RegexOption.IGNORE_CASE)
        for (f in views) {
            val shown = Regex("\"([^\"\\\\]|\\\\.)*\"").findAll(f.readText()).map { it.value }.filter { note.containsMatchIn(it) }.toList()
            assertTrue("${f.name} shows ${shown.joinToString()}", shown.isEmpty())
        }
    }
}
