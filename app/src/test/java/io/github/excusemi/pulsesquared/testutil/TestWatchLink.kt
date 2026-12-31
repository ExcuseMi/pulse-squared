package io.github.excusemi.pulsesquared.testutil

import io.github.excusemi.pulsesquared.data.repository.Watches
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.casio.WatchChannel
import org.avmedia.gshockapi.link.LinkGatt
import org.avmedia.gshockapi.link.WatchLink

/**
 * One watch on a link of its own, as the app connects every watch (one at a time too): the app's calls that name no
 * watch reach it ([Watches.only]). A test hands its settings reads and writes a fake through `link.rawSettings.link`
 * and answers with `link.rawSettings.offer`.
 */
object TestWatchLink {
    @Volatile private var current: WatchLink? = null

    /** The watch's link (made at the first [install]). */
    val link: WatchLink get() = current ?: install()

    fun install(address: String = "AA:00:00:00:00:01", name: String? = null): WatchLink {
        val links = FakeWatch.links()
        val gatt = object : LinkGatt {
            override suspend fun write(channel: WatchChannel, frame: ByteArray): Boolean = true
        }
        val link = links.open(address.uppercase(), gatt)
        runBlocking { link.onGattReady().await() }
        name?.let(link.watchInfo::setNameAndModel)
        link.watchInfo.setAddress(address.uppercase())
        link.connection.setup.onWatchSetupDone() // as on a link whose setup ran: texts wait for it
        Watches.install(GShockAPI(mockk(relaxed = true), links))
        current = link
        return link
    }

    fun release() {
        current = null
        Watches.reset()
    }
}
