package io.github.excusemi.pulsesquared.plugin.tasker

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every text the plugin asks for is in its English table, and every English text has Dutch with the same placeholders. */
class TaskerTextsTest {
    private val used = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
        .flatMap { f -> Regex("""\btr\("([a-z_.]+)"""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()

    @Test fun everyKeyUsedIsInEnglish() = assertEquals(emptyList<String>(), used.filter { it !in TaskerTexts.EN })

    @Test fun everyEnglishTextHasDutch() {
        val ph = Regex("""\{\w+}""")
        fun of(t: String) = ph.findAll(t).map { it.value }.toSet()
        assertEquals(emptyList<String>(), TaskerTexts.EN.keys.filter { k -> TaskerTexts.NL[k]?.let { of(it) != of(TaskerTexts.EN.getValue(k)) } ?: true })
    }

    @Test fun theSummaryDescriptionAndNeedsAreInTheTable() {
        val p = TaskerPlugin()
        assertEquals(listOf(p.summary, p.description, p.setupNeeds), listOf("plugin.summary", "plugin.description", "plugin.setup_needs").map { TaskerTexts.EN[it] })
        assertEquals(emptyList<String>(), listOf("plugin.summary", "plugin.description", "plugin.setup_needs").filter { TaskerTexts.NL[it].isNullOrBlank() })
    }

    /** 12-L6: the description says any app on the phone can send the actions while the plugin is on. */
    @Test fun theDescriptionSaysAnyAppCanSend() {
        assertTrue(TaskerTexts.EN.getValue("plugin.description").contains("any app on this phone can send these actions"))
        assertTrue(TaskerTexts.NL.getValue("plugin.description").contains("kan elke app op deze telefoon deze acties sturen"))
    }

    /** The event and action names the edit screens list are texts of the table, in English as the enums name them. */
    @Test fun everyEventAndActionNameIsInBothLanguages() {
        val names = EventKind.entries.map { EventKind.key(it) to it.label } + ActionKind.entries.map { ActionKind.key(it) to it.label }
        assertEquals(emptyList<String>(), names.filter { (k, v) -> TaskerTexts.EN[k] != v || TaskerTexts.NL[k].isNullOrBlank() }.map { it.first })
    }

    @Test fun theBlurbFollowsTheLanguage() {
        val nl: Words = { k, a -> io.github.excusemi.pulsesquared.plugin.api.PluginStrings(TaskerTexts.TABLE, listOf("nl")).t(k, a) }
        assertEquals("Hartslag boven 120 bpm, verbonden horloge", EventConfig(EventKind.HR_ABOVE, WatchChoice.Connected, 120, state = true).blurb(nl))
    }

    @Test fun thePluginShipsBoth() = assertEquals(setOf("en", "nl"), TaskerTexts.TABLE.keys)
}
