package io.github.excusemi.pulsesquared.i18n

import io.github.excusemi.pulsesquared.plugin.api.MeasurementSystem
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.TemperatureUnit
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugins.AccessGuard
import io.github.excusemi.pulsesquared.plugins.AppPluginHost
import io.mockk.mockk
import java.time.DayOfWeek
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugins' locale: built from the app and the phone, its change events, and a plugin's texts through the host. */
class AppLocaleTest {
    private fun locale(app: String? = null, tags: List<String> = listOf("nl-BE", "en-GB"), region: String? = "BE", zone: String = "Europe/Brussels",
        hour24: Boolean = true, miles: Boolean = false) = AppLocale.of(app, tags, region, zone, hour24, DayOfWeek.MONDAY, miles)

    @After fun reset() { AppLocale.current = PluginLocale.DEFAULT }

    @Test fun theAppsLanguageComesFirst() {
        assertEquals(listOf("en", "nl-BE", "en-GB"), locale(app = "en").languageTags)
        assertEquals(listOf("nl-BE", "en-GB"), locale().languageTags)
        assertEquals(listOf("en"), locale(tags = emptyList()).languageTags)
        val us = locale(tags = listOf("en-US"), region = "US", miles = true)
        assertEquals(MeasurementSystem.US, us.measurementSystem)
        assertEquals(TemperatureUnit.FAHRENHEIT, us.temperatureUnit)
        assertEquals("mi", us.units["distance"])
        assertEquals(MeasurementSystem.UK, locale(region = "GB").measurementSystem)
    }

    @Test fun eachKindOfChangeHasItsEvent() {
        val base = locale()
        assertEquals(emptyList<WatchEvent>(), AppLocale.changes(base, locale()))
        assertEquals(listOf(WatchEvent.LocaleChanged(locale(app = "en"))), AppLocale.changes(base, locale(app = "en")))
        assertEquals(listOf(WatchEvent.UnitsChanged(locale(miles = true))), AppLocale.changes(base, locale(miles = true)))
        assertEquals(listOf(WatchEvent.UnitsChanged(locale(hour24 = false))), AppLocale.changes(base, locale(hour24 = false)))
        assertEquals(listOf(WatchEvent.TimeZoneChanged(locale(zone = "Asia/Tokyo"))), AppLocale.changes(base, locale(zone = "Asia/Tokyo")))
        assertEquals(3, AppLocale.changes(base, locale(app = "en", miles = true, zone = "UTC")).size)
    }

    @Test fun everyPluginGetsTheLocaleEventsWithoutDeclaringAnything() {
        val e = WatchEvent.LocaleChanged(locale())
        assertEquals(e, AccessGuard.event(PluginAccess(), { null }, e))
        assertEquals("0.2.5", AccessGuard.since(WatchEvent.TimeZoneChanged(locale())))
    }

    @Test fun aPluginsTextsComeInTheAppsLanguage() {
        val plugin = object : WatchPlugin {
            override val id = "p"
            override val name = "P"
            override val version = "1"
            override val apiVersion = PluginApi.VERSION
            override val access = PluginAccess()
            override val strings = mapOf(
                "en" to mapOf("hello" to "Hello {name}", "steps.one" to "{count} step", "steps.other" to "{count} steps"),
                "nl" to mapOf("hello" to "Hallo {name}", "steps.other" to "{count} stappen"),
            )
            override suspend fun activate(host: PluginHost) {}
            override suspend fun deactivate() {}
            override suspend fun onEvent(event: WatchEvent) {}
        }
        val host = AppPluginHost(mockk(relaxed = true), plugin)
        AppLocale.current = locale()
        assertEquals("Hallo Ann", host.t("hello", mapOf("name" to "Ann")))
        assertEquals("4 stappen", host.t("steps", count = 4))
        assertEquals("missing.key", host.t("missing.key"))
        AppLocale.current = locale(app = "en")
        assertEquals("1 step", host.t("steps", count = 1))
        assertTrue(host.locale().languageTags.first() == "en")
    }
}
