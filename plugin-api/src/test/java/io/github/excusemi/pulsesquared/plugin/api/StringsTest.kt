package io.github.excusemi.pulsesquared.plugin.api

import org.junit.Assert.assertEquals
import org.junit.Test

/** A plugin's texts: the fallback order, a missing key, placeholders and plurals. */
class StringsTest {
    private val table = mapOf(
        "en" to mapOf("greeting" to "Welcome home, {name}", "steps.one" to "{count} step", "steps.other" to "{count} steps", "only_en" to "English only"),
        "nl" to mapOf("greeting" to "Welkom thuis, {name}", "steps.one" to "{count} stap", "steps.other" to "{count} stappen"),
        "nl-BE" to mapOf("greeting" to "Welkom thuis, {name}!"),
        "fr" to mapOf("steps.one" to "{count} pas", "steps.other" to "{count} pas (plusieurs)"),
    )

    @Test fun theFallbackIsTheTagThenItsLanguageThenEnglish() {
        assertEquals(listOf("nl-BE", "nl", "fr", "en"), PluginStrings.fallback(listOf("nl_be", "fr")))
        assertEquals("Welkom thuis, Ann!", PluginStrings(table, listOf("nl-BE")).t("greeting", mapOf("name" to "Ann")))
        assertEquals("3 stappen", PluginStrings(table, listOf("nl-BE")).t("steps", count = 3))
        assertEquals("English only", PluginStrings(table, listOf("nl-BE")).t("only_en"))
        assertEquals("Welcome home, Ann", PluginStrings(table, listOf("de-AT")).t("greeting", mapOf("name" to "Ann")))
    }

    @Test fun aMissingKeyGivesTheKey() {
        assertEquals("nothing.here", PluginStrings(table, listOf("nl")).t("nothing.here"))
        assertEquals("steps_x", PluginStrings(emptyMap(), listOf("nl")).t("steps_x", count = 2))
        assertEquals("x", PluginStrings(table, emptyList()).t("x"))
    }

    @Test fun placeholdersAreFilledAndAMissingOneStays() {
        assertEquals("Welcome home, {name}", PluginStrings(table, listOf("en")).t("greeting"))
        assertEquals("a 1 b {c}", PluginStrings.fill("a {x} b {c}", mapOf("x" to 1)))
        assertEquals("null", PluginStrings.fill("{x}", mapOf("x" to null)))
    }

    @Test fun pluralsFollowTheLanguage() {
        val en = PluginStrings(table, listOf("en"))
        assertEquals("1 step", en.t("steps", count = 1))
        assertEquals("0 steps", en.t("steps", count = 0))
        assertEquals("1.5 steps", en.t("steps", count = 1.5))
        assertEquals("1 stap", PluginStrings(table, listOf("nl")).t("steps", count = 1))
        assertEquals("0 pas", PluginStrings(table, listOf("fr")).t("steps", count = 0))
        assertEquals("other", Plurals.category("ja", 1))
        // Only an .other form: used for every count.
        assertEquals("2 x", PluginStrings(mapOf("en" to mapOf("k.other" to "{count} x")), listOf("en")).t("k", count = 2))
        assertEquals("1 x", PluginStrings(mapOf("en" to mapOf("k.other" to "{count} x")), listOf("en")).t("k", count = 1))
    }

    @Test fun localeHasTheFormatHelpers() {
        val nl = PluginLocale(listOf("nl-BE"), region = "BE", timeZone = "Europe/Brussels", units = mapOf("distance" to "km"))
        val us = PluginLocale(listOf("en-US"), timeZone = "America/New_York", hour24 = false, temperatureUnit = TemperatureUnit.FAHRENHEIT,
            measurementSystem = MeasurementSystem.US, units = mapOf("distance" to "mi"))
        assertEquals("1.234,5", PluginFormat.number(nl, 1234.5, 1))
        assertEquals("1,234.5", PluginFormat.number(us, 1234.5, 1))
        assertEquals("5,2 km", PluginFormat.distance(nl, 5200.0))
        assertEquals("3.2 mi", PluginFormat.distance(us, 5200.0))
        assertEquals("70 °F", PluginFormat.temperature(us, 21.0))
        assertEquals("21 °C", PluginFormat.temperature(nl, 21.0))
        val noon = java.time.Instant.parse("2026-11-25T11:00:00Z")
        assertEquals("12:00", PluginFormat.time(nl, noon))
        assertEquals("6:00 AM", PluginFormat.time(us, noon).replace(' ', ' '))
        assertEquals("25/11/2026", PluginFormat.date(nl, noon))
        assertEquals("Europe/Brussels", nl.zone().id)
        assertEquals("UTC", PluginLocale(listOf("en"), timeZone = "Not/AZone").zone().id)
    }
}
