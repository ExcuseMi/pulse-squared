package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.ui.devices.WatchDrawing
import io.github.excusemi.pulsesquared.ui.devices.WatchForm
import io.github.excusemi.pulsesquared.ui.devices.WatchForms
import io.github.excusemi.pulsesquared.ui.devices.formOf
import org.junit.Test

/**
 * Every case family of [WatchForms] in its default colours: the icon at 32 and 56 dp (the Devices card) and the
 * illustration at 96 dp; then the illustration large, two to a row; and an H5600 beside a GMW-B5000 at card size.
 */
class WatchFamiliesScreenshotTest : ScreenshotTest() {
    @Composable private fun Cell(f: WatchForm, modifier: Modifier = Modifier) = Column(modifier) {
        Text(f.id, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(32, 56, 96).forEach { WatchDrawing(size = it.dp, colors = f.colors, form = f) }
        }
    }

    @Composable private fun Sheet(forms: List<WatchForm>, pair: Boolean) = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        forms.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { Cell(it, Modifier.width(186.dp)) } }
        }
        if (pair) Text("Card size: GBX-H5600 and GMW-B5000", style = MaterialTheme.typography.labelMedium)
        if (pair) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("CASIO GBX-H5600", "CASIO GMW-B5000").map { formOf(it) }.forEach { WatchDrawing(size = 56.dp, colors = it.colors, form = it) }
        }
    }

    @Composable private fun Large(forms: List<WatchForm>) = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        forms.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { f -> Column { Text(f.id, style = MaterialTheme.typography.labelMedium); WatchDrawing(size = 170.dp, colors = f.colors, form = f) } }
            }
        }
    }

    // Eight families to a sheet, six to a large page, so nothing runs off the screen.
    private val sheets get() = WatchForms.all.chunked(8)
    private val pages get() = WatchForms.all.chunked(6)

    @Test fun sheet1Light() = snap("watch_families_1", false) { Sheet(sheets[0], pair = true) }
    @Test fun sheet1Dark() = snap("watch_families_1", true) { Sheet(sheets[0], pair = true) }
    @Test fun sheet2Light() = snap("watch_families_2", false) { Sheet(sheets[1], pair = false) }
    @Test fun sheet2Dark() = snap("watch_families_2", true) { Sheet(sheets[1], pair = false) }
    @Test fun large1Light() = snap("watch_families_large_1", false) { Large(pages[0]) }
    @Test fun large1Dark() = snap("watch_families_large_1", true) { Large(pages[0]) }
    @Test fun large2Light() = snap("watch_families_large_2", false) { Large(pages[1]) }
    @Test fun large2Dark() = snap("watch_families_large_2", true) { Large(pages[1]) }
    @Test fun large3Light() = snap("watch_families_large_3", false) { Large(pages[2]) }
    @Test fun large3Dark() = snap("watch_families_large_3", true) { Large(pages[2]) }
    @Test fun thePagesHoldEveryFamily() = org.junit.Assert.assertTrue("add a page", sheets.size <= 2 && pages.size <= 3)
}
