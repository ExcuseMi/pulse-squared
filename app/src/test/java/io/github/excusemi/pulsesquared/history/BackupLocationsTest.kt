package io.github.excusemi.pulsesquared.history

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import java.io.File
import androidx.datastore.preferences.preferencesDataStoreFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * What Android's Auto Backup takes: with the rules empty ([BackupRulesTest]) it is every file of the app except the
 * cache and no-backup folders. Each store a reinstall needs back is a real file outside those: each watch's history
 * database and the app's key-value store (settings, plugin storage, watch ids).
 */
@RunWith(RobolectricTestRunner::class)
class BackupLocationsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun backedUp(f: File, mustExist: Boolean = true) {
        val path = f.canonicalPath
        if (mustExist) assertTrue("$path exists", f.isFile)
        assertTrue("$path is in the app's data", path.startsWith(context.dataDir.canonicalPath + File.separator))
        for (out in listOf(context.cacheDir, context.noBackupFilesDir, context.codeCacheDir)) {
            assertFalse("$path is left out of the backup", path.startsWith(out.canonicalPath + File.separator))
        }
    }

    @Test fun eachWatchsHistoryDatabaseIsBackedUp() {
        // Room refuses the main thread: open and write on another one, as the app does.
        val file = java.util.concurrent.Executors.newSingleThreadExecutor().submit<File> {
            val db = HistoryDb.forWatch(context, "gshock-aabbccddeeff")
            db.dao().putDay(DayRow("2026-11-20", steps = 1))
            File(db.openHelper.writableDatabase.path!!)
        }.get()
        backedUp(file)
        assertTrue(file.name.startsWith("health_history"))
    }

    /** The DataStore file is where preferencesDataStore puts it (a test process keeps the first test's folder, so only the path is checked). */
    @Test fun theKeyValueStoreIsBackedUp() {
        backedUp(context.preferencesDataStoreFile(LocalDataStorage.STORAGE_NAME), mustExist = false)
    }
}
