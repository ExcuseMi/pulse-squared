package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.ui.device.IdentityRows
import io.github.excusemi.pulsesquared.ui.device.IdentityUi
import io.github.excusemi.pulsesquared.ui.devices.ModelChoice
import io.github.excusemi.pulsesquared.ui.devices.ModelPicker
import io.github.excusemi.pulsesquared.ui.devices.WatchColors
import io.github.excusemi.pulsesquared.ui.devices.WatchDrawing
import io.github.excusemi.pulsesquared.ui.devices.of
import java.io.File
import org.junit.Test

/** The model picker of each built-in family (KI-5 picked), and the Model row of About this watch. */
class ModelPickerScreenshotTest : ScreenshotTest() {
    private val profiles = FamilyProfiles.parse(File("src/main/assets/${FamilyProfiles.ASSET}").readText())

    private fun choice(name: String, picked: String?) = ModelChoice(name, FamilyProfiles.family(profiles, name)!!.variants, picked)

    @Composable private fun Rows() = Column(Modifier.padding(16.dp)) {
        val ki = FamilyProfiles.family(profiles, "GBX-H5600")!!.variants.first { it.code == "GBX-H5600KI-5" }
        IdentityRows(IdentityUi("GBX-H5600KI-5", ki.name, canPick = true), {}) {
            WatchDrawing(size = 40.dp, colors = WatchColors.of(ki.colors))
        }
        IdentityRows(IdentityUi("GBX-H5600", null, canPick = true), {}) { WatchDrawing(size = 40.dp) }
    }

    @Test fun gbxLight() = snap("model_picker_gbx", false) { ModelPicker(choice("GBX-H5600", "GBX-H5600KI-5"), {}, {}) }
    @Test fun gbxDark() = snap("model_picker_gbx", true) { ModelPicker(choice("GBX-H5600", "GBX-H5600KI-5"), {}, {}) }
    @Test fun dwLight() = snap("model_picker_dw", false) { ModelPicker(choice("DW-H5600", null), {}, {}) }
    @Test fun dwDark() = snap("model_picker_dw", true) { ModelPicker(choice("DW-H5600", null), {}, {}) }
    @Test fun rowsLight() = snap("model_rows", false) { Rows() }
    @Test fun rowsDark() = snap("model_rows", true) { Rows() }
}
