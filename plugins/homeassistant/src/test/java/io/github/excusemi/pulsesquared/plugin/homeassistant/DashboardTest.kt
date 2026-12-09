package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SettingType
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugin's own dashboard: made from the entities the watch has, kept up to date, never one it did not make or someone changed. */
class DashboardTest {
    private val id = WatchId("gshock-aabbccddeeff")
    private val gbx = PairedWatch(id, "CASIO GBX-H5600", Watches.GBX_CAPS, true)
    private val path = "${ExternalIds.DASHBOARD_PREFIX}-aabbccddeeff"
    private val ch = FakeChannel()
    private val storage = MemStorage()
    private val store = DashboardStore { storage }
    private val sync = DashboardSync({ ch }, store)

    private fun input(w: PairedWatch = gbx, catalog: List<SettingInfo> = DashboardGolden.GBX_CATALOG, unsupported: Set<String> = DashboardGolden.GBX_UNSUPPORTED, lang: String = "en", goal: Int? = null) =
        DashboardInput(w, catalog, goal, true, unsupported, lang)

    private fun register(vararg objs: String) = objs.forEach { ch.entities["${ExternalIds.ID_PREFIX}_${id.key}_$it"] = "sensor.casio_gbx_h5600_$it" }

    @Suppress("UNCHECKED_CAST")
    private fun saved(): Map<String, Any?> = ch.dashboards.getValue(path).second as Map<String, Any?>

    @Test fun theDashboardOfEachWatchKindIsItsGolden() = runTest {
        for (case in DashboardGolden.CASES) {
            val c = FakeChannel()
            DashboardGolden.registerAll(c, case.watch, case.catalog)
            val s = DashboardSync({ c }, DashboardStore { MemStorage() })
            val r = s.create(DashboardInput(case.watch, case.catalog, case.goal, true, case.unsupported, case.lang))
            assertTrue(case.name + ": " + r.message, r.ok)
            DashboardGolden.check(case.name, c.dashboards.getValue(Dashboard.urlPath(case.watch.id)).second)
        }
    }

    @Test fun onlyMeasurementsTheFamilyHasAreShownEvenWhenHomeAssistantStillHasTheEntity() = runTest {
        register("steps_today", "sleep_score")
        sync.create(input(unsupported = DashboardGolden.GBX_UNSUPPORTED + "health.sleep_score"))
        val text = Json.write(saved())
        assertTrue(text.contains("sensor.casio_gbx_h5600_steps_today"))
        assertFalse("a measurement the family does not have", text.contains("sleep_score"))
        // Not in the family's list (unknown): shown as before.
        sync.remove(id, asked = true)
        sync.create(input(unsupported = emptySet()))
        assertTrue(Json.write(saved()).contains("sensor.casio_gbx_h5600_sleep_score"))
    }

    @Test fun aNewDashboardHasOnlyWhatTheWatchHas() = runTest {
        register("steps_today", "heart_rate", "battery", "connected", "setting_watch_face", "workout_sport")
        val r = sync.create(input(goal = 9000))
        assertTrue(r.message, r.ok)
        assertEquals("dash_r_created", r.key)
        assertEquals(1, ch.calls("lovelace/dashboards/create").size)
        val text = Json.write(saved())
        assertTrue(Dashboard.isOurs(saved(), id))
        assertTrue(text, text.contains("\"max\":9000") && text.contains("sensor.casio_gbx_h5600_setting_watch_face"))
        assertTrue(text.contains("sensor.casio_gbx_h5600_workout_sport"))
        assertFalse("no sleep section without sleep entities", text.contains("\"Sleep\""))
        assertFalse("no unavailable tiles", text.contains("sleep_score") || text.contains("hr_rest"))
    }

    @Test fun createIsIdempotent() = runTest {
        register("steps_today")
        assertEquals("dash_r_created", sync.create(input()).key)
        assertEquals("dash_r_up_to_date", sync.create(input()).key)
        assertEquals("dash_r_up_to_date", sync.update(input())?.key)
        assertEquals(1, ch.calls("lovelace/dashboards/create").size)
        assertEquals(1, ch.calls("lovelace/config/save").size)
    }

