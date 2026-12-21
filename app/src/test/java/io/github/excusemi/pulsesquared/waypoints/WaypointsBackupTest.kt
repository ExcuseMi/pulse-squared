package io.github.excusemi.pulsesquared.waypoints

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.backup.AppDataFiles
import io.github.excusemi.pulsesquared.backup.AppDataTransfer
import io.github.excusemi.pulsesquared.backup.ArchiveRead
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The waypoints go into Export data and come back with Import data, as they were. */
@RunWith(RobolectricTestRunner::class)
class WaypointsBackupTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun exportAndImportPutTheWaypointsBack() {
        assertTrue(WaypointsAndroid.PREFS in AppDataTransfer.EXPORT_PREFS)
        val store = WaypointsAndroid.store(context)
        val saved = listOf(Waypoint("b", 2_000, 52.07, 4.30, 9f, "Work"), Waypoint("a", 1_000, 51.9, 4.4))
        saved.forEach(store::add)
        val file = File(context.cacheDir, "export.zip")
        offMain { AppDataFiles.export(context, Uri.fromFile(file)) }

        context.getSharedPreferences(WaypointsAndroid.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(0, store.count())

        val read = AppDataFiles.read(context, Uri.fromFile(file)) as ArchiveRead.Ok
        offMain { AppDataFiles.import(context, read.content, emptyMap()) }
        assertEquals(saved, WaypointsAndroid.store(context).all())
    }

    /** Export and import read the history databases, which Room refuses on the main thread. */
    private fun offMain(block: () -> Unit) {
        var error: Throwable? = null
        val t = Thread { try { block() } catch (e: Throwable) { error = e } }
        t.start(); t.join()
        error?.let { throw it }
    }
}
