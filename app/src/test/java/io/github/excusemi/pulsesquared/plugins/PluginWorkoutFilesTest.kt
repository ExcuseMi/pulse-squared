package io.github.excusemi.pulsesquared.plugins

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review 12-18 04-M2: a plugin's workoutFile for a watch the app does not know opened (and made) its history database. */
@RunWith(RobolectricTestRunner::class)
class PluginWorkoutFilesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun anUnknownWatchIsRefusedBeforeItsDatabase() {
        val before = context.databaseList().toSet()
        for (i in 1..5) {
            val r = PluginWorkoutFiles.read(context, WatchId("x$i"), "1764400000000-1", "fit") { false }
            assertTrue(r is PluginResult.Failed)
            assertEquals("unknown watch", (r as PluginResult.Failed).message)
        }
        assertEquals(before, context.databaseList().toSet())
    }
}
