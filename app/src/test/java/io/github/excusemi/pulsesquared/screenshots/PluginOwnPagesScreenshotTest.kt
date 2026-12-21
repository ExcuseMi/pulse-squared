package io.github.excusemi.pulsesquared.screenshots

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin
import io.github.excusemi.pulsesquared.plugin.trmnl.TrmnlPlugin
import io.github.excusemi.pulsesquared.plugins.ui.PluginPage
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

/** A plugin's page with its own settings below the switch, as the app shows it: Home Assistant (with its dashboards) and TRMNL. */
class PluginOwnPagesScreenshotTest : ScreenshotTest() {
    private val gbx = WatchId("gbx")
    private val dw = WatchId("dw")

    /** A host with two paired watches and storage in memory; no network, no watch. */
    private class ShotHost(storage: Map<String, String>) : PluginHost {
        private val mem = LinkedHashMap(storage)
        private val store = object : PluginStorage {
            override fun get(key: String) = mem[key]
            override fun put(key: String, value: String) { mem[key] = value }
            override fun delete(key: String) { mem.remove(key) }
            override fun putAll(values: Map<String, String?>) { values.forEach { (k, v) -> if (v == null) mem.remove(k) else mem[k] = v } }
            override fun keys(): Set<String> = mem.keys.toSet()
        }
        val paired = listOf(
            PairedWatch(WatchId("gbx"), "CASIO GBX-H5600", setOf(Capability.HEALTH_LOG, Capability.STEPS), connected = true),
            PairedWatch(WatchId("dw"), "CASIO DW-B5600", emptySet(), connected = false),
        )
        override val context: Context get() = RuntimeEnvironment.getApplication()
        override val appVersion = "0.1.99"
        override val apiVersion = "0.3.4"
        override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> = PluginResult.Ok(Delivered.NOW)
        override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> = PluginResult.Ok(Delivered.NOW)
        override suspend fun context(): EventContext = EventContext.of(paired)
        override fun valueCatalog(): List<ValueInfo> = emptyList()
        override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> = PluginResult.Ok(emptyList())
        override fun settingCatalog(watch: WatchId): List<SettingInfo> = emptyList()
        override fun storage() = store
        override fun storage(watch: WatchId) = store
        override fun missingPermissions(): Set<String> = emptySet()
        override fun requestPermissions() {}
        override fun declareNeeds(needs: PluginNeeds) {}
        override fun status(status: PluginStatus) {}
        override fun locale() = PluginLocale(listOf(RuntimeEnvironment.getApplication().resources.configuration.locales[0].toLanguageTag()))
    }

    /** Gives [plugin] the host and the app's state the way activate() does, without starting its connection. */
    private fun <P : WatchPlugin> attached(plugin: P, storage: Map<String, String> = emptyMap()): P {
        val host = ShotHost(storage)
        fun set(name: String, value: Any) = plugin.javaClass.getDeclaredField(name).run { isAccessible = true; set(plugin, value) }
        set("host", host)
        set("context", EventContext.of(host.paired))
        return plugin
    }

    private val haStorage = mapOf(
        "ha.url" to "https://home.example.org", "ha.token" to "demo-token", "dashboard.state.gbx" to "managed", "dashboard.lang.gbx" to "en",
        // Conditions for your routines: two entities mapped.
        "facts.mappings" to """[{"id":"f1","name":"Someone home","entity":"zone.home","op":"greater","value":"0"},{"id":"f2","name":"Front door open","entity":"binary_sensor.front_door","op":"equals","value":"on"}]""",
    )
    private val toFacts = { composeRule.onNodeWithText("Add condition").performScrollTo(); Unit }
    private val toFactsNl = { composeRule.onNodeWithText("Voorwaarde toevoegen").performScrollTo(); Unit }

    private fun page(plugin: WatchPlugin, status: String) = @androidx.compose.runtime.Composable {
        PluginPage(
            PluginRow(plugin.id, plugin, status, on = true),
            worksWith = listOf("GBX-H5600 (all features)"),
            onSwitch = {}, onOpenScreen = null, onDeleteData = {}, onBack = {},
            content = { plugin.ui!!.PageContent() },
        )
    }

    /** Set up and connected, as the row's "On, connected" says (the connection itself is not started here). */
    private val ha by lazy {
        attached(HomeAssistantPlugin(), haStorage).also { p ->
            @Suppress("UNCHECKED_CAST")
            (p.javaClass.getDeclaredField("_status").apply { isAccessible = true }.get(p) as kotlinx.coroutines.flow.MutableStateFlow<String>).value =
                "Connected through Home Assistant" // HaTexts' status_connected_ha
        }
    }
    private val trmnl by lazy { attached(TrmnlPlugin()) }
    private val toDashboards = { composeRule.onNodeWithText(HA_DASHBOARD_WATCH).performScrollTo(); Unit }

    @Test fun haLight() = snap("plugin_page_ha", false, content = page(ha, "On, connected"))
    @Test fun haDark() = snap("plugin_page_ha", true, content = page(ha, "On, connected"))
    @Test fun haDashboardsLight() = snap("plugin_page_ha_dashboards", false, before = toDashboards, content = page(ha, "On, connected"))
    @Test fun haDashboardsDark() = snap("plugin_page_ha_dashboards", true, before = toDashboards, content = page(ha, "On, connected"))
    @Test fun haFactsLight() = snap("plugin_page_ha_facts", false, before = toFacts, content = page(ha, "On, connected"))
    @Test fun haFactsDark() = snap("plugin_page_ha_facts", true, before = toFacts, content = page(ha, "On, connected"))
    @Test @Config(qualifiers = "+nl") fun haFactsDutch() = snap("plugin_page_ha_facts_nl", false, before = toFactsNl, content = page(ha, "On, connected"))
    @Test fun trmnlLight() = snap("plugin_page_trmnl", false, content = page(trmnl, "On"))
    @Test fun trmnlDark() = snap("plugin_page_trmnl", true, content = page(trmnl, "On"))
    @Test @Config(qualifiers = "+nl") fun haDutch() = snap("plugin_page_ha_nl", false, content = page(ha, "On, connected"))
    @Test @Config(qualifiers = "+nl") fun trmnlDutch() = snap("plugin_page_trmnl_nl", false, content = page(trmnl, "On"))
    @Test @Config(qualifiers = "+nl") fun trmnlDutchDark() = snap("plugin_page_trmnl_nl", true, content = page(trmnl, "On"))

    /** The app's On switch is TRMNL's only switch: on means it sends (no "Send to TRMNL" of its own). */
    @Test fun trmnlShowsOneSwitch() {
        composeRule.setContent { page(trmnl, "On")() }
        composeRule.onAllNodes(isToggleable()).assertCountEquals(1)
    }

    private companion object {
        const val HA_DASHBOARD_WATCH = "CASIO DW-B5600"
    }
}
