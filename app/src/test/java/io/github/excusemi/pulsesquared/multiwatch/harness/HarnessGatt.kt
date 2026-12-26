package io.github.excusemi.pulsesquared.multiwatch.harness

import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.casio.WatchChannel
import org.avmedia.gshockapi.link.LinkGatt
import org.avmedia.gshockapi.link.WatchLink

/**
 * The GATT of one fake watch in the app's tests, opened on the keyed links of [org.avmedia.gshockapi.MockWatches]:
 * records every frame written ("w 1D 00"), answers the requests it has an answer for, as its watch would, and drops on
 * cue: [drop] now, [dropAtWrite] (mid-write: the n-th write fails and the link is lost), [dropMidTransfer] (the next
 * write while a long transfer runs on this link).
 */
class HarnessGatt(
    val address: String,
    private val scope: CoroutineScope,
    @Volatile var answers: Map<String, String> = ANSWERS,
) : LinkGatt {
    companion object {
        /** The mock's DST and world city answers, and a watch condition (battery and temperature). */
        val ANSWERS: Map<String, String> = org.avmedia.gshockapi.MockWatches.DEFAULT_ANSWERS + mapOf(
            "28" to "0x28 13 19 00 00 00 00 00 00 00",
        )

        /** The same from an H5600: full is 7 on its own battery scale. */
        val H5600_ANSWERS: Map<String, String> = ANSWERS + ("28" to "0x28 07 19 00 00 00 00 00 00 00")
    }

    @Volatile internal var link: WatchLink? = null

    /** Every frame that went out on this watch's link. */
    val writes = CopyOnWriteArrayList<String>()

    /** The watch is away: every write fails. */
    @Volatile var down = false

    /** Answers a read it has no answer for with its code and zeros (it ends at once). */
    @Volatile var echoReads = true

    /** While set, each write waits for it on the air. */
    @Volatile var hold: CompletableDeferred<Unit>? = null

    /** Told of each write as it starts, with its frame ("w 1D 00"). */
    @Volatile var onWrite: (String) -> Unit = {}

    /** The n-th write from now (1 = the next) fails and the link drops while it is on the air. */
    @Volatile var dropAtWrite: Int? = null

    /** The next write while a transfer runs on this link drops it. */
    @Volatile var dropMidTransfer = false

    /** Told when this GATT drops by itself (mid-write, mid-transfer): the harness ends the link as the library would. */
    @Volatile var onDropped: (String) -> Unit = {}

    override suspend fun write(channel: WatchChannel, frame: ByteArray): Boolean {
        if (down) return false
        val label = "w " + frame.joinToString(" ") { "%02X".format(it) }
        onWrite(label)
        dropAtWrite?.let { n ->
            if (n <= 1) {
                dropAtWrite = null
                down = true
                onDropped("mid-write")
                return false
            }
            dropAtWrite = n - 1
        }
        if (dropMidTransfer && link?.transfers?.busy == true) {
            dropMidTransfer = false
            down = true
            onDropped("mid-transfer")
            return false
        }
        writes += label
        hold?.await()
        // A GMW-B5000's watch status transfer: its 171-byte answer on 0024 (3 of 5 bars).
        if (channel == WatchChannel.DATA_REQUEST && frame.contentEquals(org.avmedia.gshockapi.io.GmwFrames.STATUS_START)) {
            val status = ByteArray(org.avmedia.gshockapi.io.GmwFrames.STATUS_LENGTH).also { it[7] = 0x12 }
            scope.launch {
                delay(2)
                if (!down) link?.dispatcher?.onReceived("0x" + status.joinToString(" ") { "%02X".format(it) }, source = org.avmedia.gshockapi.casio.CasioConstants.CASIO_CONVOY_CHARACTERISTIC_UUID)
            }
            return !down
        }
        val hex = frame.joinToString("") { "%02X".format(it) }
        val reply = answers.keys.filter { hex.startsWith(it.uppercase()) }.maxByOrNull { it.length }?.let { answers.getValue(it) }
            // A read the fake has no answer for: its request and zeros, so it ends at once (decoded or failed), never hangs.
            ?: if (echoReads && channel == WatchChannel.READ_REQUEST && frame.isNotEmpty())
                "0x" + frame.joinToString(" ") { "%02X".format(it) } + " 00".repeat((16 - frame.size).coerceAtLeast(1)) else null
        reply?.let { reply ->
            scope.launch {
                delay(2)
                deliver(reply)
            }
        }
        return !down
    }

    override fun notifiable(): List<UUID> = emptyList()

    override suspend fun subscribe(characteristic: UUID): Boolean = !down

    /** [hex] from this watch ("0x1D 00 ..."): to its link's frame sequencer and its dispatcher. */
    fun deliver(hex: String) {
        val l = link ?: return
        if (down) return
        l.onNotification(
            org.avmedia.gshockapi.casio.CasioConstants.CASIO_ALL_FEATURES_CHARACTERISTIC_UUID,
            hex.trim().split(' ').filter { it.isNotBlank() }.mapNotNull { it.removePrefix("0x").toIntOrNull(16)?.toByte() }.toByteArray(),
        )
        l.dispatcher.onReceived(hex)
    }
}
