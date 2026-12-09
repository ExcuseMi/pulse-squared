package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.ui.PluginDetails

import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The official plugins' summary, description and needs are texts of their own table ("plugin.summary", ...), in
 * English and Dutch, and the Plugins screen shows them in the app's language. Tasker is no app dependency: its
 * TaskerTextsTest checks the same.
 */
class PluginOwnTextsTest {
    private val official: List<WatchPlugin> = listOf(
        io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin(),
        io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectPlugin(),
        io.github.excusemi.pulsesquared.plugin.trmnl.TrmnlPlugin(),
        io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin(),
    )

    @After fun english() { AppLocale.current = PluginLocale.DEFAULT }

    @Test fun everyShownTextIsInTheTableInBothLanguages() {
        val missing = official.flatMap { p ->
            listOf("plugin.summary" to p.summary, "plugin.description" to p.description, "plugin.setup_needs" to p.setupNeeds)
                .filter { (_, v) -> v.isNotBlank() }
                .flatMap { (k, v) ->
                    listOfNotNull(
                        "${p.id} $k en".takeIf { p.strings["en"]?.get(k) != v },
                        "${p.id} $k nl".takeIf { p.strings["nl"]?.get(k).isNullOrBlank() },
                    )
                }
        }
        assertEquals(emptyList<String>(), missing)
    }

    /** What a plugin sends where and stores: item i of each list is "plugin.sends_to.i" / "plugin.stores.i" of its table. */
    @Test fun everyAccessListItemIsInTheTableInBothLanguages() {
        val missing = official.flatMap { p ->
            listOf("sends_to" to p.access.sendsTo, "stores" to p.access.stores).flatMap { (kind, items) ->
                items.flatMapIndexed { i, v ->
                    listOfNotNull(
                        "${p.id} plugin.$kind.$i en".takeIf { p.strings["en"]?.get("plugin.$kind.$i") != v },
                        "${p.id} plugin.$kind.$i nl".takeIf { p.strings["nl"]?.get("plugin.$kind.$i").isNullOrBlank() },
                    )
                }
            }
        }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun thePluginsScreenShowsThemInTheAppsLanguage() {
        val ha = official.first()
        assertEquals(ha.description, PluginDetails.description(ha))
        AppLocale.current = PluginLocale.DEFAULT.copy(languageTags = listOf("nl", "en"), appLanguage = "nl")
        assertEquals(ha.strings.getValue("nl").getValue("plugin.description"), PluginDetails.description(ha))
        assertNotEquals(ha.setupNeeds, PluginDetails.needs(ha))
        assertEquals("Home Assistant", PluginDetails.name(ha))
    }
}
