package io.github.excusemi.pulsesquared.plugin.homeassistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Home Assistant refuses a lower id than the last one (id_reuse): frames must leave in strictly rising id order. */
class HaSocketIdOrderTest {
    /** Records frames in the order they reach the socket; a short pause widens the window between id and send. */
    private class RecordingSocket : WebSocket {
        val frames = ArrayList<String>()
        override fun send(text: String): Boolean {
            Thread.yield()
            synchronized(frames) { frames += text }
            return true
        }
        override fun send(bytes: ByteString) = false
        override fun request(): Request = Request.Builder().url("http://ha.test.invalid/api/websocket").build()
        override fun queueSize() = 0L
        override fun close(code: Int, reason: String?) = true
        override fun cancel() {}
    }

    private val listener = object : HaChannel.Listener {
        override fun onReady() {}
        override fun onLost(reason: String, authRefused: Boolean) {}
    }

    private fun ids(ws: RecordingSocket) = synchronized(ws.frames) { ws.frames.map { (JsonReader.obj(it)!!["id"] as Number).toInt() } }

    @Test
    fun concurrentSendersKeepIdOrder() {
        val ws = RecordingSocket()
        val socket = HaSocket(BrokerConfig(haUrl = "http://ha.test.invalid", haToken = "made-up-token"), listener)
        socket.attachForTest(ws)
        val threads = 8
        val perThread = 500
        val pool = Executors.newFixedThreadPool(threads)
        val go = CountDownLatch(1)
        repeat(threads) { t ->
            pool.execute {
                go.await()
                repeat(perThread) { i ->
                    when ((t + i) % 3) {
                        0 -> socket.send(mapOf("type" to "ping"))
                        1 -> socket.subscribe(mapOf("type" to "subscribe_events")) {}
                        else -> runBlocking { withTimeoutOrNull(1) { socket.call(mapOf("type" to "get_states")) } }
                    }
                }
            }
        }
        go.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        val sent = ids(ws)
        assertEquals(threads * perThread, sent.size)
        sent.zipWithNext().forEach { (a, b) -> assertTrue("id $b went out after $a", b > a) }
    }

    @Test
    fun callDoesNotHoldTheLockWhileWaiting() = runBlocking {
        val ws = RecordingSocket()
        val socket = HaSocket(BrokerConfig(haUrl = "http://ha.test.invalid", haToken = "made-up-token"), listener)
        socket.attachForTest(ws)
        // A call that is never answered waits; other senders still get through meanwhile.
        val waiting = async(Dispatchers.Default) { socket.call(mapOf("type" to "get_states")) }
        val others = (1..20).map { async(Dispatchers.Default) { socket.send(mapOf("type" to "ping")) } }
        assertTrue(withTimeoutOrNull(5_000) { others.awaitAll() }!!.all { it })
        waiting.cancel()
        assertEquals(21, ids(ws).size)
    }
}
