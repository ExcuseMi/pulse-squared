package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.setupimport.SetupFormat
import io.github.excusemi.pulsesquared.setupimport.SetupRead
import io.github.excusemi.pulsesquared.setupimport.SetupState
import io.github.excusemi.pulsesquared.ui.setupimport.SetupPreviewContent
import io.github.excusemi.pulsesquared.ui.setupimport.SetupWords
import org.junit.Test
import org.robolectric.annotation.Config

/** The import's preview (changes with their ticks, a login mark, what is left out) and its row in Your data. */
class SetupImportScreenshotTest : ScreenshotTest() {
    private val file = """{"pulse_squared_import":1,"title":"Evenings and arriving",
        "places":[{"name":"Work","lat":51.2194,"lon":4.4025,"radius_m":200}],
        "routines":[{"name":"Arrived safely","on":true,"trigger":{"type":"area_entered","place":"Work"},
            "steps":[{"type":"send_message","way":"telegram","to":"123456789","text":"Arrived at work."}]},
          {"name":"Good night","trigger":{"type":"fell_asleep"},"only_when":[{"type":"days","days":["sun","mon","tue","wed","thu"]}],
            "steps":[{"type":"home_assistant_scene","entity":"scene.night"}]},
          {"name":"Gym","trigger":{"type":"area_entered","place":"Gym"},"steps":[{"type":"buzz_watch"}]}],
        "watch_settings":[{"name":"Watch light","on":true,"settings":["auto_light"],"cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}],"otherwise":{"auto_light":"off"}}],
        "watch_button":{"steps":[{"type":"ring_phone"},{"type":"buzz_watch","pattern":"normal"}]},
        "widgets":[]}"""

    private val light = io.github.excusemi.pulsesquared.routines.WhileRoutine("light", "Watch light", listOf("auto_light"),
        io.github.excusemi.pulsesquared.conditions.ValueRules(emptyList(), mapOf("auto_light" to "off")))

    private val preview = @Composable {
        val c = androidx.compose.ui.platform.LocalContext.current
        val plan = remember {
            (SetupFormat.read(file, SetupState(places = listOf(Place("home", "Home", 50.0, 4.0, 150)), watch = "W1", watchRoutines = listOf(light),
                ways = mapOf("telegram" to true), newPlaceId = { "area:1" })) as SetupRead.Ok).plan
        }
        val ui = remember { SetupWords.preview(c, plan) }
        var selected by remember { mutableStateOf(plan.all()) }
        SetupPreviewContent(ui, selected, { id, on -> selected = plan.toggle(selected, id, on) }, {}, {})
    }

    private val entry = @Composable {
        Column(Modifier.padding(16.dp)) {
            io.github.excusemi.pulsesquared.ui.settings.DataTransferRows({}, {}, {}, {}, onSetupImport = {}, onCopyDocLink = {})
        }
    }

    @Test fun previewLight() = snap("setup_import_preview", false, content = preview)
    @Test fun previewDark() = snap("setup_import_preview", true, content = preview)
    @Test @Config(qualifiers = "+nl") fun previewDutch() = snap("setup_import_preview_nl", false, content = preview)
    @Test fun entryLight() = snap("setup_import_entry", false, content = entry)
    @Test @Config(qualifiers = "+nl") fun entryDutch() = snap("setup_import_entry_nl", false, content = entry)
}
