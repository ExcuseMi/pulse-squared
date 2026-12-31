package io.github.excusemi.pulsesquared.testutil

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.casio.CasioConstants
import org.avmedia.gshockapi.casio.WatchChannel
import org.avmedia.gshockapi.link.LinkGatt
import org.avmedia.gshockapi.link.WatchLink
import org.avmedia.gshockapi.link.WatchLinks

/**
 * A watch on a link of its own in the library's registry, as the app's connection makes it: its GATT is fake. It
 * answers a settings read (`13`, `3D 30`) with the frame it holds for that code and keeps each settings frame written
 * to it. Every write is logged ("13", "13 01 02 ..."), so two runs can be compared write for write.
 */
class FakeWatch(val address: String, val name: String, frames: Map<Int, ByteArray> = H5600_FRAMES) : LinkGatt {
    val frames = ConcurrentHashMap(frames.mapValues { it.value.copyOf() })
    val writes = CopyOnWriteArrayList<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var link: WatchLink

    /** Told of each write as it comes. */
    @Volatile var onWrite: (ByteArray) -> Unit = {}

    override suspend fun write(channel: WatchChannel, frame: ByteArray): Boolean {
        writes += hex(frame)
        onWrite(frame)
        val code = frame[0].toInt() and 0xFF
        val held = frames[code]
        if (held != null && frame.size >= held.size) {
            // A settings write: the watch keeps it (0x3D answers with its read command, as the watch does).
            frames[code] = if (code == 0x3D) frame.copyOf().also { it[1] = 0x30 } else frame.copyOf()
        } else if (held != null) {
            scope.launch {
                delay(3)
                deliver(held)
            }
        }
        return true
    }

    override fun notifiable(): List<UUID> = List(3) { UUID(0L, it.toLong()) }

    override suspend fun subscribe(characteristic: UUID): Boolean = true

    /** [bytes] from this watch: to its link's frame sequencer and its dispatcher, as its manager hands them over. */
    fun deliver(bytes: ByteArray) {
        link.onNotification(CasioConstants.CASIO_ALL_FEATURES_CHARACTERISTIC_UUID, bytes)
        link.dispatcher.onReceived("0x" + hex(bytes))
    }

    /** Opens this watch's link in [links] and names it, as the connection does; returns once the link is ready. [setupOver]: false to run its setup in the test. */
    suspend fun connect(links: WatchLinks, setupOver: Boolean = true): WatchLink {
        link = links.open(address.uppercase(), this)
        check(link.onGattReady().await().ok) { "the link of $address is not ready" }
        link.watchInfo.setNameAndModel(name)
        link.watchInfo.setAddress(address.uppercase())
        if (setupOver) link.connection.setup.onWatchSetupDone() // as on a link whose setup ran: texts wait for it
        return link
    }

    fun settingWrites(): List<String> = writes.filter { it.split(" ").size > 2 }

    companion object {
        fun hex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

        /** A GBX-H5600's light and sound (0x13), notification (0x3D) and face (0x51) frames. */
        val H5600_FRAMES: Map<Int, ByteArray> = mapOf(
            0x13 to byteArrayOf(0x13, 0x01, 0x02, 0, 1, 0, 0, 0, 0, 0, 3, 0, 0b0010_0100, 22, 30, 6, 15, 0),
            0x51 to byteArrayOf(0x51, 2, 0, 10, 12, 19, 0x77),
            0x3D to byteArrayOf(0x3D, 0x30, 0x01, 0xA5.toByte(), 0, 0, 0, 0b100, 0, 0, 0, 0, 0, 0, 0x5A, 0, 0, 1),
        )

        /** A registry of links, as the library's connection keeps them. */
        fun links(): WatchLinks = WatchLinks(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}
