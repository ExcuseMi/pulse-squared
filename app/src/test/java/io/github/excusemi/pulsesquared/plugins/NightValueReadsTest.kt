package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Review 12-18 04-M4: plugin value reads went through the watch at night with no cause in the log. */
class NightValueReadsTest {
    @Before fun setUp() = NightValueReads.clear()

    @Test fun automaticReadsAreHeldInTheQuietNightAButtonPressIsNot() {
        for (c in listOf(ValueCause.CONNECTION, ValueCause.HEALTH_READ, ValueCause.WORKOUT, ValueCause.REQUEST, ValueCause.SNAPSHOT))
            assertEquals("night window", NightValueReads.held(c, "night window"))
        assertNull(NightValueReads.held(ValueCause.BUTTON, "night window"))
        assertNull(NightValueReads.held(ValueCause.HEALTH_READ, null))
    }

    @Test fun theLineNamesThePluginsOncePerHalfHour() {
        val line = NightValueReads.line("gshock-1", ValueCause.HEALTH_READ, "night window", listOf("js:weather", "home_assistant_mqtt"), 0L)
        assertEquals("Plugin values: not read from the watch in the quiet night (night window), kept values given; " +
            "cause health_read, wanted by home_assistant_mqtt, js:weather [gshock-1]", line)
        assertNull(NightValueReads.line("gshock-1", ValueCause.HEALTH_READ, "night window", listOf("home_assistant_mqtt", "js:weather"), 60_000L))
        assertEquals(true, NightValueReads.line("gshock-1", ValueCause.CONNECTION, "night window", listOf("js:weather"), 60_000L) != null)
        assertEquals(true, NightValueReads.line("gshock-1", ValueCause.HEALTH_READ, "night window", listOf("js:weather", "home_assistant_mqtt"), NightValueReads.LOG_GAP_MS) != null)
    }
}
