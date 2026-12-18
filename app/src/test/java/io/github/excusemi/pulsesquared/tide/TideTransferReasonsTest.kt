package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.R
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.avmedia.gshockapi.io.H5600Channel
import org.avmedia.gshockapi.io.TideTransfer
import org.avmedia.gshockapi.io.WorkoutLink
import org.avmedia.gshockapi.io.WorkoutMsg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Each failure of the library's real tide transfer (a scripted watch) maps to its own text, never the generic one: a
 * reworded library reason would show here, not as an English reason on the Tide page.
 */
class TideTransferReasonsTest {
    private val record = ByteArray(163) { (it * 7).toByte() }

    /** A scripted watch: [state] at the start (0 = go on), the piece [size] it announces, its end answer. */
    private class Watch(
        private val inbox: Channel<WorkoutMsg>,
        private val answerStart: Boolean = true,
        private val state: Int = 0,
        private val size: Int = 0xA0,
        private val pieceOk: Boolean = true,
        private val endAnswer: Int? = 0x09,
    ) : WorkoutLink {
        private var sent = 0
        private fun reply(vararg b: Int) = inbox.trySend(WorkoutMsg(H5600Channel.CONVOY, ByteArray(b.size) { b[it].toByte() }))

        override fun drsp(data: ByteArray) {
            if (data[0].toInt() == 0 && answerStart) {
                reply(0, state, if (state == 0) 0 else 1)
                if (state == 0) reply(2, size and 0xFF, size shr 8)
            }
        }

        override fun bulk(data: ByteArray) {
            sent += data.size - 1
            if (sent >= 163 && endAnswer != null) inbox.trySend(WorkoutMsg(H5600Channel.DRSP, byteArrayOf(endAnswer.toByte(), 0x23)))
        }

        override suspend fun bulkConfirmed(data: ByteArray): Boolean {
            if (!pieceOk) return false
            bulk(data)
            return true
        }
    }

    private fun reason(make: (Channel<WorkoutMsg>) -> Watch): String {
        val inbox = Channel<WorkoutMsg>(Channel.UNLIMITED)
        var error: String? = null
        runTest { error = TideTransfer(make(inbox), inbox).run(record).error }
        return assertNotNull_(error)
    }

    private fun assertNotNull_(s: String?): String { assertNotNull("the transfer failed", s); return s!! }

    @Test fun everyFailureOfTheRealTransferHasItsOwnText() {
        val found = mapOf(
            R.string.tide_fail_no_start to reason { Watch(it, answerStart = false) },
            R.string.tide_fail_refused to reason { Watch(it, state = 1) },
            R.string.tide_fail_piece_size to reason { Watch(it, size = 2) },
            R.string.tide_fail_piece to reason { Watch(it, pieceOk = false) },
            R.string.tide_fail_no_end to reason { Watch(it, endAnswer = null) },
            R.string.tide_fail_aborted to reason { Watch(it, endAnswer = 0x03) },
        )
        for ((text, r) in found) assertEquals(r, text, TideTransferReasons.text(r))
    }
}
