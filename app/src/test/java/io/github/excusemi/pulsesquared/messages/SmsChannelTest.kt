package io.github.excusemi.pulsesquared.messages

import android.app.Activity
import android.content.Context
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** SMS: a long text goes as one multipart SMS per number, each part's result read; no permission, nothing sent. */
@RunWith(RobolectricTestRunner::class)
class SmsChannelTest {
    private class FakePort(var allowed: Boolean = true, var codes: (Int) -> List<Int?> = { n -> List(n) { Activity.RESULT_OK } }) : SmsPort {
        val sent = mutableListOf<Pair<String, List<String>>>()
        override fun granted() = allowed
        override fun divide(text: String) = text.chunked(10)
        override suspend fun send(number: String, parts: List<String>): List<Int?> { sent += number to parts; return codes(parts.size) }
    }

    @Test fun aLongTextIsOneMultipartSmsPerNumber() = runBlocking {
        val port = FakePort()
        val ch = SmsChannel("SMS", port)
        val r = ch.send(OutMessage(listOf("+32 470 12 34 56", "0470/65.43.21"), "", "On my way home, about 3 km away."))
        assertEquals(SendResult.Sent, r)
        assertEquals(listOf("+32470123456", "0470654321"), port.sent.map { it.first })
        assertEquals(4, port.sent.first().second.size)
        assertEquals("On my way home, about 3 km away.", port.sent.first().second.joinToString(""))
    }

    @Test fun noPermissionSendsNothingAndAFailedPartSaysWhy() = runBlocking {
        val port = FakePort(allowed = false)
        val ch = SmsChannel("SMS", port)
        assertEquals(SendFailure.PERMISSION, (ch.send(OutMessage(listOf("0470123456"), "", "Hi")) as SendResult.Failed).failure)
        assertTrue(port.sent.isEmpty())
        port.allowed = true
        port.codes = { n -> List(n) { if (it == 1) SmsManager.RESULT_ERROR_NO_SERVICE else Activity.RESULT_OK } }
        assertEquals(SendResult.Failed(SendFailure.NO_NETWORK, "no mobile service"), ch.send(OutMessage(listOf("0470123456"), "", "a long text here")))
        port.codes = { n -> List(n) { null } }
        assertTrue("no answer: not known", ch.send(OutMessage(listOf("0470123456"), "", "Hi")) is SendResult.Unknown)
    }

    @Test fun everyPartAndEveryNumberCounts() = runBlocking {
        val ok = Activity.RESULT_OK
        val none = SmsManager.RESULT_ERROR_NO_SERVICE
        assertEquals("a failure after a part without an answer is a failure", SendResult.Failed(SendFailure.NO_NETWORK, "no mobile service"), SmsChannel.result(listOf(null, none, ok), 3))
        assertEquals(SendResult.Unknown("no answer from the phone in time, 2 of 3 parts sent"), SmsChannel.result(listOf(ok, null, ok), 3))
        val answers = ArrayDeque(listOf<List<Int?>>(listOf(ok), listOf(null), listOf(none)))
        val three = OutMessage(listOf("0470111111", "0470222222", "0470333333"), "", "Hi")
        assertEquals(SendResult.Failed(SendFailure.NO_NETWORK, "1 of 3 numbers: no mobile service"), SmsChannel("SMS", FakePort(codes = { answers.removeFirst() })).send(three))
        answers += listOf(listOf(ok), listOf(null), listOf(null))
        assertEquals(SendResult.Unknown("2 of 3 numbers: no answer from the phone in time"), SmsChannel("SMS", FakePort(codes = { answers.removeFirst() })).send(three))
    }

    /** Three numbers without an answer: one wait, not three. */
    @Test fun severalNumbersShareOneWait() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.SEND_SMS)
        // Robolectric has no divideMessage.
        val port = object : SmsPort by AndroidSmsPort(context, waitMs = 1_000) { override fun divide(text: String) = listOf(text) }
        val started = System.nanoTime()
        val r = SmsChannel("SMS", port).send(OutMessage(listOf("0470111111", "0470222222", "0470333333"), "", "Hi"))
        assertTrue(r is SendResult.Unknown)
        assertTrue(System.nanoTime() - started < 2_500_000_000L)
    }

    /** On Android's SmsManager: the parts as one multipart send, a sent intent per part, and no answer in time is not known. */
    @Test fun theAndroidPortSendsMultipartWithASentIntentPerPart() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val port = AndroidSmsPort(context, waitMs = 50)
        assertEquals(false, port.granted())
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.SEND_SMS)
        assertEquals(true, port.granted())
        val parts = listOf("part one ", "part two ", "part three")
        val codes = port.send("+32470123456", parts)
        val manager = context.getSystemService(SmsManager::class.java)
        val p = shadowOf(manager).lastSentMultipartTextMessageParams
        assertEquals("+32470123456", p.destinationAddress)
        assertEquals(parts, p.parts)
        assertEquals(3, p.sentIntents.size)
        assertEquals(listOf<Int?>(null, null, null), codes)
        assertEquals(SendResult.Unknown("no answer from the phone in time, 0 of 3 parts sent"), SmsChannel.result(codes, 3))
    }
}
