package io.github.excusemi.pulsesquared.time

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** One UDP exchange with a time server: the reply bytes, or an exception (no answer in [timeoutMs], unknown host). */
fun interface SntpTransport {
    fun exchange(host: String, request: ByteArray, timeoutMs: Int): ByteArray
}

/** The real transport: one datagram to port 123 and one back. */
object UdpSntpTransport : SntpTransport {
    private const val PORT = 123

    override fun exchange(host: String, request: ByteArray, timeoutMs: Int): ByteArray =
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            socket.send(DatagramPacket(request, request.size, InetAddress.getByName(host), PORT))
            val buffer = ByteArray(SntpPacket.SIZE * 2)
            val reply = DatagramPacket(buffer, buffer.size)
            socket.receive(reply)
            buffer.copyOf(reply.length)
        }
}

/** How an SNTP query ended. */
sealed class SntpResult {
    /**
     * The server's time ([timeMs]) at the moment the answer arrived, that moment on the clock that never jumps
     * ([monotonicMs]), and the time on the network ([roundTripMs]).
     */
    data class Ok(val timeMs: Long, val monotonicMs: Long, val roundTripMs: Long) : SntpResult()

    /** Plain words for the Recent line. */
    data class Failed(val reason: String) : SntpResult()
}

/** The 48-byte SNTP packet (RFC 4330): the request and the checks on a reply. Pure. */
object SntpPacket {
    const val SIZE = 48

    /** Seconds from 1900-01-01 (NTP era 0) to 1970-01-01. */
    private const val EPOCH_OFFSET_S = 2_208_988_800L
    private const val MODE_CLIENT = 3
    private const val MODE_SERVER = 4
    private const val MODE_BROADCAST = 5
    private const val VERSION = 4
    private const val LI_ALARM = 3
    private const val ORIGINATE = 24
    private const val RECEIVE = 32
    private const val TRANSMIT = 40

    /** A client request whose transmit time is [nowMs]; the server echoes it as the originate time. */
    fun request(nowMs: Long): ByteArray {
        val p = ByteArray(SIZE)
        p[0] = ((VERSION shl 3) or MODE_CLIENT).toByte()
        writeTime(p, TRANSMIT, nowMs)
        return p
    }

    /**
     * The server's time when [reply] to [request] arrived and its round trip; sent at [sentMs] and received at
     * [receivedMs], both on the clock that never jumps (the phone's own clock plays no part, so setting it during the
     * query changes nothing). A reply that is short, not from a server, unsynchronized, a kiss-of-death, for another
     * request or without times is refused.
     */
    fun result(request: ByteArray, reply: ByteArray, sentMs: Long, receivedMs: Long): SntpResult {
        if (reply.size < SIZE) return SntpResult.Failed("the answer is too short")
        val b0 = reply[0].toInt() and 0xFF
        val mode = b0 and 0x07
        if (mode != MODE_SERVER && mode != MODE_BROADCAST) return SntpResult.Failed("the answer is not from a time server")
        if ((b0 shr 6) == LI_ALARM) return SntpResult.Failed("the server's clock is not synchronized")
        val stratum = reply[1].toInt() and 0xFF
        if (stratum !in 1..15) return SntpResult.Failed("the server refused the request")
        for (i in 0 until 8) {
            if (reply[ORIGINATE + i] != request[TRANSMIT + i]) return SntpResult.Failed("the answer is for another request")
        }
        if (isZero(reply, RECEIVE) || isZero(reply, TRANSMIT)) return SntpResult.Failed("the answer has no time")
        val serverReceive = readTime(reply, RECEIVE)
        val serverTransmit = readTime(reply, TRANSMIT)
        val roundTrip = (receivedMs - sentMs) - (serverTransmit - serverReceive)
        if (roundTrip < 0) return SntpResult.Failed("the answer's times do not add up")
        return SntpResult.Ok(timeMs = serverTransmit + roundTrip / 2, monotonicMs = receivedMs, roundTripMs = roundTrip)
    }

    private fun isZero(p: ByteArray, at: Int) = (at until at + 8).all { p[it] == 0.toByte() }

    /** Epoch millis as an NTP timestamp (seconds since 1900, 32-bit fraction) at [at]. */
    internal fun writeTime(p: ByteArray, at: Int, ms: Long) {
        val seconds = Math.floorDiv(ms, 1000L) + EPOCH_OFFSET_S
        val fraction = Math.floorMod(ms, 1000L) * 0x1_0000_0000L / 1000L
        for (i in 0 until 4) p[at + i] = (seconds shr (24 - 8 * i)).toByte()
        for (i in 0 until 4) p[at + 4 + i] = (fraction shr (24 - 8 * i)).toByte()
    }

    /** The NTP timestamp at [at] as epoch millis. */
    internal fun readTime(p: ByteArray, at: Int): Long {
        var seconds = 0L
        var fraction = 0L
        for (i in 0 until 4) seconds = (seconds shl 8) or (p[at + i].toLong() and 0xFF)
        for (i in 0 until 4) fraction = (fraction shl 8) or (p[at + 4 + i].toLong() and 0xFF)
        // Rounded to the nearest millisecond: [writeTime] truncates, so a plain division would lose 1 ms each way.
        return (seconds - EPOCH_OFFSET_S) * 1000L + (fraction * 1000L + 0x8000_0000L) / 0x1_0000_0000L
    }
}

/**
 * One SNTP query to a server: the request, the exchange (bounded by [timeoutMs]) and the checks on the reply. The
 * exchange is timed on [monotonic]; [clock] (the phone's) only marks the request so its answer is known.
 */
class SntpClient(
    private val transport: SntpTransport = UdpSntpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
    private val monotonic: () -> Long = { System.nanoTime() / 1_000_000L },
    private val timeoutMs: Int = TIMEOUT_MS,
) {
    fun query(host: String): SntpResult {
        val request = SntpPacket.request(clock())
        val sent = monotonic()
        val reply = try {
            transport.exchange(host, request, timeoutMs)
        } catch (e: java.net.SocketTimeoutException) {
            return SntpResult.Failed("no answer within ${timeoutMs / 1000} s")
        } catch (e: java.net.UnknownHostException) {
            return SntpResult.Failed("the server name is not known")
        } catch (e: Exception) {
            return SntpResult.Failed("no connection (${e.javaClass.simpleName})")
        }
        return SntpPacket.result(request, reply, sent, monotonic())
    }

    companion object {
        const val TIMEOUT_MS = 2_000
    }
}