    @Test fun aUserMadeDashboardAtTheSamePathIsLeftAlone() = runTest {
        register("steps_today")
        val mine = mapOf("title" to "Mine", "views" to listOf(mapOf("cards" to emptyList<Any>())))
        ch.dashboards[path] = "id_user" to mine
        assertFalse(sync.create(input()).ok)
        assertEquals(mine, ch.dashboards.getValue(path).second)
        assertTrue(ch.calls("lovelace/config/save").isEmpty())
        sync.remove(id, asked = true)
        assertTrue("never deleted", ch.dashboards.containsKey(path) && ch.calls("lovelace/dashboards/delete").isEmpty())
        // An empty dashboard someone made (no config saved yet) is not the plugin's either.
        ch.dashboards[path] = "id_user" to null
        assertFalse(sync.create(input()).ok)
        assertTrue(ch.calls("lovelace/config/save").isEmpty())
    }

    @Test fun anOwnDashboardFollowsTheEntitiesWhileThePluginKeepsIt() = runTest {
        register("steps_today")
        assertNull("nothing made unasked", sync.update(input()))
        assertTrue(ch.calls("lovelace/dashboards/create").isEmpty())
        sync.create(input())
        register("sleep_score", "setting_bedtime")
        assertEquals("dash_r_updated", sync.update(input())?.key)
        assertEquals(2, ch.calls("lovelace/config/save").size)
        assertTrue(Json.write(saved()).contains("sensor.casio_gbx_h5600_sleep_score"))
        assertEquals(1, ch.calls("lovelace/dashboards/create").size)
    }

    @Test fun aDashboardEditedInHomeAssistantIsNeverOverwrittenNorRemovedByItself() = runTest {
        register("steps_today")
        sync.create(input())
        @Suppress("UNCHECKED_CAST")
        val edited = (saved() as Map<String, Any?>) + ("title" to "My watch")
        ch.dashboards[path] = ch.dashboards.getValue(path).first to edited
        register("sleep_score")
        assertEquals("dash_r_edited", sync.update(input())?.key)
        assertEquals(DashboardStore.State.TAKEN_OVER, store.get(id)?.state)
        assertNull("no more updates", sync.update(input()))
        assertEquals("dash_r_taken", sync.create(input()).key)
        assertEquals(1, ch.calls("lovelace/config/save").size)
        assertEquals(edited, saved())
        // The watch removed: the edited dashboard stays.
        assertEquals("dash_r_kept", sync.remove(id, asked = false).key)
        assertTrue(ch.dashboards.containsKey(path))
    }

    @Test fun afterTakeOverThePluginChangesNothing() = runTest {
        register("steps_today")
        sync.create(input())
        assertEquals("dash_r_taken", sync.takeOver(id).key)
        register("sleep_score", "heart_rate")
        assertNull(sync.update(input()))
        assertEquals("dash_r_taken", sync.create(input()).key)
        assertEquals(1, ch.calls("lovelace/config/save").size)
        sync.remove(id, asked = false)
        assertTrue("a taken over dashboard is not removed with the watch", ch.dashboards.containsKey(path))
        assertEquals("asked: the plugin's own one goes", "dash_r_removed", sync.remove(id, asked = true).key)
        assertFalse(ch.dashboards.containsKey(path))
    }

    @Test fun aDashboardWithoutAFingerprintIsTheirs() = runTest {
        // Made by an older version (or the plugin's data was cleared): the plugin cannot tell it is unchanged.
        register("steps_today")
        sync.create(input())
        storage.map.clear()
        register("sleep_score")
        assertEquals("dash_r_edited", sync.create(input()).key)
        assertEquals(1, ch.calls("lovelace/config/save").size)
    }

    @Test fun aDashboardDeletedInHomeAssistantIsNotMadeAgainUnasked() = runTest {
        register("steps_today")
        sync.create(input())
        ch.dashboards.remove(path)
        assertEquals("dash_r_gone", sync.update(input())?.key)
        assertNull(store.get(id))
        assertEquals(1, ch.calls("lovelace/dashboards/create").size)
    }

    @Test fun itsOwnDashboardIsRemovedWhenAskedOrWithTheWatch() = runTest {
        register("steps_today")
        sync.create(input())
        assertEquals("dash_r_removed", sync.remove(id, asked = false).key)
        assertFalse(ch.dashboards.containsKey(path))
        assertNull(store.get(id))
    }

    @Test fun theTextsStayInTheLanguageTheDashboardWasMadeIn() = runTest {
        register("steps_today", "sleep_score")
        sync.create(input(lang = "nl"))
        assertTrue(Json.write(saved()).contains("\"Vandaag\""))
        register("heart_rate")
        sync.update(input(lang = "en"))
        val text = Json.write(saved())
        assertTrue(text.contains("\"Hartslag\"") && !text.contains("\"Today\""))
        assertEquals("nl", Dashboard.language(listOf("nl-BE", "en")))
        assertEquals("en", Dashboard.language(listOf("fr-FR")))
    }

