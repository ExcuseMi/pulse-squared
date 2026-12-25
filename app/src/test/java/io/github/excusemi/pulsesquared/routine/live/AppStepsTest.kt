package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Occurrence
import io.github.excusemi.pulsesquared.routine.engine.StepContext
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Test

/** A forwarded phone notification is recorded as a message of its run, so "Sent to the watch" and its why page show it. */
class AppStepsTest {
    private val now = 1_000_000L
    private val ctx = StepContext(
        Routine("rabcdefghij", on = true, trigger = Call(B.NOTIFICATION)), "nabcdefgh",
        Occurrence("rabcdefghij", Routine.ALL, B.NOTIFICATION, "0|com.example.chat|7|null|1", now, 0, now, null),
        TriggerDef(B.NOTIFICATION, "Notification", "When {apps} posts", Group.PHONE_NOTIFICATIONS, Shape.MIRROR), Routine.ALL,
        mapOf("app" to "Chat", "title" to "Sam", "text" to "Hello"),
    )

    @Test fun forwardedIsRecordedPerWatch() {
        val r = AppSteps.forwardRecords("k1", ctx, "s1", listOf("w1", "w2", "w1"), now, PhoneMirror.Way.SENT)
        assertEquals(listOf("w1", "w2"), r.map { it.watch })
        r.forEach {
            assertEquals(WatchMessageRecord.SENT, it.outcome)
            assertEquals("Chat: Sam", it.title)
            assertEquals("Hello", it.text)
            assertEquals("nabcdefgh", it.run)
            assertEquals("rabcdefghij", it.routine)
            assertEquals("k1", it.key)
        }
    }

    @Test fun noWatchConnectedIsLeftToTheMirror() {
        val r = AppSteps.forwardRecords("k1", ctx, "s1", emptyList(), now, PhoneMirror.Way.WAITS).single()
        assertEquals(WatchMessageRecord.MIRROR_LATER, r.outcome)
        assertEquals(Routine.ALL, r.watch)
    }

    private fun n(type: NotificationType) = AppNotification(type, "20261201T090000", "Chat", "Sam", "Hello")

    /** With no watch connected nothing is sent: the step says it waits, or for a call (never sent again) that it had no watch. */
    @Test fun aForwardWithNoWatchConnectedIsNotSaidAsSent() {
        val waits = PhoneMirror.Way.of(n(NotificationType.MESSAGE), 0)
        assertEquals("waits_for_watch", AppSteps.forwardCode(waits, update = false))
        assertEquals("an update reached no watch either", "waits_for_watch", AppSteps.forwardCode(waits, update = true))
        val call = PhoneMirror.Way.of(n(NotificationType.PHONE_CALL), 0)
        assertEquals("no_watch", AppSteps.forwardCode(call, update = false))
        assertEquals(WatchMessageRecord.EXPIRED, AppSteps.forwardRecords("k1", ctx, "s1", emptyList(), now, call).single().outcome)
        for (type in listOf(NotificationType.MESSAGE, NotificationType.PHONE_CALL)) {
            assertEquals("forwarded", AppSteps.forwardCode(PhoneMirror.Way.of(n(type), 1), update = false))
        }
        assertEquals("updated", AppSteps.forwardCode(PhoneMirror.Way.SENT, update = true))
    }

    /** Two routines, one for a watch that is away: the notification was sent, whichever ran last. */
    @Test fun theFurthestWayOfTwoRoutinesCounts() {
        PhoneMirror.forwarded("two", PhoneMirror.Way.WAITS)
        PhoneMirror.forwarded("two", PhoneMirror.Way.SENT)
        PhoneMirror.forwarded("two", PhoneMirror.Way.WAITS)
        assertEquals(PhoneMirror.Way.SENT, PhoneMirror.wayOf("two"))
        PhoneMirror.removed("two")
        assertEquals(null, PhoneMirror.wayOf("two"))
    }

