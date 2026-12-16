package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.TemperatureUnit
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** t(), locale and format.* in JS are the plugin interface's texts and locale (plugin-api 0.2.5). */
class JsTextsTest {
    private val manifest = """
        id: texts
        name: Texts
        version: 1
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED, LOCALE_CHANGED]
        strings:
          en: { hello: "Hello {name}", steps.one: "{count} step", steps.other: "{count} steps", only_en: English }
          nl: { hello: "Hallo {name}" }
    """.trimIndent()

    private fun files(code: String, extra: Map<String, String> = emptyMap()) = PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code) + extra)

    private suspend fun run(code: String, locale: PluginLocale, extra: Map<String, String> = emptyMap()): List<String> {
        val f = files(code, extra)
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        val r = UserPluginRunner(m, code, setOf("event:WATCH_BUTTON_PRESSED"), QuickJsEngine(), strings = JsTexts.table(m, f), locale = { locale })
        r.start()?.let { throw it }
        val out = r.handle("WATCH_BUTTON_PRESSED", JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0))!!
        r.close()
        out.error?.let { throw it }
        return out.logs
    }

    @Test fun textsFollowTheLocaleWithFallbackPlaceholdersAndPlurals() = runBlocking {
        val code = "on('WATCH_BUTTON_PRESSED', e => { log(t('hello', {name: 'Ann'})); log(t('only_en')); log(t('steps', {}, 1)); log(t('steps', {}, 5)); log(t('missing')) })"
        assertEquals(listOf("Hallo Ann", "English", "1 step", "5 steps", "missing"), run(code, PluginLocale(listOf("nl-BE"))))
        assertEquals("Hello Ann", run(code, PluginLocale(listOf("en-US"))).first())
        // strings/<tag>.json adds to and overrides the manifest's section.
        assertEquals("Dag Ann", run(code, PluginLocale(listOf("nl")), mapOf("strings/nl.json" to """{"hello": "Dag {name}"}""")).first())
    }

    @Test fun localeAndFormatAreTheAppsOwn() = runBlocking {
        val us = PluginLocale(listOf("en-US"), region = "US", timeZone = "America/New_York", hour24 = false, temperatureUnit = TemperatureUnit.FAHRENHEIT, units = mapOf("distance" to "mi"))
        val code = "on('WATCH_BUTTON_PRESSED', e => { log(locale.timeZone); log(format.distance(1609.344)); log(format.temperature(100)); log(format.number(1234.5, 1)); log(format.time(0)) })"
        assertEquals(listOf("America/New_York", "1 mi", "212 °F", "1,234.5", "7:00 PM"), run(code, us))
        val be = PluginLocale(listOf("nl-BE"), region = "BE", timeZone = "Europe/Brussels")
        assertEquals(listOf("Europe/Brussels", "1,6 km", "100 °C", "1.234,5", "01:00"), run(code, be))
    }

    @Test fun aLocaleEventReachesAListeningPluginWithoutAPermission() = runBlocking {
        val host = FakeHost()
        val p = StoredPlugin("texts", files("on('LOCALE_CHANGED', e => log(e.locale.languageTags[0] + ' ' + locale.languageTags[0]))"), on = true, approved = setOf("event:WATCH_BUTTON_PRESSED"))
        UserPluginStore(host.storage()).save(p)
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1L }
        rt.activate(host)
        assertEquals(emptyList<String>(), rt.views["texts"]!!.manifest!!.permissions.filter { it.contains("LOCALE") })
        rt.onEvent(WatchEvent.LocaleChanged(PluginLocale(listOf("fr-BE"))))
        assertEquals(listOf("log: fr-BE fr-BE"), rt.views["texts"]!!.runs.single().lines)
    }

    @Test fun checkNamesABadStringsFile() = runBlocking {
        val r = PluginCheck.check(files("log(1)", mapOf("strings/nl.json" to "[1, 2]")), QuickJsEngine())
        assertEquals("strings/nl.json", r.errors.single().file)
        assertTrue(PluginCheck.check(files("log(1)", mapOf("strings/nl.json" to """{"a": "b"}""")), QuickJsEngine()).ok)
    }
}
