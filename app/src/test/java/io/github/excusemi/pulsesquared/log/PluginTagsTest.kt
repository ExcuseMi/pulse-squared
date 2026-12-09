package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.ui.settings.AppLogModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** A plugin's lines, tagged with its id, are the app's own: shown as App with the plugin's name, uploaded, on the screen. */
class PluginTagsTest {
    private val hc = "2026-12-03 10:00:00.000  100  200 I health_connect: Health Connect: wrote steps 2"
    private val host = "2026-12-03 10:00:01.000  100  200 I health_connect: permissions granted"
    private val other = "2026-12-03 10:00:02.000  100  200 I my_plugin: started"
    private val foreign = "2026-12-03 10:00:03.000  100  200 I OkHttp: --> GET"

    @Before fun register() {
        AppLog.clearedAt = 0
        PluginTags.clear()
        PluginTags.register("health_connect", "Health Connect")
        PluginTags.register("my_plugin", "My Plugin")
    }

    @After fun clear() = PluginTags.clear()

    @Test fun aPluginsLineIsAnAppLineWithItsName() {
        assertEquals(LogLine("2026-12-03 10:00:00.000", LogSource.App, "Health Connect: wrote steps 2"), Logcat.parse(hc))
        assertEquals("Health Connect: permissions granted", Logcat.parse(host)!!.text)
        assertEquals(LogLine("2026-12-03 10:00:02.000", LogSource.App, "My Plugin: started"), Logcat.parse(other))
    }

    @Test fun anAliasKeepsItsOwnSourceAndAnUnknownTagIsNotOurs() {
        PluginTags.register("home_assistant_mqtt", "Home Assistant (MQTT)")
        assertEquals(LogSource.HomeAssistant, Logcat.parse("2026-12-03 10:00:00.000  1  2 I home_assistant_mqtt: up")!!.source)
        assertNull(Logcat.parse(foreign)!!.source)
        assertNull(LogSource.ofLabel("OkHttp"))
        assertEquals(LogSource.App, LogSource.ofLabel("health_connect"))
    }

    @Test fun theSharedLogAndTheScreenKeepThem() {
        val all = listOf(hc, host, other, foreign)
        assertEquals(listOf(hc, host, other), ShareRedaction.ownLines(all))
        val model = AppLogModel { all }
        model.load()
        assertEquals(3, model.page(LogSource.App, showRaw = true, limit = 10).size)
    }
}
