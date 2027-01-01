package io.github.excusemi.pulsesquared.utils

import io.github.excusemi.pulsesquared.watch.PerWatch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page a person opened reads fast; the app's own reads in the back, and those that name their watch, stay slow. */
class PageReadsTest {
    @After fun back() = AppForeground.activityStopped()

    @Test fun onlyAPageInFrontLooks() = runBlocking {
        assertFalse("the app is in the back", PageReads.looks())
        AppForeground.activityStarted()
        assertTrue("a page's read", PageReads.looks())
        withContext(PerWatch.element("AA:BB:CC:DD:EE:01")) {
            assertFalse("the app's own work for a watch", PageReads.looks())
            PageReads.page { assertTrue("a page that names its watch", PageReads.looks()) }
            assertFalse(PageReads.looks())
        }
        assertTrue(PageReads.looks())
    }
}
