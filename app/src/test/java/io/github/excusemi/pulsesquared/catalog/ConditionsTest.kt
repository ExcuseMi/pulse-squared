package io.github.excusemi.pulsesquared.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionsTest {
    private val ctx = CondContext(
        values = mapOf("mode" to "custom", "goal" to 8000, "on" to true, "unread" to null),
        capabilities = setOf("coded_settings"),
        firmware = "1.10.2",
        app = mapOf(AppStates.CONNECTED to true, AppStates.TRANSFER to false),
    )

    private fun ev(c: Cond) = Conditions.eval(c, ctx)

    @Test fun eq() {
        assertTrue(ev(Cond.Eq("mode", "custom")))
        assertFalse(ev(Cond.Eq("mode", "off")))
        assertTrue("numbers compare by value", ev(Cond.Eq("goal", 8000L)))
        assertTrue(ev(Cond.Eq("on", true)))
    }

    @Test fun inSet() {
        assertTrue(ev(Cond.In("mode", setOf("on", "custom"))))
        assertFalse(ev(Cond.In("mode", setOf("on", "off"))))
    }

    @Test fun range() {
        assertTrue(ev(Cond.Range("goal", 8000, 9000)))
        assertTrue(ev(Cond.Range("goal", 1, 8000)))
        assertFalse(ev(Cond.Range("goal", 8001, 9000)))
        assertFalse("a word is not in a range", ev(Cond.Range("mode", 0, 100)))
    }

    @Test fun capability() {
        assertTrue(ev(Cond.Capability("coded_settings")))
        assertFalse(ev(Cond.Capability(Capabilities.TIDE_FACE)))
    }

    @Test fun firmware() {
        assertTrue(ev(Cond.Firmware(min = "1.9")))
        assertFalse("1.10 is after 1.9, not before", ev(Cond.Firmware(max = "1.9")))
        assertTrue(ev(Cond.Firmware(min = "1.10.2", max = "1.10.2")))
        assertFalse("an unknown firmware matches nothing", Conditions.eval(Cond.Firmware(min = "0"), ctx.copy(firmware = null)))
    }

    @Test fun appState() {
        assertTrue(ev(Cond.AppState(AppStates.CONNECTED)))
        assertFalse(ev(Cond.AppState(AppStates.TRANSFER)))
        assertTrue(ev(Cond.AppState(AppStates.TRANSFER, false)))
    }

    @Test fun andOrNot() {
        val t = Cond.Eq("on", true)
        val f = Cond.Eq("on", false)
        assertTrue(ev(all(t, t)))
        assertFalse(ev(all(t, f)))
        assertTrue(ev(any(f, t)))
        assertFalse(ev(any(f, f)))
        assertTrue(ev(not(f)))
        assertTrue("an empty and holds", ev(Cond.And(emptyList())))
        assertFalse("an empty or does not", ev(Cond.Or(emptyList())))
    }

    @Test fun nesting() {
        val c = all(any(Cond.Eq("mode", "off"), not(Cond.Range("goal", 0, 100))), not(all(Cond.Capability("x"), Cond.AppState(AppStates.CONNECTED))))
        assertTrue(ev(c))
        assertFalse(ev(not(c)))
        assertEquals(setOf("mode", "goal"), Conditions.settingsIn(c))
    }

    @Test fun anUnreadValueMakesEveryComparisonFalse() {
        assertFalse(ev(Cond.Eq("unread", "x")))
        assertFalse(ev(Cond.In("unread", setOf("x"))))
        assertFalse(ev(Cond.Range("unread", Int.MIN_VALUE, Int.MAX_VALUE)))
        assertFalse(ev(Cond.Eq("missing", "x")))
        assertTrue("so its negation holds", ev(not(Cond.Eq("unread", "x"))))
    }

    @Test fun presentationHidesDisablesAndNarrowsValues() {
        val s = CatalogSetting("face", "Face", "x", Control.Choice(listOf("a", "b", "tide")), Source.Phone(PhoneKey.FINE_ADJUSTMENT),
            rules = listOf(Rule(Cond.Eq("mode", "custom"), Effect.DISABLE, "Pick custom")),
            allowed = listOf(AllowedWhen(not(Cond.Capability(Capabilities.TIDE_FACE)), listOf("a", "b"))))
        val p = Present.of(s, ctx)
        assertTrue(p.visible)
        assertFalse(p.enabled)
        assertEquals("Pick custom", p.reason)
        assertEquals(listOf("a", "b"), p.values)
        val tide = Present.of(s, ctx.copy(capabilities = setOf(Capabilities.TIDE_FACE), values = emptyMap()))
        assertTrue(tide.enabled)
        assertEquals(listOf("a", "b", "tide"), tide.values)
        assertFalse("a missing capability hides", Present.of(s.copy(capability = "coded_settings"), ctx.copy(capabilities = emptySet())).visible)
        assertFalse("a hide rule hides", Present.of(s.copy(rules = listOf(Rule(Cond.Eq("on", true), Effect.HIDE))), ctx).visible)
        val away = Present.of(s.copy(rules = emptyList()), ctx.copy(app = mapOf(AppStates.CONNECTED to false)), SettingsCatalog.GLOBAL_RULES)
        assertEquals("Connect the watch to change this", away.reason)
    }

    @Test
    fun beepStyleOnlyWhereTheWatchHasIt() {
        val s = SettingsCatalog.find("notification_pattern")!!
        val values = mapOf<String, Any?>("notification_sound_mode" to "on", "notification_pattern" to "pattern_a")
        assertFalse(Present.of(s, CondContext(values = values, capabilities = setOf(Capabilities.CODED_SETTINGS))).visible)
        assertTrue(Present.of(s, CondContext(values = values, capabilities = setOf(Capabilities.CODED_SETTINGS, Capabilities.BEEP_STYLE))).visible)
        // The GBX-H5600 answers without the byte: its driver leaves the capability out; the DW-H5600 keeps it.
        assertFalse(Capabilities.BEEP_STYLE in org.avmedia.gshockapi.driver.Drivers.capabilities("CASIO GBX-H5600"))
        assertTrue(Capabilities.BEEP_STYLE in org.avmedia.gshockapi.driver.Drivers.capabilities("CASIO DW-H5600"))
    }

    @Test
    fun weekdayLanguageOnlyWhereTheWatchKeepsIt() {
        val s = SettingsCatalog.find("weekday_language")!!
        val values = mapOf<String, Any?>("weekday_language" to "english")
        assertFalse(Present.of(s, CondContext(values = values, capabilities = setOf(Capabilities.CODED_SETTINGS))).visible)
        assertTrue(Present.of(s, CondContext(values = values, capabilities = setOf(Capabilities.CODED_SETTINGS, Capabilities.WEEKDAY_LANGUAGE))).visible)
        // The GBX-H5600 writes the byte but reads 0 back.
        assertFalse(Capabilities.WEEKDAY_LANGUAGE in org.avmedia.gshockapi.driver.Drivers.capabilities("CASIO GBX-H5600"))
    }
}
