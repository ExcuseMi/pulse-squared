package io.github.excusemi.pulsesquared.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogCheckTest {
    private fun setting(id: String, vararg rules: Rule) =
        CatalogSetting(id, id, "line", Control.Switch, Source.Phone(PhoneKey.TIME_ADJUSTMENT_NOTIFY), rules = rules.toList())

    private fun cat(vararg s: CatalogSetting) = listOf(Category("c", "C", "c", CategoryIcon.WATCH, "accent", listOf(Section("s", "S", s.toList()))))

    private fun dis(c: Cond) = Rule(c, Effect.DISABLE, "why")

    @Test
    fun theCatalogHasNoProblems() {
        assertEquals(emptyList<String>(), CatalogCheck.problems(SettingsCatalog.CATEGORIES))
    }

    @Test
    fun anUnknownIdFailsTheCheck() {
        val p = CatalogCheck.problems(cat(setting("a", dis(Cond.Eq("nope", true)))), registryKeys = null)
        assertEquals(listOf("a: condition names unknown setting nope"), p)
        val nested = CatalogCheck.problems(cat(setting("a", dis(not(any(Cond.Range("deep", 0, 1)))))), registryKeys = null)
        assertTrue(nested.single().contains("deep"))
    }

    @Test
    fun cyclesFailTheCheck() {
        val loop = cat(setting("a", dis(Cond.Eq("b", true))), setting("b", dis(Cond.Eq("c", true))), setting("c", dis(not(Cond.Eq("a", true)))))
        val p = CatalogCheck.problems(loop, registryKeys = null)
        assertEquals(1, p.size)
        assertTrue(p.single(), p.single().startsWith("condition cycle: "))
        assertNotNull("a setting reading itself", CatalogCheck.cycle(listOf(setting("x", dis(Cond.Eq("x", true))))))
        assertNull("a chain is fine", CatalogCheck.cycle(listOf(setting("a", dis(Cond.Eq("b", true))), setting("b"))))
    }

    @Test
    fun unknownCapabilitiesStatesDuplicatesAndMissingReasonsFail() {
        val p = CatalogCheck.problems(cat(
            setting("a", dis(Cond.Capability("warp_drive"))),
            setting("b", dis(Cond.AppState("raining"))),
            setting("b"),
            setting("d", Rule(Cond.Eq("a", true), Effect.DISABLE)),
        ), registryKeys = null)
        assertTrue(p.toString(), p.any { "warp_drive" in it })
        assertTrue(p.toString(), p.any { "raining" in it })
        assertTrue(p.toString(), p.any { it == "b: listed twice" })
        assertTrue(p.toString(), p.any { "without a reason" in it })
    }

    @Test
    fun codedSettingsMustMatchTheirCodec() {
        val wrong = CatalogSetting("step_goal", "Goal", "x", Control.Switch, Source.Coded("step_goal"))
        val p = CatalogCheck.problems(cat(wrong), registryKeys = setOf("step_goal"))
        assertTrue(p.toString(), p.any { "a switch on a non on/off setting" in it })
        val missing = CatalogCheck.problems(cat(setting("a")), registryKeys = setOf("step_goal"))
        assertTrue(missing.toString(), missing.any { "coded setting step_goal is in no category" in it })
        val badChoice = CatalogSetting("length_unit", "Unit", "x", Control.Choice(listOf("km", "furlongs")), Source.Coded("length_unit"))
        assertTrue(CatalogCheck.problems(cat(badChoice), registryKeys = setOf("length_unit")).any { "furlongs" in it })
    }

    /** A switch is only for a true on/off: a choice of two values (light duration, time format, km or miles) is not. */
    @Test
    fun aSwitchOnATwoValueSettingFailsTheCheck() {
        val duration = CatalogSetting("d", "Light duration", "How long", Control.Switch, Source.Classic(ClassicField.LIGHT_DURATION))
        val format = CatalogSetting("f", "Time format", "12 or 24", Control.Switch, Source.Classic(ClassicField.TIME_FORMAT))
        val fine = CatalogSetting("m", "Fine adjustment", "ms", Control.Switch, Source.Phone(PhoneKey.FINE_ADJUSTMENT))
        val p = CatalogCheck.problems(cat(duration, format, fine), registryKeys = null)
        assertEquals(3, p.count { "not on/off" in it })
        val tone = CatalogSetting("t", "Button tone", "beep", Control.Switch, Source.Classic(ClassicField.BUTTON_TONE))
        assertEquals(emptyList<String>(), CatalogCheck.problems(cat(tone), registryKeys = null))
    }
}
