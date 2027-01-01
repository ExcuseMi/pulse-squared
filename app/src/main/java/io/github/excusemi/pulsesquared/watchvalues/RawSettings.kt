package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.ui.health.H5600Session

/**
 * Casio setting request codes read raw (hex, not decoded), so the bytes can be matched against what is
 * changed on the watch. Adding a code is adding it to [CODES]: its variable `watch.raw.0xNN` and its
 * attribute on the "Watch settings (raw)" sensor follow from the table.
 */
object RawSettings {
    val CODES: List<Int> = listOf(
        0x51, 0x52, 0x41, 0x50, 0x82, 0x4F, 0x4A, 0x38, 0x59,
        0x55, 0x57, 0x40, 0x2A, 0x2E, 0x45, 0x43, 0x13, 0x42, 0x3D, 0x53, 0x18,
    )

    /**
     * What a read of [code] sends: 0x2E is read as `2E 02` (its tide setting), the rest as the library asks them. The codes
     * read only with an option byte that is not known (0x44, 0x4E, 0x54, 0x58) are not in [CODES]: the library refuses them bare.
     */
    fun requestFor(code: Int): ByteArray = if (code == 0x2E) byteArrayOf(0x2E, 0x02) else org.avmedia.gshockapi.io.LinkRawSettings.requestFor(code)

    /** The codes the decoded features (face, health settings) read, whatever the raw switch says. */
    val DECODED_CODES: List<Int> = listOf(0x51, 0x41, 0x4F, 0x13, 0x43, 0x45, 0x50, 0x42, 0x3D, 0x53, 0x18)

    /** What a sync may read: the whole table only while the raw switch is on. */
    fun codesFor(rawOn: Boolean): List<Int> = if (rawOn) CODES else DECODED_CODES

    /**
     * Whether the plugins' [wanted] value keys (null = every key) ask for a raw code beyond the decoded ones: then the
     * whole table is read (a decoding aid, it costs link time on each read).
     */
    fun wantsAll(wanted: Set<String>?): Boolean =
        wanted == null || CODES.any { it !in DECODED_CODES && variable(it) in wanted }

    fun name(code: Int): String = "0x%02X".format(code)

    fun variable(code: Int): String = "watch.raw.${name(code)}"

    /** Never read while a LifeLog transfer runs: both use the same link. */
    val shared = RawSettingsReader(
        busy = { io.github.excusemi.pulsesquared.data.repository.Watches.actingTransfer() || H5600Session.busy(io.github.excusemi.pulsesquared.watch.CurrentWatch.key()) },
        watch = { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() },
    )
}

/**
 * Reads [RawSettings.CODES] one after the other, each at most once per [intervalMs]. A read without an answer is
 * asked again at the next call and keeps the value of before meanwhile; only the second in a row counts as read
 * (so a code the watch ignores is not retried on every sync) and leaves the value unknown. A failure never
 * stops the others. One call reads for at most [BUDGET_MS], which is under the 5 s a variable gets
 * ([VariableRegistry.resolve]): a read gets what is left of it, and one cut short by that never counts. The next
 * call carries on with the codes still due. The times are those of the watch's idle link (390 ms, latency 2: a read
 * takes 0.8 s, one in six over 1.5 s); on the short interval a read takes 0.2 s.
 * A code the watch does not have (`FF 81`, [RawRequester.NotSupported]) is not asked of that watch again.
 */
class RawSettingsReader(
    private val clock: () -> Long = System::currentTimeMillis,
    private val busy: () -> Boolean = { false },
    private val intervalMs: Long = 30 * 60 * 1000L,
    /** The connected watch's key: the values and read times are that watch's; another watch starts empty. */
    private val watch: () -> String = { "" },
) {
    private val attempted = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val unsupported = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    /** Codes whose last read got no answer in its full time: the next one without an answer counts as read. */
    private val late = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    private val hex = LinkedHashMap<String, String>()
    private var lastRead: Long? = null
    private var readFor: String = ""

    /** Another watch is connected: nothing of the last one is kept or shown. */
    private fun sameWatch() {
        val now = watch()
        synchronized(hex) {
            if (now == readFor) return
            readFor = now
            attempted.clear()
            late.clear()
            unsupported.clear()
            hex.clear()
            lastRead = null
        }
    }

    suspend fun refresh(raw: RawRequester, codes: List<Int> = RawSettings.CODES) {
        sameWatch()
        val forWatch = synchronized(hex) { readFor }
        val start = clock()
        for (code in codes) {
            val left = BUDGET_MS - (clock() - start)
            if (busy() || left < MIN_REPLY_MS) return
            if (code in unsupported) continue
            val last = attempted[code]
            if (last != null && clock() - last < intervalMs) continue
            attempted[code] = clock()
            val timeout = minOf(REPLY_TIMEOUT_MS, left)
            // No answer: asked again at the next call, the value of before stays. The second time in a row (each with
            // its full time) it counts as read and the value is unknown.
            fun missed() {
                if (timeout < REPLY_TIMEOUT_MS) attempted.remove(code)
                else if (late.add(code)) attempted.remove(code)
                else synchronized(hex) { hex.remove(RawSettings.name(code)) }
            }
            try {
                val value = raw.request(code, timeout).firstNotNullOfOrNull { WatchDecoders.rawAnswer(it, code) }
                synchronized(hex) {
                    // Another watch came while the request waited: its answer is the old watch's, not kept.
                    if (watch() != forWatch) return
                    if (value != null) {
                        hex[RawSettings.name(code)] = value
                        lastRead = clock()
                        late.remove(code)
                    }
                }
                if (value == null) missed()
            } catch (e: kotlinx.coroutines.CancellationException) {
                attempted.remove(code)
                throw e
            } catch (e: RawRequester.NotSupported) {
                unsupported += code
                synchronized(hex) { hex.remove(RawSettings.name(code)) }
            } catch (t: Throwable) {
                missed()
            }
        }
    }

    /** After a write: the next refresh reads [code] again instead of waiting for the interval. */
    fun forget(code: Int) {
        synchronized(hex) {
            attempted.remove(code)
            late.remove(code)
            hex.remove(RawSettings.name(code))
        }
    }

    /** Code name ("0x41") to hex ("41 01 02"), for the codes that were read. */
    fun values(): Map<String, String> { sameWatch(); return synchronized(hex) { LinkedHashMap(hex) } }

    /** Time of the last successful read of any code, epoch millis; null when none. */
    fun lastReadMillis(): Long? { sameWatch(); return synchronized(hex) { lastRead } }

    internal companion object {
        /** Under the 5 s of one variable, so a call is never cut off by it. */
        const val BUDGET_MS = 4_700L
        /** On the watch's idle link 10 of 430 reads took over 2 s and 3 over 3 s (field 0.1.520); it was 1.5 s, which 17 % passed. */
        const val REPLY_TIMEOUT_MS = 3_000L
        /** With less than this left of the budget no read is started. */
        const val MIN_REPLY_MS = 800L
    }
}
