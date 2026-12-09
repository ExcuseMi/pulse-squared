package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.backup.AppDataTransfer
import io.github.excusemi.pulsesquared.ui.health.history.savedFor
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Choosing workouts, the saved marks and the names of what a save writes. */
class WorkoutUploadsTest {
    private val start = Instant.parse("2026-11-22T07:26:00Z").toEpochMilli()
    private val run = WorkoutRow(start, 1, "Running")
    private val walk = WorkoutRow(start + 86_400_000, 5, "Walking")
    private val ride = WorkoutRow(start + 2 * 86_400_000, 8, "Biking")
    private val all = listOf(ride, walk, run)
    private val utc = ZoneId.of("UTC")

    @Test fun aWorkoutIsKeyedByItsStartAndSport() {
        assertEquals("$start:1", WorkoutUploads.key(run))
        assertTrue(WorkoutUploads.key(run) != WorkoutUploads.key(run.copy(sport = 2)))
    }

    @Test fun aLongPressStartsWithThatWorkoutAndATapAddsOrRemoves() {
        var s = WorkoutSelection.start(walk)
        assertEquals(listOf(walk), WorkoutSelection.of(s, all))
        s = WorkoutSelection.toggle(s, run)
        assertEquals(listOf(walk, run), WorkoutSelection.of(s, all)) // in the list's order
        s = WorkoutSelection.toggle(s, walk)
        assertEquals(listOf(run), WorkoutSelection.of(s, all))
        s = WorkoutSelection.toggle(s, run)
        assertTrue(s.isEmpty())
    }

    @Test fun selectNotYetSavedAddsOnlyTheOnesNotSavedForThatSite() {
        val saved = setOf(WorkoutUploads.key(run))
        assertEquals(listOf(ride, walk), WorkoutUploads.notSaved(all, saved))
        // The ones chosen already stay chosen, also a saved one.
        val s = WorkoutSelection.addNotSaved(WorkoutSelection.start(run), all, saved)
        assertEquals(all, WorkoutSelection.of(s, all))
        assertEquals(listOf(ride, walk), WorkoutSelection.of(WorkoutSelection.addNotSaved(emptySet(), all, saved), all))
        assertTrue(WorkoutSelection.addNotSaved(emptySet(), all, all.map(WorkoutUploads::key).toSet()).isEmpty())
    }

    @Test fun marksArePerSite() {
        val saved = mapOf(UploadSite.STRAVA to setOf(WorkoutUploads.key(run), WorkoutUploads.key(walk)), UploadSite.GARMIN to setOf(WorkoutUploads.key(run)))
        assertEquals(listOf(UploadSite.STRAVA, UploadSite.GARMIN), savedFor(run, saved))
        assertEquals(listOf(UploadSite.STRAVA), savedFor(walk, saved))
        assertEquals(emptyList<UploadSite>(), savedFor(ride, saved))
    }

    @Test fun theMarksTravelWithExportData() {
        assertTrue(WorkoutUploadMarks.PREFS in AppDataTransfer.EXPORT_PREFS)
        assertEquals(emptySet<String>(), AppDataTransfer.EXPORT_PREFS[WorkoutUploadMarks.PREFS])
        val prefs = AppDataTransfer.exportPrefs(mapOf(WorkoutUploadMarks.PREFS to mapOf("strava" to setOf(WorkoutUploads.key(run)))))
        assertEquals(listOf(WorkoutUploads.key(run)), prefs.getValue(WorkoutUploadMarks.PREFS).getValue("strava").set)
        assertEquals(prefs, AppDataTransfer.importPrefs(prefs))
    }

    @Test fun oneFolderPerSaveNamedForTheSiteAndTime() {
        val at = Instant.parse("2026-12-06T13:30:00Z").toEpochMilli()
        assertEquals("Strava 2026-12-06 1430", WorkoutUploads.folderName(UploadSite.STRAVA, at, ZoneId.of("Europe/Amsterdam")))
        assertEquals("Garmin Connect 2026-12-06 1330", WorkoutUploads.folderName(UploadSite.GARMIN, at, utc))
        assertTrue(UploadSite.entries.all { s -> s.folder.none { it in "/\\:*?\"<>|" } })
    }

    @Test fun fileNamesInOneFolderNeverClash() {
        val twin = run.copy(sport = 3, sportName = "Running") // another sport number, the same name and minute
        assertEquals(
            listOf("pulse-squared-running-2026-11-22-0726.fit", "pulse-squared-walking-2026-11-23-0726.fit", "pulse-squared-running-2026-11-22-0726-2.fit"),
            WorkoutUploads.fileNames(listOf(run, walk, twin), WorkoutFormat.FIT, utc),
        )
    }

    @Test fun stravaTakesTwentyFiveAtATime() {
        assertFalse(WorkoutUploads.overBatch(UploadSite.STRAVA, 25))
        assertTrue(WorkoutUploads.overBatch(UploadSite.STRAVA, 26))
        assertFalse(WorkoutUploads.overBatch(UploadSite.GARMIN, 100))
    }

    @Test fun theUploadPages() {
        assertEquals("https://www.strava.com/upload/select", UploadSite.STRAVA.url)
        assertEquals("https://connect.garmin.com/modern/import-data", UploadSite.GARMIN.url)
    }
}
