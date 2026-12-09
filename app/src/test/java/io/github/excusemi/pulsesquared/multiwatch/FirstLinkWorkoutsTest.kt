package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.testutil.FakeWatch
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.model.WorkoutSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The first link's workouts were saved without their watch: with B opened, A's workout went to B's history.
 * Every watch has a link of its own now, one at a time too, and its sink is told the watch each workout is from.
 */
class FirstLinkWorkoutsTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"

    @After fun tearDown() = Watches.reset()

    @Test fun eachWatchsWorkoutsAreItsOwnWhicheverWatchTheWorkIsFor() = runBlocking {
        val links = FakeWatch.links()
        Watches.install(GShockAPI(mockk(relaxed = true), links))
        val kept = mutableListOf<String>()
        // As the app does at its start: every link, the ones made later too.
        Watches.eachWatch { w -> w.keepWorkouts { from, _ -> kept += from; true } }
        FakeWatch(a, "CASIO GBX-H5600").connect(links)
        FakeWatch(b, "CASIO GBX-H5600").connect(links)
        // A's workout stored inside B's work is still A's.
        withContext(PerWatch.element(b)) { Watches.of(a)!!.workoutSink!!.invoke(mockk<WorkoutSession>(relaxed = true)) }
        Watches.of(b)!!.workoutSink!!.invoke(mockk<WorkoutSession>(relaxed = true))
        assertEquals(listOf(a, b), kept)
    }

    @Test fun theAppsSinkNamesItsWatch() {
        val app = File("src/main/java/io/github/excusemi/pulsesquared/GShockApplication.kt").readText()
        val sink = app.substringAfter("Watches.eachWatch { watch ->").substringBefore("\n        }")
        assertTrue(sink, "watch.keepWorkouts { from, session -> WorkoutStore.save(applicationContext, session, " in sink && "WatchIds.of(from)" in sink)
    }
}
