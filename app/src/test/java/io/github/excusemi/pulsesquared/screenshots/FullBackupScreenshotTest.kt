package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import io.github.excusemi.pulsesquared.backup.AppDataContent
import io.github.excusemi.pulsesquared.backup.ArchiveManifest
import io.github.excusemi.pulsesquared.backup.ArchiveWatch
import io.github.excusemi.pulsesquared.ui.settings.DataTransferRows
import io.github.excusemi.pulsesquared.ui.settings.FULL_BACKUP_ROW_TAG
import io.github.excusemi.pulsesquared.ui.settings.FullBackupForm
import io.github.excusemi.pulsesquared.ui.settings.fullPasswordOk
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import io.github.excusemi.pulsesquared.ui.settings.ImportPreviewDialog
import io.github.excusemi.pulsesquared.ui.settings.UnlockForm
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** Your data's full backup: its row next to Back up, the warning with the password, the restore's password and its preview. */
class FullBackupScreenshotTest : ScreenshotTest() {
    private val rows = @androidx.compose.runtime.Composable { DataTransferRows({}, {}, {}, {}, onFullExport = {}) }
    // The dialogs' bodies in a card drawn like the dialog: a text field in a dialog window never idles under Robolectric.
    private val ask = @androidx.compose.runtime.Composable {
        var first by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("short") }
        DialogLike(io.github.excusemi.pulsesquared.R.string.data_full_title) { FullBackupForm(first, { first = it }, "short", {}) }
    }
    private val unlock = @androidx.compose.runtime.Composable {
        DialogLike(io.github.excusemi.pulsesquared.R.string.data_full_unlock_title) { UnlockForm("secret-pw", {}, wrong = true) }
    }

    @androidx.compose.runtime.Composable
    private fun DialogLike(title: Int, body: @androidx.compose.runtime.Composable () -> Unit) {
        androidx.compose.foundation.layout.Box { androidx.compose.material3.Surface(androidx.compose.ui.Modifier.padding(24.dp), color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer,
            shape = androidx.compose.material3.MaterialTheme.shapes.medium) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(24.dp)) {
                androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(title), style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    modifier = androidx.compose.ui.Modifier.padding(bottom = 16.dp))
                body()
            }
        } }
    }
    private val preview = @androidx.compose.runtime.Composable {
        val m = ArchiveManifest(1, "0.1.420", 1_765_000_000_000L, listOf(ArchiveWatch("gshock-aabbccddeeff", "Orange", 212, 180, 14, "2026-04-27", "2026-12-09")),
            160, 3, emptyList(), full = true)
        ImportPreviewDialog(AppDataContent(m, emptyMap(), emptyMap(), full = true), {}, {})
    }

    @Test fun rowsLight() = snap("settings_full_backup_rows", false, content = rows)
    @Test @Config(qualifiers = "+nl") fun rowsDutchLight() = snap("settings_full_backup_rows_nl", false, content = rows)
    @Test fun askLight() = snap("settings_full_backup_ask", false, content = ask)
    @Test fun askDark() = snap("settings_full_backup_ask", true, content = ask)
    @Test @Config(qualifiers = "+nl") fun askDutchLight() = snap("settings_full_backup_ask_nl", false, content = ask)
    @Test fun unlockLight() = snap("settings_full_backup_unlock", false, content = unlock)
    @Test @Config(qualifiers = "+nl") fun unlockDutchLight() = snap("settings_full_backup_unlock_nl", false, content = unlock)
    @Test fun previewLight() = snap("settings_full_backup_preview", false, content = preview)
    @Test @Config(qualifiers = "+nl") fun previewDutchLight() = snap("settings_full_backup_preview_nl", false, content = preview)

    private fun englishOnly() = org.junit.Assume.assumeTrue(System.getProperty("shots.locale").isNullOrEmpty())

    /** The full backup sits right under Back up; the normal one stays the first. */
    @Test fun theFullBackupIsUnderBackUp() {
        englishOnly()
        composeRule.setContent { rows() }
        val backUp = composeRule.onNodeWithText("Back up").fetchSemanticsNode().positionInRoot.y
        val full = composeRule.onNodeWithTag(FULL_BACKUP_ROW_TAG).fetchSemanticsNode().positionInRoot.y
        val restore = composeRule.onNodeWithText("Restore").fetchSemanticsNode().positionInRoot.y
        assertEquals(listOf(backUp, full, restore), listOf(backUp, full, restore).sorted())
    }

    /** The password is typed twice, 8 characters at least, before the file is picked; each problem said under its field. */
    @Test fun thePasswordIsTypedTwice() {
        englishOnly()
        assertFalse(fullPasswordOk("short", "short"))
        assertFalse(fullPasswordOk("short and long", "short and lonG"))
        assertTrue(fullPasswordOk("short and long", "short and long"))
        var first by androidx.compose.runtime.mutableStateOf("")
        var again by androidx.compose.runtime.mutableStateOf("")
        composeRule.setContent { FullBackupForm(first, { first = it }, again, { again = it }) }
        composeRule.onNodeWithTag("full-password").performTextInput("short")
        composeRule.onNodeWithText("At least 8 characters").assertExists()
        composeRule.onNodeWithTag("full-password").performTextInput(" and long")
        composeRule.onNodeWithText("At least 8 characters").assertDoesNotExist()
        composeRule.onNodeWithTag("full-password-again").performTextInput("short and lonG")
        composeRule.onNodeWithText("The two passwords are not the same").assertExists()
        assertEquals("short and long", first)
    }
}