    @Test fun withoutAnAdministratorTheYamlStillComes() = runTest {
        register("steps_today")
        ch.refuse = "unauthorized"
        val r = sync.create(input())
        assertEquals(DashboardSync.NO_ADMIN, r.key)
        assertTrue("shown in the plugin's status", r.failure)
        ch.states += listOf("sensor.casio_gbx_h5600_steps_today", "sensor.casio_gbx_h5600_recent_heart_rate", "select.casio_gbx_h5600_watch_face", "sensor.casio_gbx_h5600_floors_up_unconfirmed")
        val y = sync.yaml(input(goal = 10000))
        assertTrue(y.message, y.ok)
        assertTrue(y.yaml, y.yaml.contains("entity: sensor.casio_gbx_h5600_steps_today") && y.yaml.contains("max: 10000"))
        assertTrue(y.yaml.contains("entity: select.casio_gbx_h5600_watch_face") && y.yaml.contains("sensor.casio_gbx_h5600_recent_heart_rate"))
        assertFalse(y.yaml.contains("floors"))
        assertTrue(ch.dashboards.isEmpty())
    }

    @Test fun noHomeAssistantNoDashboardAndNoCrash() = runTest {
        ch.isReady = false
        val r = sync.create(input())
        assertEquals(DashboardSync.NOT_CONNECTED, r.key)
        assertTrue(r.failure)
        val broken = object : HaChannel {
            override val ready = true
            override suspend fun call(message: Map<String, Any?>): HaReply = error("socket closed")
            override fun send(message: Map<String, Any?>) = false
            override fun subscribe(message: Map<String, Any?>, onEvent: (Map<String, Any?>) -> Unit): Int? = null
            override fun unsubscribe(id: Int) = false
        }
        val s = DashboardSync({ broken }, store)
        for (res in listOf(s.create(input()), s.remove(id, asked = true), s.yaml(input()))) {
            assertEquals("dash_r_error", res.key)
            assertTrue(res.failure)
            assertEquals("Dashboard not made: socket closed", res.message)
        }
    }

    @Test fun aRefusedOrMissingHomeAssistantShowsInThePluginsStatus() = runTest {
        val host = FakeHost()
        val w = host.add(id.key, gbx.name, Watches.GBX_CAPS, Watches.GBX_CATALOG)
        Watches.config().copy(haUrl = "https://ha.example", haToken = "eyJ0-token-value").save(host.plugin)
        val haCh = FakeChannel().also { it.refuse = "unauthorized" }
        val plugin = HomeAssistantPlugin({ FakeLink() }, {}, { _, _ -> haCh })
        plugin.activate(host)
        plugin.createDashboard(w)
        val until = System.currentTimeMillis() + 10_000
        while (plugin.dashboardStatus.value[w] == null && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(DashboardSync.NO_ADMIN, plugin.dashboardStatus.value[w]?.key)
        assertTrue(host.statuses.toString(), host.statuses.any { it == io.github.excusemi.pulsesquared.plugin.api.PluginStatus.Error("Dashboard: Making dashboards needs an administrator's token; copy the YAML instead") })
        assertNull("nothing kept after a refusal", plugin.dashboardState(w))
        plugin.deactivate()
    }

    @Test fun theColoursAreThePulseSquaredTokens() {
        @Suppress("UNCHECKED_CAST")
        val dark = ((JsonReader.read(java.io.File("../../design/tokens.json").readText()) as Map<String, Any?>)["color"] as Map<String, Any?>)["dark"] as Map<String, Any?>
        DashboardColors.USED.forEach { (token, value) -> assertEquals(token, dark[token], value) }
    }

    @Test fun theFingerprintIgnoresKeyOrderButNotContent() {
        val a = linkedMapOf("a" to 1, "b" to listOf(linkedMapOf("x" to "1", "y" to 2)))
        val b = linkedMapOf("b" to listOf(linkedMapOf("y" to 2L, "x" to "1")), "a" to 1L)
        assertEquals(Dashboard.hash(a), Dashboard.hash(b))
        assertFalse(Dashboard.hash(a) == Dashboard.hash(a + ("a" to 2)))
    }
}

/** The golden dashboards (src/test/resources/dashboard): one per kind of watch. UPDATE_GOLDEN=1 writes them anew. */
object DashboardGolden {
    data class Case(val name: String, val watch: PairedWatch, val catalog: List<SettingInfo>, val unsupported: Set<String>, val lang: String, val goal: Int?)

