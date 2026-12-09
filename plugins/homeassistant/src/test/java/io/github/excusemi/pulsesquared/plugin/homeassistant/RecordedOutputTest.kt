package io.github.excusemi.pulsesquared.plugin.homeassistant

import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Everything the bridge sends for one day of two watches (connect, new values, a disconnect, commands, Home
 * Assistant's restart, a heartbeat, a removed watch, a planned stop), compared with the recording in
 * src/test/resources/recorded/bridge.txt. The recording was made with the plugin as it read the app's state through
 * the old getters; reading the same state from the context must send exactly the same. UPDATE_GOLDEN=1 writes it anew.
 */
class RecordedOutputTest {
    private val host = FakeHost()
    private val gbxNode = "gshock-aabbccddeeff"
    private val ocwNode = "gshock-112233445566"
    private val gbx = host.add(gbxNode, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also {
        host.setModel(it, "GBX-H5600-1")
        host.values[it]!!.putAll(
            mapOf(
                "watch.battery" to 80, "watch.temperature" to 21.5, "watch.firmware" to "1.02", "watch.home_city" to "BRUSSELS",
                "watch.timer_seconds" to 300, "watch.notifications_supported" to true, "app.last_sync" to "2026-11-26T08:00:00+01:00",
                "phone.battery" to 64, "health.steps_today" to 6420, "health.step_goal" to 8000, "health.kcal_today" to 312.0,
                "health.distance_m" to 4210, "health.walk_seconds" to 3720, "health.recorded_at" to "2026-11-26T07:55:00",
                "health.read_at" to "2026-11-26T08:00:00+01:00", "health.hr_recent_avg" to 64, "health.hr_rest" to 52,
                "health.sleep_score" to 81, "health.sleep_total_min" to 431, "health.sleep_fell_asleep" to "2026-11-25T23:10:00",
                "workout.sport" to "RUN", "workout.start" to "2026-11-25T18:00:00+01:00", "workout.duration_seconds" to 1800,
                "workout.kcal" to 280,
            ),
        )
        host.settingValues[it]!!.putAll(mapOf("watch_face" to "Tide", "auto_light" to true, "light_duration" to 3, "step_goal" to 8000, "bedtime" to "22:30"))
    }
    private val ocw = host.add(ocwNode, "CASIO OCW-T200", Watches.OCW_CAPS, Watches.OCW_CATALOG, connected = false).also {
        host.values[it]!!.putAll(mapOf("watch.battery" to 55, "watch.temperature" to 18, "watch.home_city" to "TOKYO"))
        host.settingValues[it]!!["button_tone"] = false
    }
    private val link = FakeLink()
    private val delayed = mutableListOf<() -> Unit>()

    init {
        // Both watches have their Home Assistant ids already: no look for their devices.
        for ((w, node) in listOf(gbx to gbxNode, ocw to ocwNode)) {
            host.storage(w).putAll(mapOf(HaIds.KEY_PREFIX to ExternalIds.ID_PREFIX, HaIds.KEY_NODE to node))
        }
    }

    private val bridge = Bridge(
        host, host::state, link, Watches.config(), "0.1.8", zone = { ZoneId.of("Europe/Brussels") }, today = { LocalDate.of(2026, 11, 26) },
        later = { _, b -> delayed += b },
    ) {}

    private val lines = mutableListOf<String>()
    private var seen = 0

    /** What was sent since the last step, under [step]. */
    private fun step(step: String) {
        lines += "## $step"
        val now = delayed.toList()
        delayed.clear()
        now.forEach { it() }
        link.published.drop(seen).forEach { lines += "${if (it.retain) "R" else "-"} ${it.topic} ${it.payload}" }
        seen = link.published.size
    }

    @Test fun aDayOfTwoWatchesSendsWhatItAlwaysSent() = runTest {
        bridge.onConnected()
        step("connected")

        host.values[gbx]!!.putAll(mapOf("watch.battery" to 79, "health.steps_today" to 7311, "health.hr_recent_avg" to 71))
        bridge.sync(gbx)
        step("new values")

        host.settingValues[gbx]!!["watch_face"] = "Activity"
        bridge.sync(gbx)
        step("a setting changed on the watch")

        bridge.connectionChanged(gbx, false)
        step("disconnected")
        bridge.connectionChanged(gbx, true)
        step("connected again")

        bridge.handle("${BrokerConfig.DEFAULT_BASE_TOPIC}/$gbxNode/set/setting/light_duration", "1")
        bridge.handle("${BrokerConfig.DEFAULT_BASE_TOPIC}/$gbxNode/set/notify", """{"title":"Door","message":"open"}""")
        bridge.handle("${BrokerConfig.DEFAULT_BASE_TOPIC}/$ocwNode/set/refresh", "")
        bridge.handle("${BrokerConfig.DEFAULT_BASE_TOPIC}/gshock-000000000000/set/refresh", "")
        step("commands")

        bridge.handle("homeassistant/status", "online")
        step("Home Assistant restarted")

        bridge.heartbeat()
        step("heartbeat")

        bridge.buttonPressed(gbx)
        step("button")

        host.remove(ocw)
        host.values.remove(ocw)
        host.settingValues.remove(ocw)
        bridge.removeWatch(ocw)
        step("a watch removed")

        bridge.goingOffline()
        step("planned stop")

        lines += "## commands to the host"
        host.commands.forEach { (w, c, _) -> lines += "$w ${if (c is WatchCommand.ChangeSettings) c.values else c}" }
        host.notifications.forEach { (w, n) -> lines += "$w notification ${n.title}" }

        val actual = lines.joinToString("\n") + "\n"
        val file = java.io.File("src/test/resources/recorded/bridge.txt")
        if (System.getenv("UPDATE_GOLDEN") == "1") {
            file.parentFile.mkdirs()
            file.writeText(actual)
        }
        assertTrue("missing recording $file (UPDATE_GOLDEN=1 writes it)", file.exists())
        assertEquals(file.readText(), actual)
    }
}
