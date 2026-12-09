package io.github.excusemi.pulsesquared.plugin.healthconnect

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every text the plugin asks for is in its English table, and every English text has Dutch with the same placeholders. */
class HcTextsTest {
    private val used = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
        .flatMap { f -> Regex("""\btr?\("([a-z_.A-Z]+)"""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        .filter { it.contains('.') || it.contains('_') || it in HcTexts.EN }

    @Test fun everyKeyUsedIsInEnglish() = assertEquals(emptyList<String>(), used.filter { it !in HcTexts.EN && !it.startsWith("type.") })

    @Test fun everyRecordTypeHasItsText() = assertEquals(emptyList<String>(), RecordType.entries.map { "type.${it.name}" }.filter { it !in HcTexts.EN })

    @Test fun everyEnglishTextHasDutch() {
        val ph = Regex("""\{\w+}""")
        assertEquals(emptyList<String>(), HcTexts.EN.keys.filter { k -> HcTexts.NL[k]?.let { n -> ph.findAll(n).map { it.value }.toSet() != ph.findAll(HcTexts.EN.getValue(k)).map { it.value }.toSet() } ?: true })
    }

    @Test fun thePluginShipsBoth() = assertEquals(setOf("en", "nl"), HealthConnectPlugin().strings.keys)
}
