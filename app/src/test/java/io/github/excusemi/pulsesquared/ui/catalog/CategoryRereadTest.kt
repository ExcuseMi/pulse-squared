package io.github.excusemi.pulsesquared.ui.catalog

import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.Source
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A settings category reads again on the watch's return only when it shows no values or its last read failed
 * (emu476: Watch sound reread 0x42 and 3D 30 after each short drop although its values were shown).
 */
class CategoryRereadTest {
    private val watchSetting = SettingsCatalog.ALL.first { it.source !is Source.Phone }
    private val category = SettingsCatalog.WATCH.copy(sections = listOf(io.github.excusemi.pulsesquared.catalog.Section("s", "S", listOf(watchSetting))))
    private val phoneSettings = SettingsCatalog.ALL.filter { it.source is Source.Phone }

    @Test fun aReadFailsWhenNoneOfTheWatchSettingsCame() {
        assertTrue(CategoryViewModel.readFailed(listOf(watchSetting), emptySet()))
        assertFalse(CategoryViewModel.readFailed(listOf(watchSetting), setOf(watchSetting.id)))
        assertFalse("phone settings only: nothing to fail", CategoryViewModel.readFailed(phoneSettings, emptySet()))
        assertTrue("a phone value is no answer of the watch", CategoryViewModel.readFailed(phoneSettings + watchSetting, phoneSettings.map { it.id }.toSet()))
    }

    @Test fun valuesShownNeedNoRead() {
        val shown = CategoryUi(category, saver = SaverState(shown = mapOf(watchSetting.id to true)), read = true, connected = true, capabilities = setOfNotNull(watchSetting.capability, watchSetting.driverKey))
        assertFalse("values shown: the return reads nothing", shown.needsRead)
        assertTrue("the last read failed (kept values shown): the return reads", shown.copy(failed = true).needsRead)
        assertTrue("nothing shown: the return reads", CategoryUi(category, read = true, capabilities = setOfNotNull(watchSetting.capability, watchSetting.driverKey)).needsRead)
    }
}
