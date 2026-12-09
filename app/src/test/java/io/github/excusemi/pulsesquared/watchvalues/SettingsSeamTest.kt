package io.github.excusemi.pulsesquared.watchvalues

import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.SafeSettingWrite
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.avmedia.gshockapi.driver.AlarmSlot
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.model.Alarm

/**
 * The coded settings of a watch with a driver go through the driver's get and set; any other watch keeps the frame
 * path. Both end in the same checked write, so the values, the bytes and the results are the same.
 */
class SettingsSeamTest {
    private fun frame(code: Int, vararg values: Int) = byteArrayOf(code.toByte()) + values.map { it.toByte() }.toByteArray()

    private class Watch(var name: String) {
        val frames = mutableMapOf(
            0x13 to byteArrayOf(0x13, 0x01, 0x02, 0, 1, 0, 0, 0, 0, 0, 3, 0, 0b0010_0100, 22, 30, 6, 15, 0),
            0x51 to byteArrayOf(0x51, 2, 0, 10, 12, 19, 0x77),
            0x50 to byteArrayOf(0x50, 7, 0, 0b00, 30),
            0x3D to byteArrayOf(0x3D, 0x30, 0x01, 0xA5.toByte(), 0, 0, 0, 0b100, 0, 0, 0, 0, 0, 0, 0x5A, 0, 0, 1),
        )
        val reads = ArrayList<Int>()
        val writes = ArrayList<ByteArray>()
        val seam = SettingsSeam(
            watchName = { name },
            readFrame = { code -> reads += code; frames[code]?.copyOf() },
            update = { code, touched, change, expectedBack, matches ->
                SafeSettingWrite({ frames[it]?.copyOf() }, { f ->
                    writes += f
                    // 0x3D answers with its read command, as the watch does.
                    frames[f[0].toInt() and 0xFF] = if (f[0].toInt() == 0x3D) f.copyOf().also { it[1] = 0x30 } else f
                }).update(code, touched, expectedBack, matches, change)
            },
        )
    }

    private val settings = listOf("auto_light", "light_duration", "night_start", "step_reminder", "watch_face", "custom_slot", "notification_language")
        .map { WatchSettingRegistry.find(it)!! }

    @Test fun aWatchWithADriverReadsTheSameValuesAsTheFramePath() = runBlocking {
        val withDriver = Watch("CASIO DW-H5600")
        val without = Watch("CASIO GSR-H1000")
        assertTrue(SettingsSeam.hasDriver(withDriver.name) && !SettingsSeam.hasDriver(without.name))
        val a = withDriver.seam.read(settings)
        assertEquals(without.seam.read(settings), a)
        assertEquals(mapOf("auto_light" to true, "light_duration" to null, "night_start" to "22:30", "step_reminder" to false,
            "watch_face" to "custom", "custom_slot" to "sleep_score_and_level", "notification_language" to "right_to_left"), a)
        // Each code once, either way.
        assertEquals(listOf(0x13, 0x51, 0x3D), withDriver.reads)
        assertEquals(listOf(0x13, 0x51, 0x3D), without.reads)
    }

    @Test fun aWriteGivesTheSameBytesAndResultsEitherWay() = runBlocking {
        val cases = listOf("night_start" to "23:15", "auto_light" to false, "watch_face" to "steps", "notification_language" to "left_to_right", "light_duration" to "long")
        val withDriver = Watch("CASIO GBX-H5600")
        val without = Watch("")
        for ((key, value) in cases) {
            val s = WatchSettingRegistry.find(key)!!
            assertEquals(key, without.seam.write(s, value), withDriver.seam.write(s, value))
        }
        assertEquals(without.writes.map { it.toList() }, withDriver.writes.map { it.toList() })
        assertEquals(SettingWriteResult.Unchanged, withDriver.seam.write(WatchSettingRegistry.find("light_duration")!!, "long"))
        assertArrayEquals(frame(0x51, 3, 0, 10, 12, 19, 0x77), withDriver.frames[0x51])
    }

    /**
     * One auto light decision (auto light on, light duration long): ONE 0x13 write with both, never the half state the
     * watch held for 270 ms when each setting wrote the whole packet. The same bytes as the two single writes end on.
     */
    @Test fun twoSettingsOfOnePacketAreOneWrite() = runBlocking {
        val together = Watch("CASIO GBX-H5600")
        val single = Watch("CASIO GBX-H5600")
        val auto = WatchSettingRegistry.find("auto_light")!!
        val duration = WatchSettingRegistry.find("light_duration")!!
        single.seam.write(auto, false); single.seam.write(duration, "long")
        assertEquals(2, single.writes.size)
        val result = together.seam.writeTogether(listOf(auto to false, duration to "long"))
        assertTrue("$result", result !is SettingWriteResult.Failed)
        assertEquals("one 0x13 write", 1, together.writes.size)
        assertEquals(single.writes.last().toList(), together.writes.single().toList())
        assertEquals(mapOf("auto_light" to false, "light_duration" to "long"), together.seam.read(listOf(auto, duration)))
    }

