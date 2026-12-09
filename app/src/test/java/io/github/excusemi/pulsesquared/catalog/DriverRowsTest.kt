package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watchvalues.SettingsSeam
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.SafeSettingWrite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog rows of a watch with a data-file driver follow the keys its driver lists for that model, not "coded
 * settings or not"; a watch without a driver keeps the model table's rows; the H5600 family's rows are as before.
 * Classic settings of a driver watch are read and written through the driver.
 */
class DriverRowsTest {
    /** The rows on the pages of the watch named [name], by category; [classic] the model table's features (no driver). */
    private fun rows(name: String, classic: (String) -> Boolean = { false }): Map<String, List<String>> {
        val ctx = CondContext(capabilities = Capabilities.of("CASIO $name", classic))
        return SettingsCatalog.CATEGORIES.associate { c -> c.id to c.settings.filter { it.onPage && Present.of(it, ctx).visible }.map { it.id } }
            .filterValues { it.isNotEmpty() }
    }

    private val light = listOf("auto_light", "light_duration")
    private val gmwTime = listOf("classic_date_format", "weekday_language", "classic_time_adjustment", "classic_adjustment_minutes", "phone_adjustment_notify")
    private val gmw = mapOf(
        "watch" to light + gmwTime + "classic_power_saving",
        "notifications" to listOf("classic_button_tone", "hourly_signal"),
    )

    private val h5600Watch = listOf("auto_light", "light_duration", "weekday_language")
    private val h5600 = mapOf(
        // "Sunrise and sunset here" is no catalog card row: Watch settings shows it under Time and button.
        "watch" to h5600Watch,
        "health" to listOf("profile_height_cm", "profile_weight_kg", "profile_birth_date", "profile_sex", "energy_unit", "wrist_side", "wear_detection", "max_heart_rate",
            "resting_heart_rate", "vo2max", "training_background", "phone_hr_sensor", "step_goal", "step_reminder",
            "monthly_run_km", "monthly_run_hours", "breathing_minutes"),
        "activity" to listOf("activity_running", "activity_walking", "activity_gym_workout", "activity_interval_timer"),
        "faces" to listOf("watch_face", "custom_slot"),
        "alarms" to listOf("smart_alarm", "smart_alarm_time", "smart_alarm_window_min", "smart_alarm_snooze", "countdown_timer"),
        // The sound and vibration modes are no rows: the page shows each event (WatchAlerts).
        "notifications" to listOf("notification_pattern", "notification_language",
            "notification_off_at_night", "hourly_signal"),
    )

    @Test fun theGmwB5000FamilyShowsItsClassicRows() {
        for (m in listOf("GMW-B5000", "GW-B5600", "MRG-B5000", "GCW-B5000")) assertEquals(m, gmw, rows(m))
        // The DW-B5600 has no auto light.
        assertEquals(gmw + ("watch" to gmw.getValue("watch") - "auto_light"), rows("DW-B5600"))
    }

    @Test fun theModelsWithTheFontShowIt() {
        for (m in listOf("GMW-BZ5000", "GW-BX5600")) assertEquals(m, gmw + ("watch" to gmw.getValue("watch") + "classic_font"), rows(m))
    }

    @Test fun theStandardFamilyShowsWhatEachModelHas() {
        // GA and the like: no auto light.
        assertEquals(gmw + ("watch" to gmw.getValue("watch") - "auto_light"), rows("GA-B2100"))
        // GPR: no weekday language.
        assertEquals(gmw + ("watch" to gmw.getValue("watch") - "weekday_language"), rows("GPR-B1000"))
    }

    @Test fun theEcbModelsHaveDoNotDisturbAndNoPowerSaving() {
        assertEquals(mapOf("watch" to light + gmwTime, "notifications" to listOf("classic_button_tone", "hourly_signal", "classic_do_not_disturb")), rows("ECB-30"))
    }

    @Test fun theMtgModels() {
        assertEquals(mapOf("watch" to gmw.getValue("watch"), "notifications" to listOf("classic_button_tone")), rows("MTG-B1000"))
        val b3000 = mapOf("watch" to listOf("light_duration", "classic_time_adjustment", "classic_adjustment_minutes", "phone_adjustment_notify"),
            "notifications" to listOf("classic_button_tone"))
        assertEquals(b3000, rows("MTG-B3000"))
        assertEquals(b3000, rows("MTG-B3100"))
    }

    @Test fun theOceanusAndAblModels() {
        assertEquals(mapOf("watch" to listOf("classic_time_adjustment", "phone_adjustment_notify")), rows("OCW-S400"))
        assertEquals(mapOf("watch" to listOf("light_duration", "classic_time_adjustment", "classic_adjustment_minutes", "phone_adjustment_notify", "classic_power_saving"),
            "notifications" to listOf("classic_button_tone", "hourly_signal")), rows("ABL-100WE"))
    }

