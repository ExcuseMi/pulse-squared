package io.github.excusemi.pulsesquared.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** The secrets to enter again after an import read as names, not as storage keys ("home_assistant_mqtt: ha.token"). */
class LeftOutLineTest {
    private val names = mapOf("home_assistant_mqtt" to "Home Assistant", "trmnl" to "TRMNL")

    @Test fun aPluginSecretShowsThePluginsNameAndTheLastPartOfTheKey() {
        assertEquals("Home Assistant: token", leftOutLine("home_assistant_mqtt: ha.token", names))
        assertEquals("TRMNL: url", leftOutLine("trmnl: url", names))
    }

    @Test fun anUnknownPluginKeepsItsIdAndAnAppKeyStaysAsItIs() {
        assertEquals("old_plugin: key", leftOutLine("old_plugin: api.key", names))
        assertEquals("update_channel", leftOutLine("update_channel", names))
    }
}