    /** A chat's next message has the key of the last one: that one went out, this one waits for the watch. */
    @Test fun aNewPostOfTheSameKeyStartsOver() {
        fun post(at: Long) = PhoneMirror.post("chat", PhoneMirror.Posted(n(NotificationType.MESSAGE), null, io.github.excusemi.pulsesquared.notifications.DndWay.PHONE_LET_THROUGH, at))
        post(1)
        PhoneMirror.forwarded("chat", PhoneMirror.Way.SENT)
        PhoneMirror.forwarded("chat", PhoneMirror.Way.WAITS)
        assertEquals("the same post", PhoneMirror.Way.SENT, PhoneMirror.wayOf("chat"))
        post(2)
        PhoneMirror.forwarded("chat", PhoneMirror.Way.WAITS)
        assertEquals(PhoneMirror.Way.WAITS, PhoneMirror.wayOf("chat"))
        PhoneMirror.removed("chat")
    }

    /** "Show the app name" is the step's choice: the same post goes with or without it. */
    @Test fun theStepChoosesTheAppName() {
        val plain = n(NotificationType.MESSAGE).copy(app = "Anna")
        val named = plain.copy(app = "Signal: Anna")
        val p = PhoneMirror.Posted(plain, plain, io.github.excusemi.pulsesquared.notifications.DndWay.PHONE_LET_THROUGH, 1, named)
        val pattern = io.github.excusemi.pulsesquared.notifications.BuzzPattern("normal", 1)
        assertEquals("Anna", p.routed(pattern, "w1").shown?.app)
        assertEquals("Signal: Anna", p.routed(pattern, "w1", appName = true).shown?.app)
    }

    /** What waited says sent once the next link took it, and not sent once it left the phone first. */
    @Test fun aWaitingRecordFollowsWhatHappensToIt() {
        val state = MemoryRoutineState()
        fun outcomes() = state.messages().associate { it.key to it.outcome }
        for (k in listOf("sent", "gone", "still")) AppSteps.forwardRecords(k, ctx, "s1", emptyList(), now, PhoneMirror.Way.WAITS).forEach(state::addMessage)
        AppSteps.forwardRecords("other", ctx.copy(watch = "w2"), "s1", emptyList(), now, PhoneMirror.Way.WAITS).forEach(state::addMessage)
        AppSteps.mirrorSent("sent", "w1", state)
        AppSteps.mirrorSent("other", "w1", state)
        AppSteps.mirrorGone("gone", state)
        AppSteps.mirrorGone("sent", state)
        assertEquals(mapOf("sent" to WatchMessageRecord.SENT, "gone" to WatchMessageRecord.EXPIRED, "still" to WatchMessageRecord.MIRROR_LATER,
            "other" to WatchMessageRecord.MIRROR_LATER), outcomes())
        assertEquals("the routine queue never sends them too", emptyList<WatchMessageRecord>(), state.queued(Routine.ALL, now))
    }

    // A queued message waits for the next link only when it surely did not reach the watch (held back, or the link
    // down by the end); an unconfirmed write that went out is not sent again, it is said as unconfirmed.
    @Test fun aQueuedMessageIsSentAgainOnlyWhenItSurelyDidNotReachTheWatch() {
        val all = org.avmedia.gshockapi.casio.NotificationSender.Outcome::class.java.enumConstants!!
        fun of(up: Boolean) = all.associate { it.name to AppSteps.queuedOutcome(it, up).outcome }
        assertEquals(mapOf("SENT" to WatchMessageRecord.SENT, "HELD_TOO_LONG" to WatchMessageRecord.QUEUED,
            "WRITE_FAILED" to WatchMessageRecord.FAILED, "EMPTY" to WatchMessageRecord.FAILED), of(up = true))
        assertEquals(WatchMessageRecord.QUEUED, of(up = false)["WRITE_FAILED"])
        val unconfirmed = AppSteps.queuedOutcome(org.avmedia.gshockapi.casio.NotificationSender.Outcome.WRITE_FAILED, linkUp = true).said
        assertEquals("unconfirmed on the new link (it may be on the watch); not sent again", unconfirmed)
    }
}
