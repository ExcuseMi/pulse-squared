package io.github.excusemi.pulsesquared.backup

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The inventory of stored state ([BackupInventory]) against the sources: a preference file, a database or a file
 * under the app's folders that the sources name and the inventory does not have fails here, by its name.
 */
class BackupInventoryTest {
    /**
     * Places where the sources name a store by a variable, or mention an app folder without a file name: the store it
     * is (null: none of its own, see the note).
     */
    private val knownSites: Map<String, String?> = mapOf(
        // Back-up maken walks AppDataTransfer.EXPORT_PREFS: those files are checked in theExportedPreferenceFilesAreInTheInventory.
        "AppDataFiles.kt:it" to null,
        "AppDataFiles.kt:name" to null,
        // The first start of a restored app clears secret files that are listed already.
        "RestoreCleanup.kt:name" to null,
        // PrefsKeyValueStore's own parameter: every place that makes one is scanned.
        "NtfyRunner.kt:name" to null,
        "NtfyRunner.kt:name: String" to null,
        // A watch's history file: health_history.db or health_history-<watch>.db.
        // The stale data cleanup walks stores that are already listed (history files, plugin stores, exported prefs); it opens none of its own.
        "StaleDataCleanup.kt:databaseList" to null,
        "StaleDataCleanup.kt:file" to null,
        "StaleDataCleanup.kt:filesDir, d" to null,
        "StaleDataCleanup.kt:filesDir, i.name" to null,
        "StaleDataCleanup.kt:name" to null,
        "HistoryDb.kt:name" to BackupInventory.HISTORY,
        "HistoryDb.kt:databaseList" to BackupInventory.HISTORY,
        "HistoryDb.kt:getDatabasePath" to BackupInventory.HISTORY,
        "HistoryDb.kt:deleteDatabase" to BackupInventory.HISTORY,
        "PluginHubRemovedWatches.kt:databaseList" to BackupInventory.HISTORY,
        // CalendarStore's folder parameter: files/calendar.
        "Calendars.kt:cacheDir" to "files/calendar/",
        "WorkoutDownloads.kt:getExternalFilesDir" to "external/",
        // The name ends with the watch's key.
        """HealthConnectSink.kt:noBackupFilesDir, "health_connect.${"$"}{watch.key.filter { it.isLetterOrDigit() || it == '-' }}"""" to "no_backup/health_connect.",
    )

    /** Files made next to another store's folder (File(x.parentFile, name)). */
    private val siblings = mapOf(
        "sibling:plugin_ui" to "files/plugin_ui/",
        "sibling:plugin_catalog" to "files/plugin_catalog/",
        "sibling:context.json" to "files/events/",
    )

    private val found = SourceScan.found()

    /** The inventory id of what the scan read at a place; null when it is in none. */
    private fun storeOf(f: SourceScan.Found): String? {
        val id = f.id ?: return knownSites[f.site]
        if (id == "datastore:${BackupInventory.KV_FILE}") return BackupInventory.KV
        siblings[id]?.let { return it }
        return BackupInventory.stores.firstOrNull { it.id.trimEnd('/') == id }?.id
    }

    @Test fun theScanReadsTheSources() {
        assertEquals("the scan found no sources: is the test run from the app module?", true, SourceScan.sources.size > 100)
    }

    @Test fun everyPlaceThatNamesAStoreIsUnderstood() {
        val unknown = found.filter { it.id == null && it.site !in knownSites }.map { it.site }.distinct().sorted()
        assertEquals(
            "These places open a preference file, a database or an app folder in a way the scan cannot read. " +
                "Add the store to BackupInventory (and data for it to BackupCompletenessTest), then the place to knownSites here",
            emptyList<String>(), unknown,
        )
    }

    @Test fun everyStoreTheSourcesNameIsInTheInventory() {
        val missing = found.filter { it.id != null && storeOf(it) == null }.map { "${it.id} (${it.file})" }.distinct().sorted()
        assertEquals(
            "New stored state that no backup knows about. Add each to BackupInventory, give it data in BackupCompletenessTest, " +
                "and either carry it in the backup or give it a line with its reason in src/test/resources/backup/left-out.txt",
            emptyList<String>(), missing,
        )
    }

    @Test fun everyScannedStoreOfTheInventoryIsStillInTheSources() {
        val seen = found.mapNotNull(::storeOf).toSet()
        val gone = BackupInventory.stores.filter { it.scanned && it.id !in seen }.map { it.id }
        assertEquals("These stores of BackupInventory are no longer named by the sources: remove them (and their left-out.txt lines)", emptyList<String>(), gone)
    }

    @Test fun theExportedPreferenceFilesAreInTheInventory() {
        val missing = AppDataTransfer.EXPORT_PREFS.keys.filter { name -> BackupInventory.stores.none { it.id == "prefs/$name/" } }
        assertEquals("AppDataTransfer.EXPORT_PREFS files missing in BackupInventory", emptyList<String>(), missing)
    }

    @Test fun everyLeftOutLineHasAReasonAndNamesAStoreOfTheInventory() {
        val lines = LeftOut.load()
        val stray = lines.filter { BackupInventory.of(it.pattern.substringBefore('*')) == null }.map { it.pattern }
        assertEquals("left-out.txt lines that name no store of BackupInventory", emptyList<String>(), stray)
        assertEquals("left-out.txt names a pattern twice", emptyList<String>(), lines.groupBy { it.pattern }.filterValues { it.size > 1 }.keys.toList())
    }
}
