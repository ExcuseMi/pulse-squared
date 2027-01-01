package io.github.excusemi.pulsesquared.notifications

import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Before: a text the link dropped was "sent" in the App log and nothing else. */
class PhoneNotificationDeliveryTest {
    @Test fun aDeliveredTextAddsNoLine() = assertNull(PhoneNotificationDelivery.line("Signal", Outcome.SENT))

    @Test fun everyOtherEndIsOneLineWithTheAppAndWhy() {
        assertEquals("Phone notification from Signal: not delivered (the write to the watch failed)", PhoneNotificationDelivery.line("Signal", Outcome.WRITE_FAILED))
        for (o in Outcome.entries.filter { it != Outcome.SENT } + null) {
            assertTrue("$o", PhoneNotificationDelivery.line("Signal", o)!!.startsWith("Phone notification from Signal: not delivered ("))
        }
    }

    /** Queuing ran in a coroutine of its own per notification: two that came together could reach the watch swapped. */
    @Test fun textsAreQueuedInTheOrderTheyCameBeforeAnyoneWaits() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val queued = ArrayList<Int>() // only this thread writes it: the queuing runs in the caller
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val results = (1..50).map { n ->
            PhoneNotificationDelivery.queueNow(scope) { queued += n; gate.await(); n }
                .also { org.junit.Assert.assertEquals("queued before the call returns", n, queued.size) }
        }
        org.junit.Assert.assertEquals((1..50).toList(), queued)
        gate.complete(Unit)
        org.junit.Assert.assertEquals((1..50).toList(), kotlinx.coroutines.runBlocking { results.map { it.await() } })
        // An error while queuing is the result's, not the caller's.
        val failed = PhoneNotificationDelivery.queueNow<Int>(scope) { error("no link") }
        org.junit.Assert.assertTrue(kotlinx.coroutines.runBlocking { runCatching { failed.await() } }.isFailure)
    }

    @Test fun theHandlerQueuesBeforeItLaunchesTheWait() {
        val handler = java.io.File("src/main/java/io/github/excusemi/pulsesquared/MainEventHandler.kt").readText()
            .substringAfter("private fun handleAppNotification()").substringBefore("private fun handleWaitForConnection()")
        val queue = handler.indexOf("PhoneNotificationDelivery.queueNow(scope)")
        val launch = handler.indexOf("scope.launch(")
        org.junit.Assert.assertTrue(handler, queue in 0 until launch)
        org.junit.Assert.assertFalse("nothing is sent inside the launch", "sendAppNotification" in handler.substring(launch))
    }

    private val call = org.avmedia.gshockapi.AppNotification(PhoneNotificationType.RINGING, "20261201T090000", "Phone", "Sam Example", "Incoming call", key = "k")

    /** The rows [PhoneNotificationDelivery.say] writes, oldest first. */
    private fun rows(block: suspend () -> Unit): List<String> {
        io.github.excusemi.pulsesquared.events.Events.install(null, java.util.concurrent.Executor { it.run() })
        io.github.excusemi.pulsesquared.events.Events.clear()
        try {
            kotlinx.coroutines.runBlocking { block() }
            return io.github.excusemi.pulsesquared.ui.recent.RecentText.rows(io.github.excusemi.pulsesquared.events.Events.events.value).mapNotNull { io.github.excusemi.pulsesquared.log.EventText.line(it) }.reversed()
        } finally {
            io.github.excusemi.pulsesquared.events.Events.clear()
        }
    }

    /** One routine's sends to [outcomes] watches, told to [PhoneNotificationDelivery.say] with a wait of 100 ms; [logged]: the lines beside the rows. */
    private val logged = java.util.concurrent.CopyOnWriteArrayList<String>()
    private fun said(over: Boolean, vararg sends: Pair<Long, Outcome>) = rows {
        kotlinx.coroutines.coroutineScope {
            val end = kotlinx.coroutines.CompletableDeferred<PhoneNotificationDelivery.End>()
            val row = PhoneNotificationDelivery.say("Phone", false, listOf(end), waitMs = 100)
            val out = sends.map { (ms, o) -> "AA" to PhoneNotificationDelivery.queueNow(this) { kotlinx.coroutines.delay(ms); o } }
            PhoneNotificationDelivery.ended(call, out, end, over = { over }) { line, _ -> logged += line }
            row.join()
        }
    }

    /** "Sent to the watch" stood there at once, also for a call that waited 12 s or never went out. */
    @Test fun theRowSaysSentOnlyOnceItIs() {
        val sent = "Notification from Phone sent to the watch"
        val waits = "Notification from Phone waits for the watch"
        assertEquals(listOf(sent), said(false, 0L to Outcome.SENT))
        assertEquals(listOf(waits, sent), said(false, 400L to Outcome.SENT))
        assertEquals("one watch has it", listOf(sent), said(false, 0L to Outcome.SENT, 400L to Outcome.EMPTY))
        assertEquals(emptyList<String>(), logged.filter { "AA" in it || "Sam" in it })
    }

    @Test fun aCallThatWasOverIsSaidSoAndNotAsSent() {
        assertEquals(listOf("Notification from Phone waits for the watch", "Notification from Phone skipped (the call was over)"), said(true, 400L to Outcome.EMPTY))
        assertEquals("its row says it, no second line", emptyList<String>(), logged.toList())
        assertEquals("a failed write is no ended call", listOf("Notification from Phone skipped (it did not reach the watch)"), said(true, 0L to Outcome.WRITE_FAILED))
        assertEquals(listOf("Phone notification from Phone: not delivered (the write to the watch failed)"), logged.toList())
        logged.clear()
        assertEquals("paused, or replaced", listOf("Notification from Phone skipped (it did not reach the watch)"), said(false, 0L to Outcome.EMPTY))
    }

    @Test fun theNewReasonsAreInEveryLanguage() {
        for (d in listOf("values", "values-nl", "values-de")) {
            val xml = java.io.File("src/main/res/$d/strings_recent.xml").readText()
            for (k in listOf("recent_skip_call_over", "recent_skip_not_reached")) assertTrue("$d $k", "name=\"$k\"" in xml)
        }
    }

    @Test fun aSharedLogNamesNoAppInAnyOfTheRows() {
        for (end in listOf("sent to the watch", "waits for the watch", "updated on the watch without a buzz", "skipped (the call was over)")) {
            val line = io.github.excusemi.pulsesquared.log.UploadRedaction.text("Notification from Signal $end")
            assertTrue(line, "Signal" !in line && end in line)
        }
    }
}
