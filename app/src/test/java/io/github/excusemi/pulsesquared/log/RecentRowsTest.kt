package io.github.excusemi.pulsesquared.log

import java.util.concurrent.Executor
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventJson
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy
import io.github.excusemi.pulsesquared.ui.recent.RecentText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The Recent rows and the App log's event lines are both the rendering of the stored event, never a stored text. */
class RecentRowsTest {
    // Events.sink as the app has it: another test may have silenced it and not put it back.
    @Before fun setUp() { Events.install(null, Executor { it.run() }); Events.clear(); Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) } }
    @After fun reset() { Events.clear(); Events.clock = System::currentTimeMillis }

    private fun texts() = RecentText.rows(Events.events.value).map { EventText.line(it) }

    @Test fun theAppsEventsReadAsBefore() {
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("A"), mapOf(EventText.CONNECTED to EventField(true)), watch = "A")
        AppLog.failure(LogSource.Health, "LifeLog step refresh failed")
        AppLog.failure(LogSource.App, "Session closed with an error")
        PhoneNotificationPolicy.decisionEvent("Signal", null)
        PhoneNotificationPolicy.decisionEvent("Mail", "muted")
        Events.emit(EventKind.WATCH_WORKOUT_RECEIVED, Actor.watch("A"), mapOf(EventText.SPORT to EventField("Running")), watch = "A")
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("A"), mapOf(EventText.CONNECTED to EventField(false)), watch = "A")
        assertEquals(
            listOf(
                "Watch disconnected", "Workout stored: Running", "Notification from Mail skipped (muted)",
                "Notification from Signal sent to the watch", "Session closed with an error", "Health: LifeLog step refresh failed", "Watch connected",
            ),
            texts(),
        )
        val looks = RecentText.rows(Events.events.value).map { EventText.look(it) }
        assertEquals(
            listOf(RecentKind.DISCONNECTED, RecentKind.WORKOUT, RecentKind.NOTIFICATION, RecentKind.NOTIFICATION, RecentKind.PROBLEM, RecentKind.PROBLEM, RecentKind.CONNECTED),
            looks,
        )
    }

    @Test fun aPhoneNotificationWithNoWatchConnectedIsNotSaidAsSent() {
        PhoneNotificationPolicy.decisionEvent("Signal", null, waits = true)
        PhoneNotificationPolicy.decisionEvent("Phone", PhoneNotificationPolicy.NO_WATCH)
        PhoneNotificationPolicy.decisionEvent("Pills", null, updated = true)
        assertEquals(listOf("Notification from Pills updated on the watch without a buzz", "Notification from Phone skipped (no watch connected)", "Notification from Signal waits for the watch"), texts())
    }

    @Test fun theRowTextIsRenderedNotStored() {
        val e = Events.emit(EventKind.WATCH_WORKOUT_RECEIVED, Actor.watch("A"), mapOf(EventText.SPORT to EventField("Running")), watch = "A")!!
        assertEquals("Workout stored: Running", EventText.line(e))
        assertFalse("the stored event holds no row text", "Workout stored" in EventJson.write(e))
        assertEquals(EventText.line(e), EventText.line(EventJson.read(EventJson.write(e))!!))
    }

    @Test fun theAppLogLineIsTheEventsWords() {
        AppLog.failure(LogSource.Workouts, "Saving the workout failed", IllegalStateException("db at /data/x?token=1"))
        // The last Workouts line: a background connection of another test may log meanwhile.
        val line = AppLog.recentLines().last { " Workouts: " in it }
        assertTrue(line, line.endsWith(" W Workouts: Saving the workout failed (IllegalStateException)"))
        assertEquals("Workouts: Saving the workout failed (IllegalStateException)", texts().first())
    }

    @Test fun requestsAndQuietResultsShowNoRowAndEachWatchItsOwn() {
        val ha = Actor.plugin("home_assistant", "Home Assistant", "0.1.3")
        val req = Events.request(EventKind.WATCH_READ_REQUESTED, Actor.app(), watch = "A")!!
        Events.result(req, io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.OK))
        Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, ha, mapOf(EventText.MESSAGE to EventField("Broker not reachable")), watch = "B")
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch("A"), RecentWords.readFields(emptyMap(), mapOf("watch.battery" to 80)), watch = "A")
        assertEquals(listOf("Synced: battery 80%"), RecentText.rows(Events.events.value, "A").map { EventText.line(it) })
        assertEquals(listOf("Synced: battery 80%", "Broker not reachable"), texts())
        assertEquals("a plugin's row names it", "Home Assistant", EventText.source(RecentText.rows(Events.events.value, "B").single()))
        repeat(RecentText.KEEP + 10) { Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, ha, mapOf(EventText.MESSAGE to EventField("e$it")), watch = "A") }
        assertEquals(RecentText.KEEP, RecentText.rows(Events.events.value, "A").size)
    }

    /** The texts the Recent list showed before it was rendered from events, each from the event the app now emits. */
    @Test fun theTextsAreTheSameAsBefore() {
        val ha = Actor.plugin("home_assistant", "Home Assistant", null)
        fun ev(kind: EventKind, actor: Actor, f: Map<String, EventField>, o: io.github.excusemi.pulsesquared.events.Outcome? = null) =
            io.github.excusemi.pulsesquared.events.Event("x", kind, actor, 0L, "UTC", outcome = o, fields = f)
        val failed = io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.FAILED, "TIMEOUT", "the watch did not answer in time")
        val cases = listOf(
            "Synced: steps 6,420, sleep 6 h 28 (score 54), battery 83%" to ev(EventKind.WATCH_VALUES_CHANGED, Actor.watch("w"), RecentWords.readFields(emptyMap(),
                mapOf("health.steps_today" to 6420, "health.sleep_total_min" to 388, "health.sleep_score" to 54, "watch.battery" to 83))),
            "Health: +1,240 steps, new night 6 h 28 (score 54)" to ev(EventKind.WATCH_HEALTH_READ_DONE, Actor.app("Health"), mapOf(
                EventText.STEPS_TODAY to EventField(6420L), EventText.STEPS_ADDED to EventField(1240L), EventText.NIGHT_DATE to EventField("2026-11-24"),
                EventText.NIGHT_MINUTES to EventField(388L), EventText.NIGHT_SCORE to EventField(54L))),
            "Light duration: Long" to ev(EventKind.WATCH_SETTING_CHANGE_DONE, ha, RecentWords.settingFields(mapOf("light_duration" to "long"))),
            "Light duration not set: the watch did not answer in time" to ev(EventKind.WATCH_SETTING_CHANGE_FAILED, ha, RecentWords.settingFields(mapOf("light_duration" to "long")), failed),
            "Notification: waiting for the watch" to ev(EventKind.WATCH_NOTIFICATION_DONE, ha, mapOf(RecentWords.DELIVERED to EventField("AT_NEXT_CONNECTION"))),
            "Find watch: done" to ev(EventKind.WATCH_COMMAND_DONE, ha, mapOf(EventText.WHAT to EventField("find watch"))),
            "Server not reachable" to ev(EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("trmnl", "TRMNL", null), mapOf(EventText.MESSAGE to EventField("Server not reachable"))),
        )
        for ((text, e) in cases) assertEquals(text, EventText.line(e))
    }

    @Test fun aReasonIsKeptForTheSecondLine() {
        val req = Events.request(EventKind.WATCH_SETTING_CHANGE_REQUESTED, Actor.plugin("home_assistant", "Home Assistant", null),
            RecentWords.settingFields(mapOf("light_duration" to "long")), watch = "A", reason = "User went outside")!!
        val done = Events.result(req, io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.OK), req.fields)!!
        assertEquals("Light duration: Long", EventText.line(done))
        assertEquals("User went outside", done.reason)
    }

}
