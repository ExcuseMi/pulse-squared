package io.github.excusemi.pulsesquared.history

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The history database is part of the Android app backup: backup stays on and no rule leaves the database out. */
class BackupRulesTest {
    private fun main(path: String) = File("src/main/$path").readText()

    @Test fun backupIsOn() {
        assertTrue(main("AndroidManifest.xml").contains("""android:allowBackup="true""""))
    }

    @Test fun noRuleExcludesTheDatabaseOrLimitsTheBackup() {
        for (f in listOf("res/xml/backup_rules.xml", "res/xml/data_extraction_rules.xml")) {
            val text = main(f).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            assertFalse("$f excludes the database", Regex("<exclude[^>]*domain=\"(database|root)\"").containsMatchIn(text))
            // An include on its own would back up only that path: the database must then be named too.
            // Each watch has its own file (health_history-<watch>.db): an include would have to name them all.
            if (text.contains("<include")) assertTrue("$f has includes but not the databases", text.contains(""""database"""") && text.contains("health_history"))
        }
    }

    @Test fun theDatabaseNamesAreTheOnesTheRulesWouldNeed() {
        assertEquals("health_history.db", HistoryDb.NAME)
        val store = io.github.excusemi.pulsesquared.watch.WatchStore(object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys(): Set<String> = m.keys.toSet()
        })
        assertTrue(HistoryDb.fileFor(store, "gshock-aabbccddeeff").startsWith("health_history"))
    }
}
