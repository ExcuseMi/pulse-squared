package io.github.excusemi.pulsesquared.catalog

import java.io.File
import io.github.excusemi.pulsesquared.watchvalues.RawRequester
import io.github.excusemi.pulsesquared.watchvalues.WatchVariables
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The measurements and the family profiles: no orphan value, requirements on real settings, layers, the plugins' value. */
class MeasurementsTest {
    private val builtIn = File("src/main/assets/${FamilyProfiles.ASSET}").readText()
    private val profiles = FamilyProfiles.parse(builtIn)

    /** The kinds of data that are gathered by the watch (not settings, info or the phone's). */
    private val measured = setOf(DataUse.STEPS, DataUse.HEART_RATE, DataUse.SLEEP, DataUse.BLOOD_OXYGEN, DataUse.WORKOUTS, DataUse.BATTERY_AND_TEMPERATURE)

    private val registry = WatchVariables.registry(WatchVariables.Env(
        api = io.mockk.mockk(relaxed = true), features = io.mockk.mockk(relaxed = true),
        raw = RawRequester { _, _ -> emptyList() }, isH5600 = { true }, phoneBattery = { null }, lastSync = { null },
    ))

    @Test fun everyWatchValueIsAMeasurementOrSaysWhyNot() {
        val values = registry.variables.filter { it.meta?.use in measured }.map { it.name }.toSet()
        val listed = Measurements.ALL.flatMap { it.values }
        assertEquals("a value in two measurements", emptyList<String>(), listed.groupBy { it }.filter { it.value.size > 1 }.keys.toList())
        assertEquals("watch values in no measurement", emptySet<String>(), values - listed.toSet() - Measurements.NOT_MEASUREMENTS)
        assertEquals("listed values the app does not have", emptySet<String>(), listed.toSet() + Measurements.NOT_MEASUREMENTS - registry.names)
    }

    @Test fun theBuiltInProfilesHaveNoProblems() {
        assertEquals(emptyList<String>(), FamilyProfiles.problems(profiles))
        assertEquals("3586", "gbx_h5600", FamilyProfiles.family(profiles, "CASIO GBX-H5600")?.id)
    }

    /** Every supported model has its family: the GM-H5600 with its manual's module, buttons, pairing steps and its two versions. */
    @Test fun everySupportedModelHasItsFamily() {
        for (name in io.github.excusemi.pulsesquared.watch.WatchSupport.SUPPORTED) {
            val f = FamilyProfiles.family(profiles, "CASIO $name")
            assertEquals(name, listOf(name), f?.match)
            assertTrue(name, f!!.variants.isNotEmpty() && f.variants.all { it.code.startsWith(name.substringBefore("-H5600") + "-H5600") })
            assertEquals(name, listOf("usb", "solar"), f.battery?.charging)
        }
        val gm = FamilyProfiles.family(profiles, "CASIO GM-H5600")!!
        assertEquals("gm_h5600", gm.id)
        assertEquals("3577", gm.module)
        assertEquals(mapOf("A" to "upper left", "B" to "upper right", "C" to "lower left", "D" to "lower right"), gm.buttons)
        assertEquals(listOf("GM-H5600-1", "GM-H5600-9"), gm.variants.map { it.code })
        assertTrue(gm.variants.all { it.colors.metalBezel && it.nameNl != null })
        assertTrue(gm.pairing.size >= 5 && gm.pairing.all { !it.text.isNullOrBlank() && !it.lang["nl"].isNullOrBlank() && !it.lang["de"].isNullOrBlank() })
        // A name that only looks like one of the family has no entry.
        for (other in listOf("CASIO DW-GH5600", "CASIO GM-GH5600")) assertEquals(other, null, FamilyProfiles.family(profiles, other))
    }

    @Test fun aRequirementOnAnUnknownSettingAndAStepWithAnUnknownButtonFail() {
        val bad = builtIn.replace("\"in\": \"hr_measurement\"", "\"in\": \"hr_tracking\"").replace("\"press\": \"C\"", "\"press\": \"E\"")
        val p = FamilyProfiles.problems(FamilyProfiles.parse(bad))
        assertTrue(p.toString(), p.any { "requirement names unknown setting hr_tracking" in it })
        assertTrue(p.toString(), p.any { "button E" in it })
    }

    @Test fun layersUserOverOfficialOverBuiltInAndABadLayerIsLeftOut() {
        val official = """{"schema":1,"kind":"watch-families","families":[{"id":"gbx_h5600","measurements":{"floors":{"supported":true}}}]}"""
        val user = """{"schema":1,"kind":"watch-families","families":[{"id":"gbx_h5600","measurements":{"resting_heart_rate":{"supported":false}}}]}"""
        val (layered, refused) = FamilyProfiles.layered(builtIn, official, user)
        val gbx = FamilyProfiles.family(layered, "GBX-H5600")!!
        assertEquals(emptyList<String>(), refused)
        assertEquals(true, gbx.of("floors")?.supported)
        assertEquals(false, gbx.of("resting_heart_rate")?.supported)
        assertEquals("the rest stays built-in", Gathering.MANUAL, gbx.of("blood_oxygen")?.gathering)

        val badUser = """{"schema":1,"kind":"watch-families","families":[{"id":"gbx_h5600","measurements":{"sleep":{"supported":true,"requirements":[{"eq":"no_such","value":1}]}}}]}"""
        val newer = """{"schema":9,"kind":"watch-families","families":[]}"""
        val (kept, why) = FamilyProfiles.layered(builtIn, newer, badUser)
        assertEquals(2, why.size)
        assertEquals(profiles, kept)
    }

    @Test fun pluginsGetTheEntryAsAWatchValueWithSupportStepsAndRequirements() {
        val v = MeasurementsValue.of(profiles, "CASIO GBX-H5600")
        assertEquals(Measurements.ALL.map { it.id }, v.keys.toList())
        val spo2 = v.getValue("blood_oxygen")
        assertEquals("manual", spo2["gathering"])
        assertEquals("no steps: the button steps were wrong", emptyList<Any>(), spo2["steps"] ?: emptyList<Any>())
        assertEquals(listOf("hr_measurement"), v.getValue("heart_rate")["required_settings"])
        assertEquals(false, v.getValue("floors")["supported"])
        assertEquals("unknown family: support unknown", null, MeasurementsValue.of(profiles, "CASIO GW-B5600").getValue("floors")["supported"])
        val served = registry.variables.single { it.name == MeasurementsValue.KEY }
        assertEquals(DataUse.WATCH_INFO, served.meta?.use)
    }

    @Test fun pluginsGetTheFamilysMeasurementCatalogueWithFloorsUnsupportedOnTheGbx() {
        val infos = MeasurementsValue.infos(profiles, "CASIO GBX-H5600")
        assertEquals(Measurements.ALL.map { it.id }, infos.map { it.id })
        val floors = infos.single { it.id == "floors" }
        assertEquals(false, floors.supported)
        assertEquals(listOf("health.stairs_up", "health.stairs_down"), floors.valueKeys)
        assertEquals(true, infos.single { it.id == "steps" }.supported)
        assertEquals("manual", infos.single { it.id == "blood_oxygen" }.gathering)
        assertEquals("unknown family: support unknown", null, MeasurementsValue.infos(profiles, "CASIO GW-B5600").single { it.id == "floors" }.supported)
    }
}
