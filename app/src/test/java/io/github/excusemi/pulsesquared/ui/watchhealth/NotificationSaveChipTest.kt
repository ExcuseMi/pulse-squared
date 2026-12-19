package io.github.excusemi.pulsesquared.ui.watchhealth

import io.github.excusemi.pulsesquared.ui.design.SaveState
import org.junit.Assert.assertEquals
import org.junit.Test

/** emu476/477: a plain read of the watch's sounds said "... opslaan..." (saving). Only a write saves. */
class NotificationSaveChipTest {
    @Test fun aReadIsNoSave() {
        assertEquals(SaveState.Idle, NotificationSettingsUi(working = true).save)
    }

    @Test fun aWriteSaves() {
        assertEquals(SaveState.Saving, NotificationSettingsUi(working = true, saving = true).save)
    }

    @Test fun theViewModelMarksOnlyItsWritesAsSaving() {
        val text = java.io.File("src/main/java/io/github/excusemi/pulsesquared/ui/watchhealth/NotificationSettingsViewModel.kt").readText()
        val refresh = text.substringAfter("fun refresh()").substringBefore("private suspend fun readAll")
        assert(!refresh.contains("saving = true")) { "the read marks no save" }
        assert(Regex("""private fun sound\([\s\S]{0,400}saving = true""").containsMatchIn(text)) { "the write marks the save" }
    }
}
