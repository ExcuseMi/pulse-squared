package io.github.excusemi.pulsesquared.i18n

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.text
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens in Dutch: Settings and the catalog's screens read their texts from values-nl, and every string and
 * plural formats in English, Dutch and German with arguments of its placeholders (a wrong %d or a missing plural form fails
 * here, not on a phone).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "nl-w412dp-h915dp-420dpi")
class DutchScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun settingsInDutch() {
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(receivers = listOf("Home Assistant"), pluginSummary = "2 aan")) } }
        listOf("App-instellingen", "Taal", "Klok", "12 of 24 uur, in de app en op het horloge", "Synchronisatie op de achtergrond", "Gaat naar: Home Assistant", "Kilometer",
            "OVER EN UPDATES", "Problemen oplossen")
            .forEach { rule.onNodeWithText(it).assertExists() }
        assertEquals(3, rule.onAllNodesWithText("Automatisch").fetchSemanticsNodes().size)
    }

    @Test fun aCategoryInDutch() {
        val ui = CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = mapOf("hr_measurement" to "always", "phone_hr_sensor" to "always", "profile_sex" to "female")),
            TestCaps.H5600_PLAIN, connected = false)
        rule.setContent { PulseSquaredTheme { CategoryContent(ui) } }
        listOf("Profiel en doelen", "Verbind het horloge om dit te wijzigen", "Hartslagsensor", "Altijd aan", "Vrouw", "Stapdoel")
            .forEach { rule.onNodeWithText(it, substring = true).assertExists() }
    }

    @Test fun theTidePageInDutch() {
        rule.setContent { PulseSquaredTheme { io.github.excusemi.pulsesquared.ui.tide.TidePageContent(io.github.excusemi.pulsesquared.tide.TidePageSamples.offline,
            io.github.excusemi.pulsesquared.tide.TidePageSamples.NOW_MS, io.github.excusemi.pulsesquared.ui.tide.TidePageActions()) } }
        listOf("Getijden", "Geen netwerk. Gegevens van 2 u geleden.", "Golven", "Deining").forEach { rule.onNodeWithText(it, substring = true).assertExists() }
    }

    @Test @Config(qualifiers = "de-w412dp-h915dp-420dpi") fun settingsInGerman() {
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(receivers = listOf("Home Assistant"))) } }
        listOf("App-Einstellungen", "Sprache", "Kilometer", "Fehlerbehebung").forEach { rule.onNodeWithText(it).assertExists() }
    }

    @Test @Config(qualifiers = "de-w412dp-h915dp-420dpi") fun aCategoryInGerman() {
        val ui = CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = mapOf("hr_measurement" to "always", "phone_hr_sensor" to "always", "profile_sex" to "female")),
            TestCaps.H5600_PLAIN, connected = false)
        rule.setContent { PulseSquaredTheme { CategoryContent(ui) } }
        listOf("Profil und Ziele", "Schrittziel", "Weiblich").forEach { rule.onNodeWithText(it, substring = true).assertExists() }
    }

    @Test fun aSettingWriteFailureInDutch() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val busy = org.avmedia.gshockapi.io.SettingWriteResult.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.BUSY)
        assertEquals("Het horloge stuurt gezondheidsgegevens; probeer het over een minuut opnieuw", busy.text(context, "Automatische pauze"))
        assertEquals("a text the app does not know stays as it is", "write refused",
            org.avmedia.gshockapi.io.SettingWriteResult.Failed("write refused").text(context, "x"))
    }

    @Test fun everyStringFormatsInAllLanguages() {
        val failures = mutableListOf<String>()
        for (tag in listOf("en", "nl", "de")) {
            val base = ApplicationProvider.getApplicationContext<android.content.Context>()
            val res = base.createConfigurationContext(android.content.res.Configuration(base.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }).resources
            for (f in R.string::class.java.fields) {
                val id = f.getInt(null)
                runCatching { res.getString(id, *args(res.getString(id))) }.onFailure { failures += "$tag ${f.name}: ${it.message}" }
            }
            for (f in R.plurals::class.java.fields) {
                val id = f.getInt(null)
                for (n in listOf(1, 5)) runCatching { res.getQuantityString(id, n, *args(res.getQuantityString(id, n), n)) }
                    .onFailure { failures += "$tag ${f.name}($n): ${it.message}" }
            }
        }
        assertEquals(emptyList<String>(), failures)
    }

    /** Arguments for the placeholders of [text]: a number for %d, a word for %s. */
    private fun args(text: String, n: Int = 3): Array<Any> = Regex("""%(\d+\$)?([sdf])""").findAll(text).map {
        when (it.groupValues[2]) { "d" -> n; "f" -> 1.5; else -> "x" }
    }.toList().toTypedArray()
}
