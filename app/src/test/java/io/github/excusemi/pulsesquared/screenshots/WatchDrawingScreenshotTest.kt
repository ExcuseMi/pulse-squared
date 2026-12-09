package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.ui.devices.H5600Looks
import io.github.excusemi.pulsesquared.ui.devices.WatchColors
import io.github.excusemi.pulsesquared.ui.devices.WatchDrawing
import io.github.excusemi.pulsesquared.ui.devices.of
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch drawing: the icon at 24, 32 and 48 dp, the illustration at 96 and 200 dp, each variant, light and dark page. */
class WatchDrawingScreenshotTest : ScreenshotTest() {
    @Composable private fun Sheet() = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Earth" to WatchColors.Earth, "Black" to WatchColors.Black).forEach { (name, colors) ->
            Text(name)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(24, 32, 48, 96).forEach { WatchDrawing(size = it.dp, colors = colors) }
            }
            WatchDrawing(size = 200.dp, colors = colors)
        }
    }

    @Test fun sheetLight() = snap("watch_drawing_sheet", false) { Sheet() }
    @Test fun sheetDark() = snap("watch_drawing_sheet", true) { Sheet() }

    /** The variants of the built-in definitions. */
    private val variants by lazy {
        val text = java.io.File("src/main/assets/definitions/watch-families.json").readText()
        FamilyProfiles.parse(text).flatMap { it.variants }
    }

    /**
     * Every drawing of the H5600 family on one sheet: each colour version of the definitions under its code, then each
     * family without a known version in its neutral look (the GM-H5600 with its steel bezel).
     */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun AllModels() = FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val shown = variants.map { Triple(it.code, WatchColors.of(it.colors), H5600Looks.family(it.code)) } +
            H5600Looks.FAMILIES.map { Triple("$it, unknown version", H5600Looks.neutral(it)!!, it) }
        shown.forEach { (name, colors, family) ->
            Column(Modifier.width(118.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WatchDrawing(size = 96.dp, colors = colors, family = family)
                Text(name, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
        }
    }

    @Test fun everyH5600FamilyHasALook() {
        assertEquals(listOf("DW-GH5600", "GBX-H5600", "DW-H5600", "GM-H5600"), H5600Looks.FAMILIES)
        assertTrue(H5600Looks.neutral("CASIO GM-H5600")!!.metalBezel)
        assertEquals(H5600Looks.Neutral, H5600Looks.neutral("CASIO DW-GH5600"))
        assertEquals("GBX-H5600", H5600Looks.family("GBX-H5600KI-5"))
        assertEquals(null, H5600Looks.neutral("CASIO GW-B5600"))
        // Every version has its own colours, the metal-bezel one its brushed bezel.
        assertTrue(variants.isNotEmpty())
        variants.forEach { v -> assertTrue(v.code, H5600Looks.family(v.code) != null) }
        assertTrue(variants.single { it.code == "DW-H5600MB-1" }.colors.metalBezel)
    }

    /** The LCD with the time of a fixed clock: 12 hour (no leading zero), a two digit month, and the 24 hour clock. */
    @Composable private fun Clocks() = Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val at = java.time.LocalDateTime.of(2026, 12, 9, 21, 5, 7)
        WatchDrawing(size = 160.dp, lcdTime = io.github.excusemi.pulsesquared.ui.devices.LcdTime.of(at, twentyFour = false))
        WatchDrawing(size = 160.dp, lcdTime = io.github.excusemi.pulsesquared.ui.devices.LcdTime.of(at, twentyFour = true))
    }

    @Test fun lcdClockLight() = snap("watch_drawing_lcd_clock", false) { Clocks() }

    /**
     * The GBX-H5600's dot matrix screen up close, as the operation guide shows it: 30 June, 22:58 in the 12 hour clock
     * with the P mark, the tide graph, sunrise and sunset, the marks; then the plain face of the DW-H5600 at the same time.
     */
    @Composable private fun CloseUp() = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val at = java.time.LocalDateTime.of(2026, 6, 30, 22, 58, 50)
        val t = io.github.excusemi.pulsesquared.ui.devices.LcdTime.of(at, twentyFour = false)
        val info = io.github.excusemi.pulsesquared.ui.devices.LcdInfo.Sample
        WatchDrawing(size = 380.dp, colors = H5600Looks.Neutral, lcdTime = t, family = "GBX-H5600", lcdInfo = info)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchDrawing(size = 186.dp, colors = H5600Looks.Neutral, lcdTime = t, family = "DW-H5600", lcdInfo = info)
            WatchDrawing(size = 186.dp, colors = H5600Looks.Neutral, lcdTime = t, family = "GBX-H5600", lcdInfo = info.copy(tide = null))
        }
    }

    /** The weekday in the watch's weekday language: Spanish, French, Italian (a Thursday, its letters J, G, V too). */
    @Composable private fun Weekdays() = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val at = java.time.LocalDateTime.of(2026, 12, 10, 9, 5, 7)
        val info = io.github.excusemi.pulsesquared.ui.devices.LcdInfo.Sample.copy(tide = null)
        listOf("spanish", "french", "italian").forEach { lang ->
            WatchDrawing(size = 260.dp, colors = H5600Looks.Neutral, family = "GBX-H5600", lcdInfo = info,
                lcdTime = io.github.excusemi.pulsesquared.ui.devices.LcdTime.of(at, twentyFour = true).copy(language = lang))
        }
    }

    @Test fun weekdayLanguagesLight() = snap("watch_drawing_lcd_weekday_languages", false) { Weekdays() }

    @Test fun closeUpLight() = snap("watch_drawing_lcd_3586", false) { CloseUp() }
    @Test fun closeUpDark() = snap("watch_drawing_lcd_3586", true) { CloseUp() }

    @Test fun allModelsLight() = snap("watch_drawing_all_models", false) { AllModels() }
    @Test fun allModelsDark() = snap("watch_drawing_all_models", true) { AllModels() }
}
