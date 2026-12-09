package io.github.excusemi.pulsesquared.plugin.api

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.startCoroutine

/**
 * The members of the interface, by name: a member that is added or removed shows here, so the CHANGELOG and the
 * compatibility rule (README) are looked at with it. moveWatchData, valueKeys and the status line
 * composable were removed before the first release.
 */
class ApiSurfaceTest {
    private fun names(c: Class<*>) = c.declaredMethods.map { it.name }.filter { !it.contains('$') }.toSortedSet()

    @Test fun theHostHasExactlyTheseCalls() {
        assertEquals(
            sortedSetOf(
                "activityLogAllowed", "addFood", "command", "context", "contextAt", "declareConditions", "declareNeeds", "declareSources", "declareTriggers", "events", "fireTrigger", "getApiVersion", "getAppVersion", "getContext", "history",
                "locale", "measurementCatalog", "message", "missingPermissions", "notificationReceived", "notify", "publishCalendar", "removeCalendar", "removeFood", "requestPermissions",
                "setCondition", "setContent", "settingCatalog", "sourceSettings", "sourceSkipped", "status", "storage", "subscribe", "t", "updateFood", "userPlugin", "valueCatalog", "workoutRoute",
            ),
            names(PluginHost::class.java),
        )
    }

    // 0.4.18: sources. Additive: every new host call has a default, and a plugin of 0.4.17 still runs on this host.
    @Test fun sourcesAreAdditive() {
        org.junit.Assert.assertTrue(PluginApi.compatible("0.4.17"))
        org.junit.Assert.assertEquals(FailReason.entries.last(), FailReason.DECLINED)
        val old = object : PluginHost by NotHost {}
        org.junit.Assert.assertNull(old.sourceSettings("x", WatchId("w")))
        org.junit.Assert.assertNull(object : WatchPlugin by NoPlugin {}.provides)
        // A plugin constructs these: their constructors are what they are now (a new field is a new type).
        assertEquals(listOf(9), SourceSpec::class.java.constructors.map { it.parameterCount }.filter { it == 9 })
        assertEquals(listOf(7), SourceMessage::class.java.constructors.map { it.parameterCount }.filter { it == 7 })
    }

