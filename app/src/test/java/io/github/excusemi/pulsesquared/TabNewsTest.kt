package io.github.excusemi.pulsesquared

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.TabNews.Tab
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Sleep and Workouts tab dots: a new night or workout shows one, opening the tab clears it. */
@RunWith(RobolectricTestRunner::class)
class TabNewsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun clean() {
        Tab.entries.forEach { LocalDataStorage.delete(context, it.seenKey); LocalDataStorage.delete(context, it.newKey) }
        TabNews.shown = null
        TabNews.forgetFirstDownloads()
        TabNews.clock = { now }
        TabNews.load(context)
    }

    @After fun off() {
        TabNews.shown = null
        TabNews.clock = System::currentTimeMillis
    }

    private var now = 1_800_000_000_000L

    /** Past the first download: what comes now is news. */
    private fun later() { now += TabNews.FIRST_DOWNLOAD_MS + 60_000L }

    @Test fun firstRunNoDot() {
        TabNews.nightArrived(context, "2026-12-08")
        TabNews.arrived(context, Tab.WORKOUTS, 1_000L)
        assertTrue(TabNews.dots.value.isEmpty())
    }

    /** The first read brings the nights of 12-08 and 12-09 (oldest first): before, the second one put a dot on day one. */
    @Test fun firstReadWithTwoNightsNoDot() {
        TabNews.nightArrived(context, "2026-12-08")
        TabNews.nightArrived(context, "2026-12-09")
        assertTrue(TabNews.dots.value.isEmpty())
        // The next morning's night, on a later read: news.
        later()
        TabNews.nightArrived(context, "2026-12-10")
        assertEquals(setOf(Tab.SLEEP), TabNews.dots.value)
    }

    /** The watch's stored workouts, one by one in the first download: none of them is news. */
    @Test fun firstDownloadOfSeveralWorkoutsNoDot() {
        listOf(1_000L, 2_000L, 3_000L).forEach { TabNews.arrived(context, Tab.WORKOUTS, it); now += 40_000L }
        assertTrue(TabNews.dots.value.isEmpty())
        later()
        TabNews.arrived(context, Tab.WORKOUTS, 4_000L)
        assertEquals(setOf(Tab.WORKOUTS), TabNews.dots.value)
    }

    @Test fun aNewNightShowsTheDotAndOpeningTheTabClearsIt() {
        TabNews.nightArrived(context, "2026-12-08")
        later()
        TabNews.nightArrived(context, "2026-12-09")
        assertEquals(setOf(Tab.SLEEP), TabNews.dots.value)
        TabNews.opened(context, Tab.SLEEP)
        assertTrue(TabNews.dots.value.isEmpty())
        // Stays gone after a restart.
        TabNews.load(context)
        assertTrue(TabNews.dots.value.isEmpty())
    }

    @Test fun aKnownNightReadAgainGivesNoDot() {
        TabNews.nightArrived(context, "2026-12-09")
        later()
        // An older (or the same) night is no news.
        TabNews.nightArrived(context, "2026-12-09")
        TabNews.nightArrived(context, "2026-12-01")
        assertFalse(Tab.SLEEP in TabNews.dots.value)
    }

    @Test fun aWorkoutWhileOnItsTabGivesNoDot() {
        TabNews.arrived(context, Tab.WORKOUTS, 1_000L)
        later()
        TabNews.shown = Screens.Activities.route
        TabNews.arrived(context, Tab.WORKOUTS, 2_000L)
        assertTrue(TabNews.dots.value.isEmpty())
        TabNews.shown = Screens.Today.route
        TabNews.arrived(context, Tab.WORKOUTS, 3_000L)
        assertEquals(setOf(Tab.WORKOUTS), TabNews.dots.value)
    }

    @Test fun pureRules() {
        assertFalse(TabNews.dot(5, null))
        assertFalse(TabNews.dot(null, 5))
        assertFalse(TabNews.dot(5, 5))
        assertTrue(TabNews.dot(6, 5))
        assertEquals(7L, TabNews.seenAfterArrival(7, null, onTab = false))
        assertEquals(5L, TabNews.seenAfterArrival(7, 5, onTab = false))
        assertEquals(7L, TabNews.seenAfterArrival(7, 5, onTab = true))
        assertEquals(7L, TabNews.seenOnOpen(7, 5))
        assertEquals(7L, TabNews.seenOnOpen(3, 7))
    }
}
