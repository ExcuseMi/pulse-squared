package io.github.excusemi.pulsesquared.backup

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * What Android's own backup and its direct copy to another phone may take: the cloud never a secret nor the mark of a
 * direct copy; the direct copy the person's tokens and passwords, and never what belongs to this phone. A line added or
 * removed in the rules is a privacy decision: change these lists on purpose.
 */
class AndroidBackupRulesTest {
    private val rules = "src/main/res/xml/data_extraction_rules.xml"
    private val oldRules = "src/main/res/xml/backup_rules.xml"

    /** This phone's own: in no copy at all. */
    private val phoneOnly = setOf(
        "sharedpref/remote_help_secrets.xml", "file/crash", "file/applog", "sharedpref/wake_up_notice.xml", "sharedpref/startup_line.xml",
        "sharedpref/notification_names.xml", "sharedpref/watch_reset.xml", "database/routine_state.db", "database/routine_state.db-journal", "database/routine_state.db-wal",
        "database/routine_state.db-shm", "sharedpref/location_provider_cache.xml",
    )
    private val personsSecrets = setOf("ntfy_secrets", "email_secrets", "message_secrets", "plugin_secrets")
    private val cloud = phoneOnly + personsSecrets.map { "sharedpref/$it.xml" } + "file/transfer.marker"

    private fun root(path: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).documentElement

    /** "<domain>/<path>" of each exclude in [section]; the section is there once and has no include. */
    private fun excludes(section: Element): Set<String> {
        assertEquals("an include would leave out every file it does not name", 0, section.getElementsByTagName("include").length)
        val n = section.getElementsByTagName("exclude")
        return (0 until n.length).map { n.item(it) as Element }.map { "${it.getAttribute("domain")}/${it.getAttribute("path")}" }.toSet()
    }

    private fun section(name: String): Element = root(rules).getElementsByTagName(name).let { assertEquals(name, 1, it.length); it.item(0) as Element }

    @Test fun theCloudLeavesOutEverySecretsFile() {
        val secretFiles = BackupInventory.stores.map { it.id }.filter { it.startsWith("prefs/") && "secret" in it }.map { "sharedpref/" + it.removePrefix("prefs/").trimEnd('/') + ".xml" }
        assertTrue("$secretFiles", secretFiles.size >= 5)
        for (left in listOf(excludes(section("cloud-backup")), excludes(root(oldRules)))) {
            assertEquals("secrets files the cloud would get", emptyList<String>(), secretFiles.filter { it !in left })
            assertTrue("with it a cloud backup would pass for a direct copy", "file/${RestoreCleanup.TRANSFER_MARKER}" in left)
            assertEquals(cloud, left)
        }
    }

    @Test fun aDirectCopyTakesThePersonsSecretsAndNothingOfThisPhone() {
        assertEquals(phoneOnly, excludes(section("device-transfer")))
        assertEquals(personsSecrets, RestoreCleanup.SECRET_FILES)
        assertTrue("sharedpref/${RestoreCleanup.REMOTE_HELP_SECRETS}.xml" in phoneOnly)
    }

    /** The file that tells of a copy without rules must be one that no rules carry. */
    @Test fun theFileThatNeverMovesIsInNoCopy() {
        assertTrue("sharedpref/${RestoreCleanup.NEVER_MOVES}.xml" in phoneOnly)
        assertTrue(File("src/main/java/io/github/excusemi/pulsesquared/log/StartupLine.kt").readText().contains("PREFS = \"${RestoreCleanup.NEVER_MOVES}\""))
    }
}