    val GBX_CATALOG = listOf(
        SettingInfo("watch_face", SettingType.CHOICE, label = "Watch face", choices = listOf("Activity", "Heart rate", "Tide")),
        SettingInfo("auto_light", SettingType.BOOL, label = "Auto light"),
        SettingInfo("hr_measurement", SettingType.CHOICE, label = "Heart rate measurement", choices = listOf("Always", "Activities", "Off")),
        SettingInfo("step_goal", SettingType.WHOLE, label = "Step goal", range = 1000..50000),
        SettingInfo("bedtime", SettingType.TIME, label = "Bedtime"),
    )

    /** The GBX-H5600 family's list: floors not supported (the rest supported or not known). */
    val GBX_MEASUREMENTS = listOf(
        MeasurementInfo("steps", "Steps", "steps", "day_total", listOf("health.steps_today"), true),
        MeasurementInfo("energy", "Energy", "kcal", "day_total", listOf("health.kcal_today", "health.energy_total_kcal", "health.energy_active_kcal"), true),
        MeasurementInfo("floors", "Floors", "floors", "day_total", listOf("health.stairs_up", "health.stairs_down"), false),
    )
    val GBX_UNSUPPORTED = Entities.unsupportedKeys(GBX_MEASUREMENTS)

    /** A DW-H5600 family watch: no blood oxygen, temperature or home time; everything outside its list unsupported. */
    private val DW_CAPS = setOf(Capability.BATTERY, Capability.STEPS, Capability.HEALTH_LOG, Capability.HEART_RATE, Capability.SLEEP, Capability.WORKOUTS, Capability.NOTIFICATIONS, Capability.WATCH_SETTINGS)
    private val DW_UNSUPPORTED = setOf("health.stairs_up", "health.stairs_down", "health.cardio_load_ratio", "health.recharge_status", "health.spo2")

    val CASES = listOf(
        Case("gbx-h5600", PairedWatch(WatchId("gshock-aabbccddeeff"), "CASIO GBX-H5600", Watches.GBX_CAPS, true), GBX_CATALOG, GBX_UNSUPPORTED, "en", 9000),
        Case("dw-h5600-nl", PairedWatch(WatchId("gshock-a1b2c3d4e5f6"), "CASIO DW-H5600", DW_CAPS, true), GBX_CATALOG.filter { it.key != "bedtime" }, DW_UNSUPPORTED, "nl", null),
        Case("ocw-no-health", PairedWatch(WatchId("gshock-112233445566"), "CASIO OCW-S7000", Watches.OCW_CAPS, true), Watches.OCW_CATALOG, emptySet(), "en", null),
    )

    /**
     * Home Assistant's registry after discovery of [w], with stale entities of every measurement too (floors that an
     * older version announced): the dashboard must pick the real ones itself.
     */
    fun registerAll(c: FakeChannel, w: PairedWatch, catalog: List<SettingInfo>) {
        val prefix = "${ExternalIds.ID_PREFIX}_${w.id.key}_"
        val objs = Entities.VALUES.filter { it.needs == null || it.needs in w.capabilities }.map { it.obj } +
            catalog.map { "setting_" + it.key } + listOfNotNull("notify".takeIf { Capability.NOTIFICATIONS in w.capabilities }, "refresh", "button", "last_command")
        val predicted = Dashboard.predictedEntities(w, catalog)
        objs.forEach { o -> c.entities[prefix + o] = predicted[o] ?: "sensor.${Entities.slug(w.name)}_$o" }
    }

    fun check(name: String, config: Any?) {
        val file = java.io.File("src/test/resources/dashboard/$name.json")
        val actual = pretty(JsonReader.read(Json.write(config)), 0) + "\n"
        if (System.getenv("UPDATE_GOLDEN") == "1") { file.parentFile.mkdirs(); file.writeText(actual); return }
        assertTrue("missing golden $file (UPDATE_GOLDEN=1 writes it)", file.exists())
        assertEquals("golden $name", file.readText(), actual)
    }

    private fun pretty(v: Any?, indent: Int): String {
        val pad = "  ".repeat(indent + 1)
        val end = "  ".repeat(indent)
        return when (v) {
            is Map<*, *> -> if (v.isEmpty()) "{}" else v.entries.joinToString(",\n", "{\n", "\n$end}") { "$pad${Json.write(it.key.toString())}: ${pretty(it.value, indent + 1)}" }
            is List<*> -> if (v.isEmpty()) "[]" else v.joinToString(",\n", "[\n", "\n$end]") { pad + pretty(it, indent + 1) }
            else -> Json.write(v)
        }
    }
}
