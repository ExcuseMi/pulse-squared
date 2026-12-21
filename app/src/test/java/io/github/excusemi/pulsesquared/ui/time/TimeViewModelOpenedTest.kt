package io.github.excusemi.pulsesquared.ui.time

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two watches, the other one picked on the Watch tab: the header's values are loaded again for it. */
class TimeViewModelOpenedTest {
    @Test fun anotherOpenedWatchLoadsItsOwnValues() {
        assertTrue(TimeViewModel.reloadFor("AA:00:00:00:00:01", "AA:00:00:00:00:02"))
        assertTrue(TimeViewModel.reloadFor("", "AA:00:00:00:00:02"))
        // The same watch (any case), or none known: nothing is read again.
        assertFalse(TimeViewModel.reloadFor("AA:00:00:00:00:01", "aa:00:00:00:00:01"))
        assertFalse(TimeViewModel.reloadFor("AA:00:00:00:00:01", ""))
    }
}