    @Test fun theH5600FamilyIsAsBefore() {
        for (m in listOf("DW-H5600", "GM-H5600")) assertEquals(m, h5600, rows(m))
        // The GBX-H5600 ignores the weekday language, answers without the beep style and takes its sunrise place from the tide port.
        assertEquals(h5600 + ("watch" to h5600Watch - "weekday_language") + ("notifications" to h5600.getValue("notifications") - "notification_pattern"), rows("GBX-H5600"))
    }

    @Test fun aWatchWithoutADriverKeepsTheModelTablesRows() {
        assertEquals(mapOf(
            "watch" to listOf("classic_auto_light", "classic_light_duration", "classic_time_format", "classic_date_format", "classic_language", "classic_time_adjustment",
                "classic_adjustment_minutes", "phone_adjustment_notify", "classic_power_saving", "classic_font"),
            "notifications" to listOf("classic_button_tone", "classic_key_vibration"),
        ), rows("GSR-H1000") { true })
        assertEquals(emptyMap<String, List<String>>(), rows("GSR-H1000") { false })
    }

    /** Every row a driver watch shows is a key its driver lists, for every model of every family. */
    @Test fun everyRowOfADriverWatchIsOneOfItsDriversKeys() {
        for (m in listOf("GMW-B5000", "GMW-BZ5000", "GA-B2100", "ECB-30", "MTG-B3000", "OCW-S400", "ABL-100WE", "GBX-H5600")) {
            val caps = SettingsSeam.capabilities("CASIO $m")
            val shown = rows(m).values.flatten().map { SettingsCatalog.find(it)!! }
            shown.forEach { assertTrue("$m ${it.id}", it.driverKey in caps) }
        }
    }

    private class Gmw {
        val frames = mutableMapOf(
            0x13 to byteArrayOf(0x13, 0x01, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            0x11 to ByteArray(20).also { it[0] = 0x11; it[12] = 0x00; it[13] = 30 },
        )
        val writes = ArrayList<ByteArray>()
        val seam = SettingsSeam(
            watchName = { "CASIO GMW-B5000" },
            readFrame = { code -> frames[code]?.copyOf() },
            update = { code, touched, change, expectedBack, matches ->
                SafeSettingWrite({ frames[it]?.copyOf() }, { f -> writes += f; frames[f[0].toInt() and 0xFF] = f }).update(code, touched, expectedBack, matches, change)
            },
        )

        suspend fun read(id: String) = ClassicViaDriver.read(SettingsCatalog.find(id)!!) { seam.get(it) }
        suspend fun write(id: String, v: Any) = ClassicViaDriver.write(SettingsCatalog.find(id)!!, v) { k, value -> seam.set(k, value) }
    }

    @Test fun theClassicTimeAdjustmentOfAGmwGoesThroughItsDriver() = runBlocking {
        val w = Gmw()
        assertEquals(true, w.read("classic_time_adjustment"))
        assertEquals(30, w.read("classic_adjustment_minutes"))
        assertEquals(WriteOutcome.Done, w.write("classic_time_adjustment", false))
        // Set bit 0x80 of byte 12 means off; nothing else of the frame changed.
        assertEquals(0x80, w.frames.getValue(0x11)[12].toInt() and 0xFF)
        assertEquals(false, w.read("classic_time_adjustment"))
        assertEquals(WriteOutcome.Done, w.write("classic_adjustment_minutes", 45))
        assertEquals(45, w.frames.getValue(0x11)[13].toInt())
        assertEquals(45, w.read("classic_adjustment_minutes"))
        assertEquals(false, w.read("classic_time_adjustment"))
        assertEquals(2, w.writes.size)
    }

    @Test fun theOtherClassicRowsOfAGmwGoThroughItsDriverInTheCatalogsValues() = runBlocking {
        val w = Gmw()
        assertEquals("MM:DD", w.read("classic_date_format"))
        assertEquals(WriteOutcome.Done, w.write("classic_date_format", "DD:MM"))
        assertEquals(1, w.frames.getValue(0x13)[4].toInt())
        assertEquals("DD:MM", w.read("classic_date_format"))
        assertEquals(true, w.read("classic_button_tone"))
        assertEquals(WriteOutcome.Done, w.write("classic_button_tone", false))
        assertEquals(false, w.read("classic_button_tone"))
        assertEquals(WriteOutcome.Done, w.write("classic_power_saving", false))
        assertEquals(false, w.read("classic_power_saving"))
    }

    @Test fun aWatchWithoutADriverOrAFieldWithoutAKeyKeepsTheClassicPath() = runBlocking {
        val generic = SettingsSeam(watchName = { "CASIO GSR-H1000" }, readFrame = { null }, update = { _, _, _, _, _ -> error("nothing is written") })
        val s = SettingsCatalog.find("classic_time_adjustment")!!
        assertSame(ClassicViaDriver.Elsewhere, ClassicViaDriver.read(s) { generic.get(it) })
        assertEquals(null, ClassicViaDriver.write(s, true) { k, v -> generic.set(k, v) })
        // Button vibration: no driver has it.
        assertSame(ClassicViaDriver.Elsewhere, ClassicViaDriver.read(SettingsCatalog.find("classic_key_vibration")!!) { Gmw().seam.get(it) })
    }
}
