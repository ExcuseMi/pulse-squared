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
        val r = AppSteps.forwardRecords("k1", ctx, "s1", listOf("w1", "w2", "w1"), now)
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
        val r = AppSteps.forwardRecords("k1", ctx, "s1", emptyList(), now).single()
        assertEquals(WatchMessageRecord.MIRROR_LATER, r.outcome)
        assertEquals(Routine.ALL, r.watch)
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
