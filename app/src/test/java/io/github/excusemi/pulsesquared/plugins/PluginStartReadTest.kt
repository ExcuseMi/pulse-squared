package io.github.excusemi.pulsesquared.plugins

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A plugin started while the watch was away read the values through the watch and logged "Sync failed: the watch is
 * not connected" as a warning: a session still Ready with its link gone reads without the watch, no request made.
 */
class PluginStartReadTest {
    @Test fun aReadWithTheLinkGoneMakesNoWatchRequest() {
        assertFalse(PluginHub.readsThroughWatch(sessionReady = true, linkUp = false))
        assertFalse(PluginHub.readsThroughWatch(sessionReady = false, linkUp = true))
        assertTrue(PluginHub.readsThroughWatch(sessionReady = true, linkUp = true))
    }
}
