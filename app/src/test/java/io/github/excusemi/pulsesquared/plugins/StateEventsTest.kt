package io.github.excusemi.pulsesquared.plugins

import java.time.DayOfWeek
import java.util.concurrent.Executor
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Measurements
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhoneFacts
import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.MeasurementSystem
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.TemperatureUnit
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Every piece of state is a `_CHANGED` event, so the context holds it; and a plugin sees only what it may. */
class StateEventsTest {
    private var now = 1_000_000L
    private val w = "W"

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.clock = { now++ }
        Events.sink = {}
        AppSettingWrites.clear()
    }

    @After fun reset() {
        Events.clear()
        AppSettingWrites.clear()
        Events.clock = System::currentTimeMillis
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private fun sample(c: Control): Any = when (c) {
        Control.Switch -> true
        is Control.Choice -> c.values.first()
        is Control.Stepper -> c.range.first.toLong()
        is Control.Slider -> c.range.first.toLong()
        is Control.Number -> c.range.first.toLong()
        Control.Time -> "07:30"
        Control.Date -> "2026-11-25"
        is Control.Text -> "default"
    }

    private fun ctxName(name: String) = Events.context.value.entries[StateNames.key(ContextScope.WATCH, w, name)]

    /** The table against the catalogues: each setting the app shows and each one the registry has is state. */
    @Test fun everyCatalogSettingIsAWatchSettingChangedState() {
        val keys = SettingsCatalog.ALL.associate { it.id to sample(it.control) } +
            WatchSettingRegistry.ALL.filter { SettingsCatalog.find(it.key) == null }.associate { it.key to "x" }
        WatchFacts.settingsSeen(w, keys)
        for (k in keys.keys) assertEquals(k, EventKind.WATCH_SETTING_CHANGED, ctxName(ContextNames.setting(k))?.kind)
        // Seen the first time: no Recent row says it changed.
        assertTrue(Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGED))).all { EventText.line(it) == null })
    }

    /** The same through a values read: every setting value key reaches the context, not only those the watch changed. */
    @Test fun aValuesReadPutsEverySettingInTheContext() {
        val fresh = WatchSettingRegistry.ALL.associate { WatchSettingVariables.valueKey(it.key) to "v" }
        WatchFacts.settingsRead(w, emptyMap(), fresh)
        for (s in WatchSettingRegistry.ALL) assertEquals(s.key, "v", ctxName(ContextNames.setting(s.key))?.field?.value)
        assertTrue("read again: nothing new", WatchFacts.settingsRead(w, fresh, fresh).isEmpty())
    }

    /** The table against the measurements catalogue: every value of every measurement is a WATCH_VALUES_CHANGED state. */
    @Test fun everyMeasurementValueIsAWatchValuesChangedState() {
        val fresh = Measurements.ALL.flatMap { it.values }.associateWith { 1L }
        val fields = WatchFacts.valueFields(w, emptyMap(), fresh)
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch(w), fields, watch = w)
        for (k in fresh.keys) assertEquals(k, EventKind.WATCH_VALUES_CHANGED, ctxName(k)?.kind)
        assertTrue("the same again: nothing changed", WatchFacts.valueFields(w, fresh, fresh).isEmpty())
    }

    /** The values the context gains do not change the words of the read's row. */
    @Test fun theReadRowStaysTheSame() {
        val before = mapOf("health.steps_today" to 100L)
        val fresh = mapOf("health.steps_today" to 6420L, "health.hr_rest" to 52L, "health.kcal_today" to 900L)
        val fields = WatchFacts.valueFields(w, before, fresh, skip = setOf("health.hr_rest"))
        val e = Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch(w), fields, watch = w)!!
        assertEquals(RecentWords.valuesRead(before, fresh, io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok(Unit), setOf("health.hr_rest")), EventText.line(e))
        assertEquals(52L, ctxName("health.hr_rest")?.field?.value)
        assertEquals(900L, ctxName("health.kcal_today")?.field?.value)
    }

    @Test fun aWriteIsTheSettingsStateAfterItWithoutARow() {
        val req = Events.request(EventKind.WATCH_SETTING_CHANGE_REQUESTED, Actor.user(), RecentWords.settingFields(mapOf("step_goal" to 9000L)), watch = w)!!
        val e = WatchFacts.settingsWritten(w, mapOf("step_goal" to 9000L), req.id).single()
        assertEquals(req.id, e.causedBy)
        assertEquals(EventText.Change.WRITE.name, e.fields[EventText.CHANGE]?.value)
        assertNull(EventText.line(e))
        assertEquals(9000L, ctxName("setting.step_goal")?.field?.value)
        // The read that follows says the same: no event, no "Changed on the watch".
        val key = WatchSettingVariables.valueKey("step_goal")
        assertTrue(WatchFacts.settingsRead(w, mapOf(key to 9000L), mapOf(key to 9000L)).isEmpty())
        // A change on the watch itself is still a row.
        val byHand = WatchFacts.settingsRead(w, mapOf(key to 9000L), mapOf(key to 7000L)).single()
        assertTrue(EventText.line(byHand)!!.startsWith("Changed on the watch: "))
    }

    @Test fun aWatchIsWhatItIsAsState() {
        val e = WatchFacts.info(w, paired = true, name = "GBX-H5600", capabilities = listOf("NOTIFICATIONS", "BATTERY"))!!
        assertEquals(EventKind.WATCH_INFO_CHANGED, e.kind)
        assertNull("the same again", WatchFacts.info(w, paired = true, name = "GBX-H5600", capabilities = listOf("BATTERY", "NOTIFICATIONS")))
        assertEquals("BATTERY,NOTIFICATIONS", ctxName(ContextNames.CAPABILITIES)?.field?.value)
        // The picked model is the watch's too.
        Events.emit(EventKind.WATCH_MODEL_CHANGED, Actor.user(), mapOf(EventText.MODEL to EventField("GBX-H5600-1")), watch = w)
        assertEquals("GBX-H5600-1", ctxName(ContextNames.MODEL)?.field?.value)
        WatchFacts.info(w, paired = false)
        assertEquals(false, ctxName(ContextNames.PAIRED)?.field?.value)
        assertNull("removed: the rest of its info is gone", ctxName(ContextNames.NAME))
    }

    @Test fun aPluginsStateAndTheTidePortAreState() {
        val tasker = Actor.plugin("tasker", "Tasker", "1")
        StateFacts.plugin(tasker, PluginState.Active, paused = false)
        assertNull("the same again", StateFacts.plugin(tasker, PluginState.Active, paused = false))
        StateFacts.plugin(tasker, PluginState.Active, paused = true)
        val app = Events.context.value.entries.values.filter { it.scope == ContextScope.APP }.associate { it.name to it.field.value }
        assertEquals(mapOf("plugin.tasker.state" to "PAUSED"), app)
        StateFacts.tidePort(w, Actor.user(), "Ostend", auto = false)
        assertEquals("Ostend", ctxName("tide_port.port")?.field?.value)
    }

    private val locale = PluginLocale(
        languageTags = listOf("nl-BE", "en"), appLanguage = null, region = "BE", timeZone = "Europe/Brussels", hour24 = false,
        firstDayOfWeek = DayOfWeek.SUNDAY, measurementSystem = MeasurementSystem.UK, temperatureUnit = TemperatureUnit.FAHRENHEIT,
        units = mapOf(PluginLocale.UNIT_DISTANCE to "mi"),
    )

    @Test fun theLocaleIsStateThatEveryPluginSees() {
        assertEquals(3, StateFacts.locale(locale).size)
        assertTrue("the same again", StateFacts.locale(locale).isEmpty())
        val moved = StateFacts.locale(locale.copy(timeZone = "Asia/Tokyo")).single()
        assertEquals(EventKind.TIMEZONE_CHANGED, moved.kind)
        // No permission at all: the locale is not personal.
        val nobody = LogReader("x", PluginAccess(), allowed = false)
        val c = PluginActivityLog.context(Events.context.value, nobody) { null }
        assertEquals(locale.copy(timeZone = "Asia/Tokyo"), c.locale())
        assertNull("no Recent row", EventText.line(moved))
    }

    @Test fun aPluginWithoutAPermissionSeesNoKeyOfThatKind() {
        val uses: ValueUses = { k -> if (k == "health.steps_today") DataUse.STEPS else if (k == WatchSettingVariables.valueKey("step_goal")) DataUse.WATCH_SETTINGS else null }
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch(w), mapOf("health.steps_today" to EventField(6420L)), watch = w)
        WatchFacts.settingsSeen(w, mapOf("step_goal" to 8000L))
        PhoneFacts.post(EventKind.DND_CHANGED, mapOf(PhoneEventKinds.DND to EventField(true)))
        Events.emit(EventKind.SLEEP_STARTED, Actor.phone(), mapOf("confidence" to EventField(90L), "heart_rate" to EventField(52L)), watch = "")
        StateFacts.plugin(Actor.plugin("other", "Other", "1"), PluginState.Active, paused = false)
        StateFacts.plugin(Actor.plugin("me", "Me", "1"), PluginState.Active, paused = false)
        StateFacts.locale(locale)
        fun names(access: Set<DataUse>, allowed: Boolean = true) =
            PluginActivityLog.context(Events.context.value, LogReader("me", PluginAccess(reads = access), allowed), uses).entries.map { it.name }.toSet()
        val localeNames = names(emptySet()) - "plugin.me.state"
        assertTrue(localeNames.isNotEmpty() && localeNames.all { it.startsWith("locale.") || it.startsWith("units.") || it.startsWith("timezone.") })
        assertTrue("its own state needs nothing", "plugin.me.state" in names(emptySet()))
        val log = names(setOf(DataUse.ACTIVITY_LOG))
        assertTrue("the log alone: no steps, setting or phone state", listOf("health.steps_today", "setting.step_goal", "dnd.dnd").none { it in log })
        assertTrue("another plugin's state is in the log", "plugin.other.state" in log)
        assertTrue("health.steps_today" in names(setOf(DataUse.ACTIVITY_LOG, DataUse.STEPS)))
        assertTrue("setting.step_goal" in names(setOf(DataUse.ACTIVITY_LOG, DataUse.WATCH_SETTINGS)))
        val phone = names(setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_STATE))
        assertTrue("dnd.dnd" in phone && "sleep" in phone && "sleep.confidence" in phone)
        assertTrue("a sleep's heart rate needs HEART_RATE too", "sleep.heart_rate" !in phone)
        assertTrue("sleep.heart_rate" in names(setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_STATE, DataUse.HEART_RATE)))
        // The person said no to the log: a value or setting still by its kind (as the getters served them), the rest not.
        val no = names(DataUse.ALL, allowed = false)
        assertTrue("health.steps_today" in no && "setting.step_goal" in no)
        assertTrue(listOf("dnd.dnd", "sleep", "plugin.other.state").none { it in no })
        assertTrue("no steps declared", "health.steps_today" !in names(DataUse.ALL - DataUse.STEPS, allowed = false))
        assertEquals(WatchId(w), PluginActivityLog.context(Events.context.value, LogReader("me", PluginAccess(reads = DataUse.ALL), true), uses).watches().single())
    }

    /** Which watch it is and whether it is connected is seen by every plugin, with nothing declared. */
    @Test fun watchIdentityAndConnectionNeedNothing() {
        WatchFacts.info(w, paired = true, name = "CASIO GBX-H5600", capabilities = listOf("BATTERY"), model = "GBX-H5600-1")
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(w), mapOf(EventText.CONNECTED to EventField(true)), watch = w)
        val nobody = LogReader("x", PluginAccess(), allowed = false)
        val c = PluginActivityLog.context(Events.context.value, nobody) { null }
        val pw = c.pairedWatch(WatchId(w))!!
        assertEquals(io.github.excusemi.pulsesquared.plugin.api.PairedWatch(WatchId(w), "CASIO GBX-H5600", setOf(io.github.excusemi.pulsesquared.plugin.api.Capability.BATTERY), true, "GBX-H5600-1"), pw)
        val live = Events.query(EventFilter()).mapNotNull { PluginActivityLog.visible(it, nobody) { null } }.map { it.kind }.toSet()
        assertEquals(setOf(EventKind.WATCH_INFO_CHANGED, EventKind.WATCH_CONNECTION_CHANGED), live)
    }

    /** Every value the getters served is state: the app's and the phone's values and the step goal too. */
    @Test fun everyValueButASettingIsState() {
        val fresh = mapOf("app.last_sync" to "2026-11-26T08:00:00+01:00", "phone.battery" to 64L, "health.step_goal" to 8000L, "health.recorded_at" to "2026-11-26T07:55:00")
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch(w), WatchFacts.valueFields(w, emptyMap(), fresh), watch = w)
        for ((k, v) in fresh) assertEquals(k, v, ctxName(k)?.field?.value)
        assertTrue("a setting value is a setting's state", !WatchFacts.isStateValue(WatchSettingVariables.valueKey("step_goal")))
    }

    /** After a restart the context says the watches as they are: a removed one not paired, none connected that is not. */
    @Test fun aRestartSettlesTheWatchesState() {
        val gone = "GONE"
        WatchFacts.info(gone, paired = true, name = "CASIO DW-H5600")
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(gone), mapOf(EventText.CONNECTED to EventField(true)), watch = gone)
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(w), mapOf(EventText.CONNECTED to EventField(true)), watch = w)
        val pw = io.github.excusemi.pulsesquared.plugin.api.PairedWatch(WatchId(w), "CASIO GBX-H5600", emptySet(), connected = false, model = "GBX-H5600")
        WatchFacts.reconcile(listOf(pw), connected = null)
        val c = PluginActivityLog.context(Events.context.value, LogReader("x", PluginAccess(), allowed = false)) { null }
        assertEquals(listOf(pw), c.pairedWatches())
        assertEquals(false, c.of(WatchId(gone))[ContextNames.CONNECTED]?.value)
        assertTrue("the same again: nothing", WatchFacts.reconcile(listOf(pw), connected = null).isEmpty())
    }
}
