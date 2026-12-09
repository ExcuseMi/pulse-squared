package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.watch.WatchSupport
import org.avmedia.gshockapi.WatchInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The watch forms: every exact name of the library's model table (WatchInfo's private map, read by reflection as the
 * library's own tests do) is listed by exactly one form file, no file lists a name the table does not have, every file
 * of the folder is loaded, the H5600 keeps its traced drawing and colours, and each form's parts stay on the square.
 */
class WatchFormsTest {
    @Suppress("UNCHECKED_CAST")
    private val tableNames: Set<String> by lazy {
        val f = WatchInfo::class.java.getDeclaredField("exactModelMap").apply { isAccessible = true }
        (f.get(WatchInfo) as Map<String, *>).keys
    }

    @Test fun everyModelOfTheTableIsInExactlyOneForm() {
        val listed = WatchForms.all.flatMap { f -> f.models.map { it to f.id } }
        val twice = listed.groupBy { it.first.uppercase() }.filter { it.value.size > 1 }
        assertEquals("listed in more than one form", emptyMap<String, Any>(), twice)
        // The library's table may know an H5600 the app does not support (left off WatchSupport until tested): no form for it.
        val unsupported = tableNames.filter { WatchInfo.isH5600Family("CASIO $it") && !WatchSupport.isSupported("CASIO $it") }.toSet()
        val formed = tableNames - unsupported
        assertEquals("names of the table in no form", emptySet<String>(), formed - listed.map { it.first }.toSet())
        assertEquals("names in a form that the table does not have", emptySet<String>(), listed.map { it.first }.toSet() - tableNames)
        assertEquals("an unsupported model listed in a form", emptySet<String>(), unsupported intersect listed.map { it.first }.toSet())
        for (name in formed) {
            val id = listed.first { it.first == name }.second
            assertEquals(name, id, WatchForms.forName("CASIO $name").id)
        }
    }

    @Test fun familiesGoWhereTheyBelong() {
        mapOf(
            "GBX-H5600" to "h5600", "DW-H5600" to "h5600", "GW-B5600" to "square-resin", "GMW-B5000" to "square-metal",
            "MRG-B5000" to "square-metal", "GA-B2100" to "octagon", "GBD-200" to "square-sport", "GPR-B1000" to "round-display",
            "MTG-B1000" to "analog-round", "OCW-S400" to "analog-oceanus", "EQB-1000" to "analog-slim", "ECB-2000" to "edifice-combi",
            "ABL-100WE" to "small-retro", "F-B100W" to "small-retro", "BSA-B100" to "round-digital",
        ).forEach { (name, id) -> assertEquals(name, id, WatchForms.forName("CASIO $name").id) }
        assertEquals("a name no file lists", "generic", WatchForms.forName("CASIO XYZ-1").id)
        assertEquals("no name yet: the H5600", "h5600", formOf("").id)
    }

    @Test fun everyFileOfTheFolderIsLoaded() {
        val dir = File("src/main/resources/io/github/excusemi/pulsesquared/watchforms")
        val files = dir.listFiles { f -> f.extension == "json" }!!.map { it.nameWithoutExtension }.toSet()
        assertEquals(files, WatchForms.FILES.toSet())
        assertEquals(WatchForms.FILES, WatchForms.all.map { it.id })
    }

    @Test fun theH5600IsTheTracedDrawingInItsColours() {
        assertEquals(CaseOutline.TRACED, WatchForms.H5600.outline)
        assertEquals(WatchColors.Earth, WatchForms.H5600.colors)
        assertEquals(WatchShapes.LOWER_BUTTON_Y, buttonHeight(WatchForms.H5600, WatchButton.C))
    }

    @Test fun everyFormStaysOnTheSquareWithItsDialInTheCase() {
        for (f in WatchForms.all.filter { it.outline != CaseOutline.TRACED }) {
            val l = FormLayout(f)
            assertTrue("${f.id}: case ${l.case}", l.case.left >= 4f && l.case.right <= 96f && l.case.top >= 0f && l.case.bottom <= 100f)
            assertTrue("${f.id}: dial ${l.dial} not inside the face ${l.inner}", l.dial.left >= l.inner.left && l.dial.right <= l.inner.right && l.dial.top >= l.inner.top && l.dial.bottom <= l.inner.bottom)
            if (f.outline == CaseOutline.ROUND && !f.dialRound) {
                val dx = maxOf(l.dial.right - l.inner.center.x, l.inner.center.x - l.dial.left)
                val dy = maxOf(l.dial.bottom - l.inner.center.y, l.inner.center.y - l.dial.top)
                assertTrue("${f.id}: the dial's corners leave the round face", kotlin.math.hypot(dx, dy) <= l.inner.width / 2)
            }
            assertTrue("${f.id}: band wider than the case", l.bandW < l.caseW)
            f.buttons.forEach { b ->
                assertTrue("${f.id}: a button off the case side", b.at - b.size / 2 >= 0f && b.at + b.size / 2 <= 1f)
            }
            assertTrue("${f.id}: no named button", f.buttons.any { it.name != null })
        }
    }
}
