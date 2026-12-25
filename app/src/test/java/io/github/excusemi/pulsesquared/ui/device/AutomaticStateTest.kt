package io.github.excusemi.pulsesquared.ui.device

import io.github.excusemi.pulsesquared.autoface.AutoFaceChoice
import io.github.excusemi.pulsesquared.autoface.AutoFaceStore
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.autoface.Reason as FaceReason
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.FreeKind
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.RuleRunner
import io.github.excusemi.pulsesquared.conditions.RuleState
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The read-only state behind the Watch tab's Automatic group: what each runner keeps of its last decision, per watch. */
class AutomaticStateTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun theFacesLastChoiceIsKeptWithItsReason() {
        val st = AutoFaceStore(Mem())
        assertNull(st.last)
        st.last = AutoFaceChoice(Face(Face.CUSTOM, "heart_rate"), FaceReason.HR_HIGH, 131)
        assertEquals(AutoFaceChoice(Face(Face.CUSTOM, "heart_rate"), FaceReason.HR_HIGH, 131), st.last)
        st.last = AutoFaceChoice(Face(Face.TIME_ONLY), FaceReason.ASLEEP)
        assertEquals(AutoFaceChoice(Face(Face.TIME_ONLY), FaceReason.ASLEEP, null), st.last)
        st.last = null
        assertNull(st.last)
    }

    @Test fun aRulesCheckKeepsItsReasonForTheScreens() {
        val snapshot = ConditionsSnapshot(LocalDateTime.of(2026, 11, 28, 10, 0), freeDay = FreeKind.WEEKEND, worn = true)
        val notFree = Rule(listOf(Condition.FreeDay(Mode.NOT_WHEN)))
        val s = RuleRunner.step(notFree, snapshot, RuleState(), 0).state
        assertEquals(false, s.value)
        assertEquals(Reason(ReasonKind.NOT_MET, listOf(Condition.FreeDay(Mode.NOT_WHEN))), s.why())
        assertNull("an old state without it has none", RuleState(value = true, reason = "on: 08:00 to 21:00").why())
    }

    @Test fun onlyTheFeaturesTheWatchFamilyHasAreShown() {
        assertEquals(AutoKind.entries.toList(), AutomaticRows.supported(Capabilities.of("CASIO GBX-H5600") { false }))
        assertEquals(emptyList<AutoKind>(), AutomaticRows.supported(emptySet()))
        // A model whose driver has the hourly signal and nothing else of the group.
        val hourly = WatchSettingRegistry.find("hourly_signal")!!.driverKey!!.id
        assertEquals(listOf(AutoKind.HOURLY_SIGNAL), AutomaticRows.supported(setOf(Capabilities.CODED_SETTINGS, hourly)))
        val face = WatchSettingRegistry.find("watch_face")!!.driverKey!!.id
        val hr = WatchSettingRegistry.find("hr_measurement")!!.driverKey!!.id
        assertEquals("the heart rate sensor changes nothing by itself", listOf(AutoKind.FACE), AutomaticRows.supported(setOf(Capabilities.CODED_SETTINGS, face, hr)))
    }
}
