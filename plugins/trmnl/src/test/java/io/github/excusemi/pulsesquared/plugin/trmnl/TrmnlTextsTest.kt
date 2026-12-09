package io.github.excusemi.pulsesquared.plugin.trmnl

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every text the plugin asks for is in its English table, and every English text has Dutch with the same placeholders. */
class TrmnlTextsTest {
    private val used = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
        .flatMap { f -> Regex("""\btr\("([a-z_.]+)"""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()

    @Test fun everyKeyUsedIsInEnglish() = assertEquals(emptyList<String>(), used.filter { it !in TrmnlTexts.EN })

    @Test fun everyEnglishTextHasDutch() {
        val ph = Regex("""\{\w+}""")
        fun of(t: String) = ph.findAll(t).map { it.value }.toSet()
        assertEquals(emptyList<String>(), TrmnlTexts.EN.keys.filter { k -> TrmnlTexts.NL[k]?.let { of(it) != of(TrmnlTexts.EN.getValue(k)) } ?: true })
    }

    @Test fun thePluginShipsBoth() = assertEquals(setOf("en", "nl"), TrmnlTexts.TABLE.keys)
}
