package io.github.excusemi.pulsesquared.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.ui.today.FirstRun
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A restore that brings a watch is a set-up app: the "Get started" card does not come back (the import calls [FirstRun.restored]). */
@RunWith(RobolectricTestRunner::class)
class FirstRunAfterRestoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val watch = mapOf("DeviceAddresses" to "AA:BB:CC:00:11:22", "watch.id.AABBCC001122" to "gshock-aabbcc001122")

    /** The settings store outlives a test in this process: the card's keys must not reach the next test. */
    @Before @After fun clear() = listOf(FirstRun.KEY_PENDING, FirstRun.KEY_DONE).forEach { LocalDataStorage.delete(context, it) }

    @Test fun aRestoreWithAWatchEndsTheCardPairedBeforeOrAfter() {
        // Paired first on the fresh install: the card was due.
        FirstRun.watchAdded(context, hadWatches = false)
        assertTrue(FirstRun.shows(context))
        assertTrue(FirstRun.restored(context, watch, emptySet()))
        assertFalse(FirstRun.shows(context))
        // The watch paired again after the restore: still no card.
        FirstRun.watchAdded(context, hadWatches = false)
        assertFalse(FirstRun.shows(context))
        assertFalse("ended once", FirstRun.restored(context, watch, emptySet()))
    }

    @Test fun aRestoreWithoutAWatchLeavesTheCard() {
        FirstRun.watchAdded(context, hadWatches = false)
        assertFalse(FirstRun.restored(context, mapOf("units_miles" to "false"), emptySet()))
        assertTrue(FirstRun.shows(context))
    }
}
