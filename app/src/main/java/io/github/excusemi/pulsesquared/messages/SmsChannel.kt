package io.github.excusemi.pulsesquared.messages

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** How SMS leave the phone; tests give a fake. */
interface SmsPort {
    /** The SEND_SMS permission is given. */
    fun granted(): Boolean

    /** The text in the parts one SMS each holds. */
    fun divide(text: String): List<String>

    /** Sends [parts] to [number] as one (multipart) SMS; each part's result code (Activity.RESULT_OK when sent), null: no answer in time. */
    suspend fun send(number: String, parts: List<String>): List<Int?>
}

/** SMS from this phone (Android's SmsManager): long texts as multipart, each part's sent result read back. */
class SmsChannel(override val label: String, private val port: SmsPort) : MessageChannel {
    override val id = ChannelKind.SMS.id
    override val logLabel = "SMS"
    override val kind = ChannelKind.SMS
    override val ready: Boolean get() = port.granted()
    override val setup: ChannelSetup = ChannelSetup.Messages

    override suspend fun send(message: OutMessage): SendResult {
        if (!port.granted()) return SendResult.Failed(SendFailure.PERMISSION, "sending SMS is not allowed")
        if (message.text.isBlank()) return SendResult.Failed(SendFailure.SETUP, "no text")
        val parts = port.divide(message.text).ifEmpty { listOf(message.text) }
        // All go out at once, in order: one number without an answer holds up no other, and the wait is one wait.
        return all(coroutineScope {
            message.to.map { to -> async(start = CoroutineStart.UNDISPATCHED) { result(port.send(Phone.clean(to), parts), parts.size) } }.awaitAll()
        })
    }

    companion object {
        /** The numbers' results as one: a failure, else one not known, else sent; with how many it was when there are several. */
        fun all(results: List<SendResult>): SendResult {
            val r = HttpResults.all(results)
            if (results.size < 2) return r
            val detail = { n: Int, d: String -> "$n of ${results.size} numbers" + (if (d.isBlank()) "" else ": $d") }
            return when (r) {
                SendResult.Sent -> r
                is SendResult.Unknown -> r.copy(detail = detail(results.count { it is SendResult.Unknown }, r.detail))
                is SendResult.Failed -> r.copy(detail = detail(results.count { it is SendResult.Failed }, r.detail))
            }
        }

        /** The parts' result codes as one result: the first part that failed says why; one without an answer (null) is not known. */
        fun result(codes: List<Int?>, parts: Int): SendResult {
            val answered = codes.count { it != null }
            return when (val bad = codes.firstOrNull { it != null && it != Activity.RESULT_OK }) {
                null -> if (answered == parts) SendResult.Sent
                    else SendResult.Unknown("no answer from the phone in time" + if (parts > 1) ", $answered of $parts parts sent" else "")
                SmsManager.RESULT_ERROR_RADIO_OFF, SmsManager.RESULT_RADIO_NOT_AVAILABLE -> SendResult.Failed(SendFailure.NO_NETWORK, "radio off")
                SmsManager.RESULT_ERROR_NO_SERVICE -> SendResult.Failed(SendFailure.NO_NETWORK, "no mobile service")
                SmsManager.RESULT_NETWORK_ERROR -> SendResult.Failed(SendFailure.NO_NETWORK, "mobile network error")
                SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> SendResult.Failed(SendFailure.SERVER, "too many SMS at once")
                SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED, SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED ->
                    SendResult.Failed(SendFailure.ADDRESS, "short number not allowed")
                else -> SendResult.Failed(SendFailure.SERVER, "SMS error $bad")
            }
        }
    }
}

/** [SmsPort] on SmsManager: a sent PendingIntent per part, read by a receiver of this app only, [waitMs] at most. */
class AndroidSmsPort(context: Context, private val waitMs: Long = 60_000) : SmsPort {
    private val c = context.applicationContext

    override fun granted(): Boolean = c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun manager(): SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) c.getSystemService(SmsManager::class.java) else SmsManager.getDefault()

    override fun divide(text: String): List<String> = manager().divideMessage(text)?.toList().orEmpty()

    override suspend fun send(number: String, parts: List<String>): List<Int?> {
        val action = "${c.packageName}.SMS_SENT.${UUID.randomUUID()}"
        val codes = arrayOfNulls<Int>(parts.size)
        val done = CompletableDeferred<Unit>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val i = intent.getIntExtra(PART, -1)
                if (i in codes.indices) codes[i] = resultCode
                if (codes.all { it != null }) done.complete(Unit)
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(c, receiver, IntentFilter(action), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val sent = parts.indices.map { i ->
                PendingIntent.getBroadcast(c, i, Intent(action).setPackage(c.packageName).putExtra(PART, i), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            }
            if (parts.size == 1) manager().sendTextMessage(number, null, parts[0], sent[0], null)
            else manager().sendMultipartTextMessage(number, null, ArrayList(parts), ArrayList(sent), null)
            withTimeoutOrNull(waitMs) { done.await() }
        } finally {
            runCatching { c.unregisterReceiver(receiver) }
        }
        return codes.toList()
    }

    private companion object {
        const val PART = "part"
    }
}
