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
}
