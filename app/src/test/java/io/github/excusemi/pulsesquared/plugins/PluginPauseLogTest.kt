package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A plugin paused for an empty required setting: the App log names the setting in English (its own table), the Recent
 * row keeps the shown name, and the row gives no second log line.
 */
class PluginPauseLogTest {
    private val strings = mapOf(
        "en" to mapOf("token" to "Long-lived access token", "broker" to "Broker address"),
        "nl" to mapOf("token" to "Toegangstoken voor lange duur", "broker" to "Adres van de broker"),
    )

    @Test fun aSettingsNameInThePhonesLanguageIsLoggedInEnglish() {
        assertEquals("Fill in Long-lived access token first", PluginHub.englishLine(strings, "Fill in Toegangstoken voor lange duur first"))
        assertEquals("Fill in Broker address first", PluginHub.englishLine(strings, "Fill in Adres van de broker first"))
        // Already English, or no table: as it is.
        assertEquals("Fill in Broker address first", PluginHub.englishLine(strings, "Fill in Broker address first"))
        assertEquals("Needs Tasker", PluginHub.englishLine(null, "Needs Tasker"))
    }

    @Test fun thePausedRowGivesNoSecondLogLine() {
        val e = Event("1", EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), 0L, "UTC", fields = PluginHub.pausedFields("Fill in Toegangstoken voor lange duur first"))
        assertEquals("Paused: Fill in Toegangstoken voor lange duur first", EventText.line(e))
        assertNull(EventText.logWords(e))
        assertNull(EventText.logWords(Event("2", EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), 0L, "UTC", fields = PluginHub.resumedFields())))
    }
}