    // 0.4.19: conditions and calendars. Additive: an older plugin (0.4.17, 0.4.18) runs, the new calls have defaults.
    @Test fun conditionsAndCalendarsAreAdditive() {
        org.junit.Assert.assertTrue(PluginApi.compatible("0.4.17"))
        org.junit.Assert.assertTrue(PluginApi.compatible("0.4.18"))
        val old = object : PluginHost by NotHost {}
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (old.setCondition("x", true) as PluginResult.Failed).reason)
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (old.publishCalendar("x", "X", emptyList()) as PluginResult.Failed).reason)
        org.junit.Assert.assertEquals(emptyList<ConditionSpec>(), object : WatchPlugin by NoPlugin {}.conditions)
        // A plugin constructs these: their constructors are what they are now (a new field is a new type).
        assertEquals(listOf(4), ConditionSpec::class.java.constructors.map { it.parameterCount }.filter { it == 4 })
        assertEquals(listOf(8), CalendarEvent::class.java.constructors.map { it.parameterCount }.filter { it == 8 })
        // Provides keeps its one parameter: conditions came as a new member, not a new parameter.
        assertEquals(listOf(1), Provides::class.java.constructors.map { it.parameterCount }.filter { it == 1 })
    }

    // 0.4.20: actions. Additive: older plugins (0.4.17 to 0.4.19) run; a plugin without actions has none and says NOT_SUPPORTED.
    @Test fun actionsAreAdditive() {
        for (v in listOf("0.4.17", "0.4.18", "0.4.19")) org.junit.Assert.assertTrue(v, PluginApi.compatible(v))
        val old = object : WatchPlugin by NoPlugin {}
        org.junit.Assert.assertEquals(emptyList<ActionSpec>(), old.actions)
        var r: Result<PluginResult<String>>? = null
        suspend { NoPlugin.runAction("x", emptyMap(), ActionContext(null, "Watch button", "button")) }
            .startCoroutine(kotlin.coroutines.Continuation(kotlin.coroutines.EmptyCoroutineContext) { r = it })
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (r!!.getOrThrow() as PluginResult.Failed).reason)
        // A plugin constructs ActionSpec: its constructor is what it is now (a new field is a new type).
        assertEquals(listOf(4), ActionSpec::class.java.constructors.map { it.parameterCount }.filter { it == 4 })
        org.junit.Assert.assertTrue(ActionSpec.ID.matches("run_task"))
        org.junit.Assert.assertTrue(EventKind.WAKEUP_ALARM_STOPPED.role == EventRole.FACT && EventKind.TRIGGER_FIRED.family == EventFamily.APP)
    }

    // 0.4.21: triggers. Additive: older plugins (0.4.17 to 0.4.20) run; an older host says NOT_SUPPORTED, a plugin has none.
    @Test fun triggersAreAdditive() {
        for (v in listOf("0.4.17", "0.4.18", "0.4.19", "0.4.20")) org.junit.Assert.assertTrue(v, PluginApi.compatible(v))
        val old = object : PluginHost by NotHost {}
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (old.fireTrigger("x") as PluginResult.Failed).reason)
        old.declareTriggers(listOf(TriggerSpec("x", "X")))
        org.junit.Assert.assertEquals(emptyList<TriggerSpec>(), object : WatchPlugin by NoPlugin {}.triggers)
        // A plugin constructs TriggerSpec: its constructor is what it is now (a new field is a new type).
        assertEquals(listOf(4), TriggerSpec::class.java.constructors.map { it.parameterCount }.filter { it == 4 })
        org.junit.Assert.assertTrue(TriggerSpec.ID.matches("doorbell") && !TriggerSpec.ID.matches("Door bell"))
    }

    private object NotHost : PluginHost {
        override val context: android.content.Context get() = error("none")
        override val appVersion = ""
        override val apiVersion = "0.4.17"
        override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery) = PluginResult.Ok(Delivered.NOW)
        override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery) = PluginResult.Ok(Delivered.NOW)
        override fun valueCatalog() = emptyList<ValueInfo>()
        override fun settingCatalog(watch: WatchId) = emptyList<SettingInfo>()
        override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> = PluginResult.Ok(emptyList())
        override fun storage(): PluginStorage = error("none")
        override fun storage(watch: WatchId): PluginStorage = error("none")
        override fun missingPermissions() = emptySet<String>()
        override fun requestPermissions() {}
        override fun declareNeeds(needs: PluginNeeds) {}
        override fun status(status: PluginStatus) {}
    }

    private object NoPlugin : WatchPlugin {
        override val id = "old"
        override val name = "Old"
        override val apiVersion = "0.4.17"
        override val version = "1"
        override val access = PluginAccess()
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    // Item 4 of the context: a plugin reads the app's state from the context and its events, never from a getter.
    // history() is the one query left (behind the health kinds).
    @Test fun noGetterOfTheAppsStateIsLeft() {
        val getters = setOf("watches", "connected", "current", "watchName", "lastValues", "settings")
        assertEquals(emptySet<String>(), names(PluginHost::class.java) intersect getters)
        val dump = java.io.File("api/plugin-api.api").readText()
        val host = dump.substringAfter("public abstract interface class io/github/excusemi/pulsesquared/plugin/api/PluginHost {").substringBefore("\n}")
        assertEquals(emptyList<String>(), getters.filter { Regex("\\b$it \\(").containsMatchIn(host) })
    }

    // The history fill from Health Connect is gone: no way back into the app's store, in the code or in the dump apiCheck holds to.
    @Test fun noRestoreApiRemains() {
        org.junit.Assert.assertFalse(Control.entries.any { "RESTORE" in it.name })
        org.junit.Assert.assertFalse(EventKind.entries.any { it.name.endsWith("_RESTORED") })
        val dump = java.io.File("api/plugin-api.api").readText()
        val hits = Regex("(?i)\\w*restor\\w*").findAll(dump).map { it.value }.toSortedSet()
        assertEquals(sortedSetOf<String>(), hits)
    }

    @Test fun theUiHasNoStatusLine() {
        assertEquals(sortedSetOf("ActionsRow", "PageContent", "SettingsScreen", "UserPluginScreen", "getHasActionsRow", "getHasPageContent", "getOpensOnTurnOn", "todayCards", "userPlugins", "WorkoutCard", "workoutCard"), names(PluginUi::class.java))
    }

    @Test fun theNeedsHaveNoFlagThatDoesNothing() {
        val fields = PluginNeeds::class.java.declaredFields.map { it.name }.filter { !it.contains('$') }.toSortedSet()
        assertEquals(sortedSetOf("buttonPress", "exactAlarmAt", "healthReads", "settings", "values", "wakeEveryMinutes"), fields)
    }

    // The plugin's own permission check may wait on a service (Health Connect), so it is a suspend call.
    @Test fun theOwnPermissionCheckSuspends() {
        val m = WatchPlugin::class.java.declaredMethods.single { it.name == "missingPermissions" }
        assertEquals("kotlin.coroutines.Continuation", m.parameterTypes.last().name)
    }

    // A local time without offset has its own type.
    @Test fun aLocalTimeHasItsOwnType() {
        org.junit.Assert.assertTrue(ValueType.entries.map { it.name }.containsAll(listOf("DATE_TIME", "LOCAL_DATE_TIME")))
    }

    // 0.4.22: watch content. Additive: plugins of 0.4.17 to 0.4.21 run, the new call and member have defaults.
    @Test fun contentIsAdditive() {
        for (v in listOf("0.4.17", "0.4.18", "0.4.19", "0.4.20", "0.4.21")) org.junit.Assert.assertTrue(v, PluginApi.compatible(v))
        val old = object : PluginHost by NotHost {}
        val r = kotlinx.coroutines.runBlocking { old.setContent(ContentSlots.FACE, WatchId("w"), "tide") }
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (r as PluginResult.Failed).reason)
        assertEquals(emptyList<ContentSpec>(), object : WatchPlugin by NoPlugin {}.content)
        assertEquals(listOf(2), ContentSpec::class.java.constructors.map { it.parameterCount }.filter { it == 2 })
        assertEquals("WORLD_CITY:2", ContentSlots.of(ContentSlots.WORLD_CITY, 2))
        assertEquals(ContentSlots.FACE, ContentSlots.of(ContentSlots.FACE, 3))
    }

    // 0.4.24: workout routes. Additive: plugins of 0.4.17 to 0.4.23 run, an older host says NOT_SUPPORTED, "everything" never has routes.
    @Test fun routesAreAdditiveAndNamedOnTheirOwn() {
        for (v in listOf("0.4.17", "0.4.20", "0.4.23")) org.junit.Assert.assertTrue(v, PluginApi.compatible(v))
        val old = object : PluginHost by NotHost {}
        val r = kotlinx.coroutines.runBlocking { old.workoutRoute(WatchId("w"), java.time.Instant.EPOCH, java.time.Instant.EPOCH) }
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (r as PluginResult.Failed).reason)
        org.junit.Assert.assertFalse(DataUse.ROUTES in DataUse.ALL)
        org.junit.Assert.assertFalse(DataUse.ROUTES in DataUse.WATCH)
    }

    // 0.4.26: live workout positions and the workout card. Additive: plugins of 0.4.17 to 0.4.25 run; the location is named on its own.
    @Test fun workoutLocationAndCardAreAdditive() {
        for (v in listOf("0.4.17", "0.4.24", "0.4.25")) org.junit.Assert.assertTrue(v, PluginApi.compatible(v))
        org.junit.Assert.assertFalse(DataUse.WORKOUT_LOCATION in DataUse.ALL)
        org.junit.Assert.assertFalse(DataUse.WORKOUT_LOCATION in DataUse.WATCH)
        val ui = object : PluginUi { @androidx.compose.runtime.Composable override fun SettingsScreen(onBack: () -> Unit) {} }
        org.junit.Assert.assertNull(ui.workoutCard(WorkoutView(null, null)))
        org.junit.Assert.assertTrue(WorkoutView(null, null).live)
    }

    // 0.4.27: food entries, field blocks, hourly energy. Additive: plugins of 0.4.17 to 0.4.26 run; food is named on its own; an older host says NOT_SUPPORTED.
    @Test fun foodAndFieldsAreAdditive() {
        for (v in listOf("0.4.17", "0.4.25", "0.4.26")) org.junit.Assert.assertTrue(v, PluginApi.compatible(v))
        org.junit.Assert.assertFalse(DataUse.FOOD in DataUse.ALL)
        org.junit.Assert.assertFalse(DataUse.FOOD in DataUse.WATCH)
        org.junit.Assert.assertFalse(Control.FOOD in Control.ALL)
        org.junit.Assert.assertFalse(DataKind.Food in DataKind.ALL)
        assertEquals(DataUse.FOOD, DataUse.of(DataKind.Food))
        val old = object : PluginHost by NotHost {}
        val r = kotlinx.coroutines.runBlocking { old.addFood(FoodEntry(java.time.Instant.EPOCH, 1.0)) }
        org.junit.Assert.assertEquals(FailReason.NOT_SUPPORTED, (r as PluginResult.Failed).reason)
        org.junit.Assert.assertNull(HourRecord(java.time.LocalDateTime.MIN).kcal)
        org.junit.Assert.assertNull(DayRecord(java.time.LocalDate.MIN).eatenKcal)
    }

    @Test fun thePluginTellsAboutItself() {
        val about = sortedSetOf("getAuthor", "getDescription", "getInfoUrl", "getIssuesUrl", "getLicense", "getSetupNeeds", "getSourceUrl", "getSummary")
        org.junit.Assert.assertTrue(names(WatchPlugin::class.java).containsAll(about))
    }
}
