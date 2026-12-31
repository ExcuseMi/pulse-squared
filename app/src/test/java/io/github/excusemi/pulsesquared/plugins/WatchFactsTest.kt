package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.Executor
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.EventFamily
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.UserRequests
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The sources of the watch's own events and the person's taps: who is the actor of each. */
class WatchFactsTest {
    private val goal = WatchSettingVariables.valueKey("step_goal")

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
    }

    @After fun tearDown() {
        Events.clear()
        AppSettingWrites.clear()
        AppSettingWrites.clock = System::currentTimeMillis
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    @Test fun aSettingChangedOnTheWatchIsAWatchEventWithTheWatchAsActorAndNoReason() {
        val e = WatchFacts.settingsRead("W", mapOf(goal to 8000L), mapOf(goal to 9000L)).single()
        assertEquals(EventKind.WATCH_SETTING_CHANGED, e.kind)
        assertEquals(EventFamily.WATCH, e.family)
        assertEquals(ActorType.WATCH, e.actor.type)
        assertEquals("W", e.actor.id)
        assertNull(e.reason)
        assertNull("a watch event has no executedAt", e.executedAt)
        assertEquals(9000L, e.fields["step_goal"]?.value)
        assertTrue(EventText.line(e)!!.startsWith("Changed on the watch: "))
    }

    // Since the context: the read still records the value (state), but as the app's write, without a row.
    @Test fun theReadAfterAnAppWriteIsNoWatchChange() {
        AppSettingWrites.mark("step_goal")
        val read = WatchFacts.settingsRead("W", mapOf(goal to 8000L), mapOf(goal to 9000L))
        assertTrue(read.none { it.fields[EventText.CHANGE]?.value == EventText.Change.WATCH.name || EventText.line(it) != null })
        // The mark is taken by that read: a later change is the watch's.
        val later = WatchFacts.settingsRead("W", mapOf(goal to 9000L), mapOf(goal to 7000L)).single()
        assertEquals(EventText.Change.WATCH.name, later.fields[EventText.CHANGE]?.value)
    }

    @Test fun anOldMarkDoesNotHideAChangeOnTheWatch() {
        var now = 0L
        AppSettingWrites.clock = { now }
        AppSettingWrites.mark("step_goal")
        now = AppSettingWrites.KEEP_MS + 1
        assertEquals(1, WatchFacts.settingsRead("W", mapOf(goal to 8000L), mapOf(goal to 9000L)).size)
    }

    @Test fun aFirstReadOrTheSameValueIsNoChange() {
        assertTrue(WatchFacts.settingChanges(emptyMap(), mapOf(goal to 9000L)) { _, _ -> false }.isEmpty())
        assertTrue("6420.0 kept is the 6420 read", WatchFacts.settingChanges(mapOf(goal to 9000.0), mapOf(goal to 9000L)) { _, _ -> false }.isEmpty())
        assertTrue("not a setting", WatchFacts.settingChanges(mapOf("watch.battery" to 50L), mapOf("watch.battery" to 40L)) { _, _ -> false }.isEmpty())
    }

    @Test fun aButtonPressIsAWatchEvent() {
        val e = WatchFacts.buttonPressed("W")!!
        assertEquals(EventKind.WATCH_BUTTON_PRESSED, e.kind)
        assertEquals(ActorType.WATCH, e.actor.type)
        assertEquals("PHONE FINDER chosen on the watch", EventText.line(e))
    }

    @Test fun aSettingTheUserChangesInTheAppIsAUserRequestWithReasonUser() = runBlocking {
        val access = mockk<WatchSettingsAccess>(relaxed = true)
        coEvery { access.write(any(), any()) } returns SettingWriteResult.Done
        val store = CatalogStore(access, io.github.excusemi.pulsesquared.testutil.OneLink.repository(), mockk(relaxed = true), mockk(relaxed = true))
        val setting = SettingsCatalog.find("step_goal")!!
        assertEquals(WriteOutcome.Done, store.write(setting, 9000))
        val req = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_REQUESTED))).single()
        assertEquals(ActorType.USER, req.actor.type)
        assertEquals(UserRequests.REASON, req.reason)
        val done = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_DONE))).single()
        assertEquals(req.id, done.correlationId)
        assertEquals(ActorType.USER, done.actor.type)
        assertTrue(done.executedAt != null && done.startedAt != null)
    }
}
