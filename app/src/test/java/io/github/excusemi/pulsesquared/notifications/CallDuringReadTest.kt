package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.testutil.FakeWatch
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.CasioConstants
import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.avmedia.gshockapi.casio.WatchChannel
import org.avmedia.gshockapi.io.WorkoutCodec
import org.avmedia.gshockapi.link.LinkGatt
import org.avmedia.gshockapi.link.WatchLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A phone call that rings while the app reads the LifeLog or the workouts, on the library's real link, down to each frame
 * the watch gets. It waited for the end of the read: 20 s and more on a real watch. Every other message still does.
 */
class CallDuringReadTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun stop() = scope.cancel()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    /** A GBX-H5600 that sends a LifeLog of [blocks] blocks, one per acknowledgement, and answers a workout read (none new). */
    private inner class Watch(private val blocks: Int = 12) : LinkGatt {
        /** Every frame on the air: its channel (R read, S settings, D data request, C convoy, N notification) and bytes. */
        val frames = CopyOnWriteArrayList<String>()
        @Volatile var onAck: (Int) -> Unit = {}
        /** Told of the workout session request, and how long its echo takes (6 to 10 s on a real one). */
        @Volatile var onSession: () -> Unit = {}
        @Volatile var echoMs = 5L
        /** Told of the read of 0x43, and how long its answer takes. */
        @Volatile var onSetup: () -> Unit = {}
        @Volatile var setupMs = 5L
        /** How long the watch takes to say its start state, and how many frames it had got by then. */
        @Volatile var stateMs = 5L
        @Volatile var framesAtState = -1
        /** How long a notification is on the air. */
        @Volatile var textMs = 3L
        private var six = 0
        private var acks = 0
        lateinit var link: WatchLink

        private val pieces: List<List<Int>> = run {
            val data = List(20 + blocks * 19) { (it * 3) and 0xFF }
            val wire = listOf(data.take(20), data.drop(20)).flatMap(::withCrc)
            wire.chunked((wire.size + blocks - 1) / blocks).also { check(it.size == blocks) }
        }

        private fun withCrc(d: List<Int>): List<Int> {
            val crc = WorkoutCodec.crc16Kermit(ByteArray(d.size) { d[it].toByte() })
            return d + listOf(crc and 0xFF, crc shr 8)
        }

        private inner class Answer(val source: UUID, val bytes: List<Int>)
        private val answers = java.util.concurrent.ConcurrentSkipListMap<Pair<Long, Int>, Answer>(compareBy({ it.first }, { it.second }))
        private val answered = java.util.concurrent.atomic.AtomicInteger()
        private val inOrder = kotlinx.coroutines.sync.Mutex()

        /** An answer [ms] from now. They arrive in the order they are due, as over the air, also on a busy machine. */
        private fun from(source: UUID, bytes: List<Int>, ms: Long = 5) {
            val at = System.nanoTime() / 1_000_000 + ms
            answers[at to answered.incrementAndGet()] = Answer(source, bytes)
            scope.launch {
                delay(ms)
                inOrder.withLock {
                    while (true) {
                        val next = answers.firstEntry()?.takeIf { it.key.first <= at } ?: break
                        answers.remove(next.key)
                        val b = ByteArray(next.value.bytes.size) { next.value.bytes[it].toByte() }
                        link.onNotification(next.value.source, b)
                        link.dispatcher.onReceived("0x" + FakeWatch.hex(b), source = next.value.source)
                    }
                }
            }
        }
        private fun convoy(vararg b: Int) = from(CasioConstants.CASIO_CONVOY_CHARACTERISTIC_UUID, b.toList())
        private fun drsp(vararg b: Int, ms: Long = 5) = from(CasioConstants.CASIO_DATA_REQUEST_CHARACTERISTIC_UUID, b.toList(), ms)
        private fun block(n: Int) {
            from(CasioConstants.CASIO_CONVOY_CHARACTERISTIC_UUID, listOf(5) + pieces[n])
            drsp(0x07, 0x2E, 0x01, 19, 0, 0, ms = 15)
        }

        override suspend fun write(channel: WatchChannel, frame: ByteArray): Boolean {
            delay(if (channel == WatchChannel.NOTIFICATION) textMs else 3)
            val f = frame.map { it.toInt() and 0xFF }
            frames += when (channel) {
                WatchChannel.READ_REQUEST -> "R "
                WatchChannel.DATA_REQUEST -> "D "
                WatchChannel.CONVOY -> "C "
                WatchChannel.NOTIFICATION -> "N "
                else -> "S "
            } + FakeWatch.hex(frame)
            when (channel) {
                WatchChannel.READ_REQUEST -> {
                    if (f[0] == 0x43) onSetup()
                    from(CasioConstants.CASIO_ALL_FEATURES_CHARACTERISTIC_UUID, if (f[0] == 0x28) CONDITION else listOf(f[0], 0x40, 0x1F) + List(17) { 0 }, if (f[0] == 0x43) setupMs else 5)
                }
                WatchChannel.DATA_REQUEST -> when {
                    f[1] == 0x2E -> when {
                        f[0] == 0 && f[2] == 0xFF -> if (six >= 2) drsp(0x00, 0x2E, 0x01, (blocks * 19) and 0xFF, (blocks * 19) shr 8, 0)
                        f[0] == 0 -> block(0)
                    }
                    f[0] == 0 && f[1] == 0x1C -> { onSession(); drsp(*f.toIntArray(), ms = echoMs) }
                    // A group header without a workout: 256 bytes, its checksum, all sent. A watch sends no sector's end (07 1D) here.
                    f[0] == 0 && f[1] == 0x1D -> {
                        from(CasioConstants.CASIO_CONVOY_CHARACTERISTIC_UUID, listOf(5) + withCrc(List(256) { 0xFF }))
                        drsp(0x09, 0x1D, 0, 0, 0, 0, 0, ms = 15)
                    }
                }
                WatchChannel.CONVOY -> when {
                    f.size == 3 -> scope.launch {
                        delay(stateMs)
                        if (framesAtState < 0) framesAtState = frames.size
                        convoy(0, 0, 0)
                    }
                    f[0] == 4 -> convoy(4, 0, 0, 0, 0, 0, 0, 0, 0, 0)
                    f[0] == 6 -> { six++; convoy(6, 0xFA, 0, 2, 0, 0, 0, 0, 0) }
                    f[0] == 7 -> {
                        val n = acks++
                        onAck(n)
                        if (n + 1 < blocks) block(n + 1) else drsp(0x04, 0x2E, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF)
                    }
                }
                else -> Unit
            }
            return true
        }

        suspend fun connect() = apply {
            link = FakeWatch.links().open("AA:00:00:00:00:01", this)
            check(link.onGattReady().await().ok)
            link.watchInfo.setNameAndModel("CASIO GBX-H5600")
            link.watchInfo.setAddress("AA:00:00:00:00:01")
            link.connection.setup.onWatchSetupDone()
            link.dispatcher.onReceived("0x" + CONDITION.joinToString(" ") { "%02X".format(it) }) // the setup's 0x28: one write holds 246 bytes
            link.notifications.sender.holdPollMs = 20
        }

        val calls = mutableSetOf<String>()
        val log = CopyOnWriteArrayList<String>()
        val w by lazy {
            WatchNotifications(WatchNotificationList(Mem()), sendRaw = { link.api.sendAppNotificationAndWait(it) }, deleteRaw = { link.api.deleteAppNotification(it) },
                takeBackRaw = { link.api.deleteAppNotification(it, onlyIfSent = true) }, connected = { true }, log = { log += it }, callOver = { it in calls }, patternOf = { id -> BuzzPattern.DEFAULTS.first { it.id == id } })
        }
        suspend fun rings(text: String = "Incoming call", choice: String = BuzzPattern.RING, n: AppNotification = call(text)) = w.send(n, BuzzPattern.DEFAULTS.first { it.id == choice }, DndWay.ALWAYS, what = "phone")
        suspend fun ends(key: String = KEY) { calls += key; w.removed(key) }

        suspend fun lifeLog() = withTimeout(30_000) { link.api.getStepCount(true) }
        suspend fun workouts() = withTimeout(30_000) { link.transfers.workouts.sink = { true }; link.transfers.workouts.download(userAsked = true) }

        /** The read's own frames, without the notifications. */
        val read get() = frames.filter { it[0] != 'N' }
        val texts get() = frames.filter { it[0] == 'N' }
    }

    private fun call(text: String) = AppNotification(PhoneNotificationType.RINGING, "20261201T090000", "", "Sam Example", text, id = ID, key = KEY)

    /** The add of [call] and its delete, byte for byte as the watch gets them (inverted). */
    private fun inverted(b: ByteArray) = "N " + FakeWatch.hex(ByteArray(b.size) { (b[it].toInt() xor 0xFF).toByte() })
    private fun sized(s: String) = byteArrayOf(s.length.toByte(), 0) + s.toByteArray()
    private fun add(flag: Int, type: Int) = inverted(byteArrayOf(0x21, 0x43, 0, 0, 0, flag.toByte(), type.toByte()) + "20261201T090000".toByteArray() + sized("") + sized("Sam Example") + sized("") + sized("Incoming call"))
    private val ring = add(1, 1)
    private val delete = inverted(byteArrayOf(0x21, 0x43, 0, 0, 2) + ByteArray(25))

    private fun Watch.acksBefore(frame: String) = frames.take(frames.indexOf(frame)).count { it.startsWith("C 07") }

    /** What the watch gets in a read nothing comes in between. */
    private suspend fun plain(read: suspend Watch.() -> Unit): List<String> = Watch().connect().apply { read() }.read

    @Test(timeout = 60_000) fun aCallDuringTheLifeLogGoesBetweenItsBlocksAndTheReadIsWhole(): Unit = runBlocking {
        val alone = plain { lifeLog() }
        assertEquals("the fake sends all its blocks", 12, alone.count { it.startsWith("C 07") })
        for ((choice, frame) in mapOf(BuzzPattern.RING to ring, BuzzPattern.NORMAL to add(1, 2), BuzzPattern.LIST to add(0, 2))) {
            val t = Watch().connect()
            var out: Deferred<Outcome>? = null
            var end: Deferred<Unit>? = null
            t.onAck = { n ->
                if (n == 3) out = scope.async { t.rings(choice = choice) }
                if (n == 8) end = scope.async { t.ends() }
            }
            t.lifeLog()
            assertEquals(Outcome.SENT, out!!.await())
            end!!.await()
            assertEquals("$choice: the call, and its end", listOf(frame, delete), t.texts)
            assertTrue("$choice: within two blocks: ${t.acksBefore(frame)}", t.acksBefore(frame) in 4..6)
            assertTrue("$choice: within two blocks: ${t.acksBefore(delete)}", t.acksBefore(delete) in 9..11)
            assertEquals("$choice: every frame of the read, in its order", alone, t.read)
        }
    }

    @Test(timeout = 60_000) fun aCallWhileTheWatchOpensTheWorkoutSessionGoesOutAfterItsFirstAnswer(): Unit = runBlocking {
        val alone = plain { workouts() }
        val t = Watch().connect()
        t.echoMs = 1_500
        t.stateMs = 300
        var out: Deferred<Outcome>? = null
        t.onSession = { out = scope.async { t.rings() } }
        val result = t.workouts()
        assertNull("the read ends well: ${result?.error}", result!!.error)
        assertEquals(Outcome.SENT, out!!.await())
        assertEquals(listOf(ring), t.texts)
        assertTrue("not in the opening: ${t.frames}", t.framesAtState in 1..t.frames.indexOf(ring))
        assertTrue("before the read's first data request: ${t.frames}", t.frames.indexOf(ring) < t.frames.indexOfFirst { it.startsWith("D 00 1D") })
        assertEquals("every frame of the read, in its order", alone, t.read)
    }

    /** Anything else, and a call too long for one write, waits for the end of the read as before. */
    @Test(timeout = 60_000) fun everyOtherMessageStillWaitsForTheEndOfTheRead(): Unit = runBlocking {
        val message = call("Hello").copy(type = NotificationType.MESSAGE, key = "0|com.example.chat|7|null|10")
        val missed = call("Missed call").copy(type = NotificationType.PHONE_CALL)
        val sends = listOf<suspend Watch.() -> Outcome>({ w.send(message) }, { w.send(missed) }, { link.notifications.sender.spacingMs = 1; rings("x".repeat(250)) })
        for ((i, send) in sends.withIndex()) {
            val t = Watch().connect()
            var out: Deferred<Outcome>? = null
            t.onAck = { n -> if (n == 3) out = scope.async { t.send() } }
            t.lifeLog()
            assertEquals(Outcome.SENT, withTimeout(10_000) { out!!.await() })
            val first = t.frames.indexOfFirst { it[0] == 'N' }
            assertTrue("$i: after every frame of the read", first > t.frames.indexOfLast { it[0] != 'N' })
        }
    }

    /** The watch said pause (3D 11): that holds a call too, and one answered meanwhile is never shown. */
    @Test(timeout = 60_000) fun aCallAnsweredWhileTheWatchHoldsItIsNotShown(): Unit = runBlocking {
        val t = Watch().connect()
        t.link.notifications.gate.onManager("0x3D 11")
        var out: Deferred<Outcome>? = null
        t.onAck = { n ->
            if (n == 3) out = scope.async { t.rings() }
            if (n == 6) scope.launch { t.ends() }
        }
        t.lifeLog()
        assertEquals(Outcome.EMPTY, out!!.await())
        t.link.notifications.gate.onManager("0x3D 02")
        delay(300)
        assertEquals("no add, and no delete of what never went out", emptyList<String>(), t.texts)
        assertTrue(t.log.toString(), t.log.any { "ended before it reached the watch" in it })
        assertEquals("it was over", PhoneNotificationDelivery.End.CALL_OVER, PhoneNotificationDelivery.endOf(call(""), out!!.await()) { it in t.calls })
    }

    /** Behind a read request the watch has not answered yet: over before its turn, nothing of it is written. */
    @Test(timeout = 60_000) fun aCallAnsweredBehindAnOpenRequestOfTheReadIsNotShown(): Unit = runBlocking {
        val t = Watch().connect()
        t.setupMs = 600
        var out: Deferred<Outcome>? = null
        t.onSetup = {
            out = scope.async { t.rings() }
            scope.launch { delay(250); t.ends() }
        }
        t.lifeLog()
        assertEquals(Outcome.EMPTY, out!!.await())
        assertEquals("no add, and no delete of what never went out", emptyList<String>(), t.texts)
        assertEquals("the read is whole", 12, t.read.count { it.startsWith("C 07") })
    }

    /** Its text is on the air when the call ends: the watch may have it, so the delete goes. */
    @Test(timeout = 60_000) fun aCallThatEndsWhileItsTextIsWrittenIsDeleted(): Unit = runBlocking {
        val t = Watch().connect()
        t.textMs = 300
        t.onAck = { n ->
            if (n == 3) { scope.launch { t.rings() }; scope.launch { delay(150); t.ends() } }
        }
        t.lifeLog()
        delay(400)
        assertEquals(listOf(ring, delete), t.texts)
    }

    /** A call in the read's opening waits for the watch's first answer; a watch that stays silent holds it 2 s at most. */
    @Test(timeout = 60_000) fun aCallInTheOpeningWaitsTwoSecondsAtMost(): Unit = runBlocking {
        val t = Watch().connect()
        t.onSetup = { scope.launch { t.rings() } }
        t.lifeLog()
        assertTrue("after START: ${t.frames}", t.frames.indexOf(ring) > t.frames.indexOfFirst { it.startsWith("D 00 2E") })
        assertTrue("in the read: ${t.frames}", t.acksBefore(ring) < 12)

        val silent = Watch().connect()
        silent.stateMs = 20_000
        silent.echoMs = 20_000
        val asked = java.util.concurrent.atomic.AtomicLong()
        val out = kotlinx.coroutines.CompletableDeferred<Long>()
        silent.onSession = { if (asked.compareAndSet(0, System.nanoTime())) scope.launch { silent.rings(); out.complete((System.nanoTime() - asked.get()) / 1_000_000) } }
        scope.launch { silent.workouts() }
        val ms = withTimeout(10_000) { out.await() }
        assertTrue("$ms ms", ms in 1_800..2_600)
    }

    /** The watch pauses texts at the start of the read: the call waits, and goes at once when that is lifted, still in the read. */
    @Test(timeout = 60_000) fun aPauseAtTheStartOfTheReadHoldsTheCallUntilItIsLifted(): Unit = runBlocking {
        val t = Watch().connect()
        t.onSetup = { t.link.notifications.gate.onManager("0x3D 10"); scope.launch { t.rings() } }
        t.onAck = { n -> if (n == 5) t.link.notifications.gate.onManager("0x3D 02") }
        t.lifeLog()
        assertEquals(listOf(ring), t.texts)
        assertTrue("${t.acksBefore(ring)}", t.acksBefore(ring) in 6..8)
    }

    @Test(timeout = 60_000) fun twoCallsInOneReadEachGoOutOnceAndEachIsDeleted(): Unit = runBlocking {
        val alone = plain { lifeLog() }
        val t = Watch().connect()
        val second = call("Incoming call").copy(key = "0|com.example.chat|7|null|10", id = ID + 1)
        val ring2 = ring.replace("N DE ", "N DD ")
        val delete2 = delete.replace("N DE ", "N DD ")
        t.onAck = { n ->
            when (n) {
                2 -> scope.launch { t.rings() }
                4 -> scope.launch { t.rings(n = second) }
                6 -> scope.launch { t.ends(second.key!!) }
                8 -> scope.launch { t.ends() }
            }
        }
        t.lifeLog()
        assertEquals(listOf(ring, ring2, delete2, delete), t.texts)
        assertEquals("every frame of the read, in its order", alone, t.read)
    }

    private companion object {
        const val KEY = "0|phone.state|1790000000000|call|0"
        const val ID = 0x4321
        /** 0x28: nothing waits, not busy, an MTU of 250. */
        val CONDITION = listOf(0x28, 0x06, 0x18, 0, 0, 0xFA, 0, 0, 0, 0)
    }
}
