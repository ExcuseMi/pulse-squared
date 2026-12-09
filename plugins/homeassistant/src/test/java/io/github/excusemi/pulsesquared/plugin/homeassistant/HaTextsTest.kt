package io.github.excusemi.pulsesquared.plugin.homeassistant

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every text the plugin asks for is in its English table, and every English text has Dutch with the same placeholders. */
class HaTextsTest {
    private val used = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
        .flatMap { f -> Regex("""\btr\("([a-z_.]+)"""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()

    @Test fun everyKeyUsedIsInEnglish() = assertEquals(emptyList<String>(), used.filter { it !in HaTexts.EN && "$it.other" !in HaTexts.EN })

    /** The settings check and the status lines name their texts by key: each one is in the table. */
    @Test fun everyProblemAndStatusKeyIsInEnglish() {
        val keys = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> Regex(""""((?:problem|status|connect|reason|dash)_[a-z_]+|plugin\.[a-z_]+)"""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertEquals(emptyList<String>(), keys.filter { it !in HaTexts.EN && "$it.other" !in HaTexts.EN })
    }

    @Test fun everyEnglishTextHasDutch() {
        val ph = Regex("""\{\w+}""")
        fun of(t: String) = ph.findAll(t).map { it.value }.toSet()
        assertEquals(emptyList<String>(), HaTexts.EN.keys.filter { k -> HaTexts.NL[k]?.let { of(it) != of(HaTexts.EN.getValue(k)) } ?: true })
    }

    @Test fun thePluginShipsBoth() = assertEquals(setOf("en", "nl"), HaTexts.TABLE.keys)
}
