package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The link to the watch's manual: module + phone language, English when the manual is not in it; only 4 digits. */
class WatchManualTest {
    private val profiles = io.github.excusemi.pulsesquared.catalog.FamilyProfiles.parse(java.io.File("src/main/assets/${io.github.excusemi.pulsesquared.catalog.FamilyProfiles.ASSET}").readText())

    @Test
    fun urlUsesTheModuleAndThePhoneLanguage() {
        assertEquals("https://support.casio.com/global/en/wat/manual/3586_en/", WatchManual.url("3586", "en"))
        assertEquals("https://support.casio.com/global/de/wat/manual/3586_de/", WatchManual.url("3586", "de"))
        assertEquals("https://support.casio.com/global/fr/wat/manual/3459_fr/", WatchManual.url("3459", "fr-BE"))
    }

    @Test
    fun aLanguageWithoutManualsFallsBackToEnglish() {
        assertEquals("https://support.casio.com/global/en/wat/manual/3586_en/", WatchManual.url("3586", "nl"))
        assertEquals("https://support.casio.com/global/en/wat/manual/3586_en/", WatchManual.url("3586", "ja"))
        assertEquals("https://support.casio.com/global/en/wat/manual/3586_en/", WatchManual.url("3586", ""))
    }

    @Test
    fun onlyFourDigitsAreAModule() {
        assertTrue(WatchManual.isModule("3586"))
        listOf("", "358", "35861", "35a6", " 358", "３５８６").forEach { assertFalse(it, WatchManual.isModule(it)) }
        assertNull(WatchManual.url("358", "en"))
        assertNull(WatchManual.url("abcd", "en"))
        assertEquals("3586", WatchManual.digits("35-86 7"))
        assertEquals("12", WatchManual.digits("1x2"))
    }

    @Test
    fun aKnownFamilyPrefillsItsModule() {
        assertEquals("3586", WatchManual.moduleFor("CASIO GBX-H5600", profiles))
        assertEquals("3586", WatchManual.moduleFor("GBX-H5600", profiles))
        assertNull(WatchManual.moduleFor("CASIO OCW-S7000", profiles))
        assertNull(WatchManual.moduleFor("", profiles))
    }

    @Test
    fun theLanguagesAreTheOnesCasioAnswered() {
        val lines = javaClass.classLoader!!.getResource("manual/casio_manual_languages.txt")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(" ") }
        assertEquals(lines.filter { it[1] == "200" }.map { it[0] }.toSet(), WatchManual.LANGUAGES)
    }
}
