package io.github.excusemi.pulsesquared.plugin.trmnl

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Every request the plugin sends for two watches (one with a full day, one away with only its kept values), through
 * value changes, a removed watch and a URL per watch, compared with src/test/resources/recorded/sender.txt. The
 * recording was made with the plugin reading the app's state through the old getters; reading the same state from the
 * context must send exactly the same. UPDATE_GOLDEN=1 writes it anew.
 */
class RecordedOutputTest {
    private val url = "https://trmnl.com/api/custom_plugins/00000000-0000-0000-0000-000000000000"
    private val host = FakeHost()
    private val net = FakeTransport()
    private val clock = FakeClock()
    private val sender = Sender(host, net, { clock.now }, ZoneOffset.UTC, host::log)
    private val day = LocalDate.of(2026, 11, 22)
    private val gbx = host.addWatch("gshock-aabbccddeeff").also { host.fullDay(it, day, day.atTime(13, 30)) }
    private val dw = host.addWatch("gshock-112233445566", name = "CASIO DW-H5600", connected = false).also {
        host.values[it]!!.putAll(
            mapOf(
                "watch.battery" to 42, "watch.face_index" to 2, "watch.step_goal" to 9000, "app.last_sync" to "2026-11-22T07:10:00+01:00",
                "health.steps_today" to 3_210, "health.steps_by_hour" to listOf(0, 0, null, 120, 3_090), "health.hr_min" to 51,
                "health.hr_max" to 140,
            ),
        )
    }

    private val lines = mutableListOf<String>()
    private var seen = 0

    private suspend fun step(name: String) {
        sender.markAllDirty()
        sender.flush()
        lines += "## $name"
        net.posts.drop(seen).forEach { (u, body) -> lines += "${Sender.urlId(u)} $body" }
        seen = net.posts.size
    }

    @Test fun twoWatchesSendWhatTheyAlwaysSent() = runTest {
        clock.now = day.atTime(13, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        Settings(sharedUrl = url, intervalMinutes = 10).save(host)
        step("first send")
        step("unchanged")

        clock.advanceMin(30)
        host.values[gbx]!!["watch.battery"] = 66
        host.values[dw]!!["health.steps_today"] = 3_400
        step("new values")

        clock.advanceMin(30)
        host.paired.removeAll { it.id == dw }
        host.values[gbx]!!["watch.battery"] = 65
        step("a watch removed")

        clock.advanceMin(30)
        host.paired += io.github.excusemi.pulsesquared.plugin.api.PairedWatch(dw, "CASIO DW-H5600", emptySet(), connected = true)
        Settings(mode = UrlMode.PER_WATCH, intervalMinutes = 10).save(host)
        Settings.saveWatchUrl(host, gbx, "$url-1")
        Settings.saveWatchUrl(host, dw, "$url-2")
        step("a URL per watch")

        val actual = lines.joinToString("\n") + "\n"
        val file = java.io.File("src/test/resources/recorded/sender.txt")
        if (System.getenv("UPDATE_GOLDEN") == "1") {
            file.parentFile.mkdirs()
            file.writeText(actual)
        }
        assertTrue("missing recording $file (UPDATE_GOLDEN=1 writes it)", file.exists())
        assertEquals(file.readText(), actual)
    }
}