    /** The wake-up alarms' smart alarm: window, time, then on, three writes of 0x50, each from the frame the last one left. */
    @Test fun theWakeUpSmartAlarmWritesGoThroughTheDriverEachFromAFreshFrame() = runBlocking {
        val withDriver = Watch("CASIO DW-H5600")
        val without = Watch("")
        val steps = listOf("smart_alarm_window_min" to 15, "smart_alarm_time" to "06:45", "smart_alarm" to true)
        for ((key, value) in steps) {
            val s = WatchSettingRegistry.find(key)!!
            assertEquals(key, without.seam.write(s, value), withDriver.seam.write(s, value))
        }
        assertEquals(without.writes.map { it.toList() }, withDriver.writes.map { it.toList() })
        assertArrayEquals(frame(0x50, 6, 45, 0b01, 15), withDriver.frames[0x50])
        val keys = steps.map { WatchSettingRegistry.find(it.first)!! }
        assertEquals(mapOf("smart_alarm_window_min" to 15, "smart_alarm_time" to "06:45", "smart_alarm" to true), withDriver.seam.read(keys))
    }

    @Test fun theDriverRefusesWhatTheModelDoesNotHaveBeforeAnythingIsSent() = runBlocking {
        val dw = Watch("CASIO DW-H5600")
        val r = dw.seam.write(WatchSettingRegistry.find("watch_face")!!, "tide")
        assertEquals(SettingWriteResult.Failed(SettingReasons.NOT_TAKEN), r)
        assertTrue(dw.writes.isEmpty() && dw.reads.isEmpty())
    }

    @Test fun theModelAnswersComeFromTheDriver() {
        assertTrue("face.tide" in SettingsSeam.capabilities("CASIO GBX-H5600"))
        assertTrue("face.tide" !in SettingsSeam.capabilities("CASIO DW-H5600"))
        assertTrue("smart_alarm.on" in SettingsSeam.capabilities("CASIO GM-H5600"))
        assertEquals(emptySet<String>(), SettingsSeam.capabilities(""))
        assertEquals(listOf("time_only", "custom", "steps"), WatchSettingRegistry.find("watch_face")!!.valuesFor!!("CASIO DW-H5600"))
        assertEquals(listOf("time_only", "custom", "steps", "tide"), WatchSettingRegistry.find("watch_face")!!.valuesFor!!("CASIO GBX-H5600"))
    }
    /** The alarm slots of a watch with a driver: the driver's records over the same reads and checked write, the old writer's bytes. */
    @Test fun alarmSlotsGoThroughTheDriverWithTheOldWritersBytes() = runBlocking {
        val dw = Watch("CASIO DW-H5600")
        dw.frames[0x15] = frame(0x15, 0x00, 0x40, 6, 0)
        dw.frames[0x16] = frame(0x16, 0x40, 0x40, 8, 0, 0x00, 0x40, 9, 15, 0x00, 0x40, 10, 30)
        assertTrue(dw.seam.has(Keys.ALARMS))
        val old = listOf(Alarm(7, 30, true), Alarm(8, 0, true, oneTime = true), Alarm(9, 15, false), Alarm(10, 45, true))
        val r = dw.seam.set(Keys.ALARMS, old.map { AlarmSlot(it.hour, it.minute, it.enabled, it.oneTime, it.hasHourlyChime) })
        assertEquals(DriverResult.Ok(Unit), r)
        // As AlarmsIO writes them (library H5600SettingsTest checks it against AlarmsIO itself).
        val expected = listOf(frame(0x15, 0x40, 0x40, 7, 30), frame(0x16, 0x60, 0x40, 8, 0, 0x00, 0x40, 9, 15, 0x40, 0x40, 10, 45))
        assertEquals(expected.map { it.toList() }, dw.writes.map { it.toList() })
        assertEquals(DriverResult.Ok(old.map { AlarmSlot(it.hour, it.minute, it.enabled, it.oneTime, it.hasHourlyChime) }), dw.seam.get(Keys.ALARMS))
        // Any other watch: not the driver's, nothing asked or sent.
        val other = Watch("CASIO GSR-H1000")
        assertEquals(null, other.seam.get(Keys.ALARMS))
        assertEquals(null, other.seam.set(Keys.ALARMS, emptyList()))
        assertTrue(other.reads.isEmpty() && other.writes.isEmpty())
    }
}
