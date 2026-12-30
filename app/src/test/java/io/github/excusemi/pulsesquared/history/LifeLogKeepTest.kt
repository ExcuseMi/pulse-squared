package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthSink
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthWriter
import io.github.excusemi.pulsesquared.plugin.healthconnect.Pending
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordType
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginNamespaces
import io.github.excusemi.pulsesquared.plugins.WatchStorage
import io.github.excusemi.pulsesquared.plugins.healthReadEvent
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.testutil.quietSettingsAccess
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.HealthViewModel
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchIdentity
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.io.LifeLogKept
import org.avmedia.gshockapi.io.WorkoutCodec
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A LifeLog read that nobody stored reaches the history from its kept blocks, once: after the app was ended, at the next
 * read, and when the watch sends a block again. The day's total is far above the stored hours, so the total never hides a
 * slot counted twice. Made-up blocks.
 */
@RunWith(RobolectricTestRunner::class)
class LifeLogKeepTest {
    private val app = RuntimeEnvironment.getApplication()
    private val dir = File(app.noBackupFilesDir, "lifelog")
    /** Each test its own watch: an open history outlives its test. */
    private val address = "AA:BB:CC:DD:09:%02X".format(++watches)
    private val key get() = WatchIds.of(address)

    @Before fun clean() { dir.deleteRecursively(); start() }

    @After fun off() {
        WatchIds.identity = null
        RecoveredDay.now = java.time.LocalDateTime::now
        H5600Session.dayMergerOf = null
        H5600Session.onDownloaded = null
        H5600Session.watch = { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }
        LifeLogKept.keeper = null
        H5600Session.onStored = null
        H5600Session.beforeStore = null
        H5600Session.clear()
        dir.deleteRecursively()
    }

    /** The app starts: what the last process left is stored. */
    private fun start() = LifeLogKeep.install(app) { d, w -> HistoryStore.record(app, d, w) }.also { keep.start() }

    private val keep get() = LifeLogKeep.shared!!

    private fun settle() = runBlocking { repeat(5) { kotlinx.coroutines.delay(60); HistoryStore.settled() } }

    private fun names() = dir.listFiles().orEmpty().map { it.name.substringAfter('_').substringBefore('@') + "." + it.name.substringAfterLast('.') }.sorted()

    private fun header(steps: Int, minute: Int, day: Int = 27) = ByteArray(20).also { h ->
        h[1] = 0x0F; h[5] = 26; h[6] = 11; h[7] = day.toByte(); h[8] = 12; h[9] = minute.toByte()
        h[14] = (steps and 0xFF).toByte(); h[15] = (steps shr 8).toByte(); h[18] = 0x7F; h[19] = 0x03
    }

    private fun frame(tag: Int, body: ByteArray) =
        ByteBuffer.allocate(5 + body.size).order(ByteOrder.LITTLE_ENDIAN).put(tag.toByte()).putInt(5 + body.size).put(body).array()

    private fun slots(tag: Int, vararg values: Int) =
        frame(tag, ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> values.forEach { b.putShort(it.toShort()).putShort(0x08F0) } }.array())

    private fun night() = frame(0x5A, ByteArray(55) { 0xFE.toByte() }.also {
        it[0] = 0x26; it[1] = 0x11; it[2] = 0x26; it[3] = 0; it[30] = 80; it[48] = 22; it[49] = 30; it[50] = 5; it[51] = 30
    })

    private fun stages() = frame(0x53, ByteBuffer.allocate(2016).order(ByteOrder.LITTLE_ENDIAN).also { b ->
        byteArrayOf(0x26, 0x11, 0x26, 0x22, 0x30, 0).forEach { b.put(it) }
        for (i in 0 until 250) { b.putInt(8 + i * 8, if (i < 2) i * 3600 else -2); b.putInt(12 + i * 8, if (i == 0) -5 else -6) }
    }.array())

    /** The records of a read's blocks, as the library hands them over one by one. */
    private fun records(vararg blocks: ByteArray): List<ByteArray> = blocks.mapIndexed { i, b ->
        val index = if (i == 0) 0 else b[0].toInt()
        val wire = b.toList().chunked(512).fold(byteArrayOf(5)) { all, c ->
            val air = ByteArray(c.size) { (c[it].toInt() xor 0xFF).toByte() }
            val crc = WorkoutCodec.crc16Kermit(air)
            all + air + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
        }
        val block = LifeLogKept.block(index, b.size, listOf(wire))
        if (i == 0) LifeLogKept.start(ZoneId.systemDefault(), null, null) + block else block
    }

    private fun confirm(read: String, records: List<ByteArray>) = records.forEach { keep.confirmed(address, read, it) }

    private fun data(read: String, records: List<ByteArray>, early: Boolean): StepCounterData =
        LifeLogKept.decode(records.reduce { a, b -> a + b })!!.copy(keptAs = read, stoppedEarly = early)

    private companion object { var watches = 0 }

    private fun <T> dao(block: (HistoryDao) -> T): T = runBlocking { withContext(Dispatchers.IO) { block(HistoryDb.forWatch(app, key).dao()) } }
    private fun steps() = dao { d -> d.allHours().sumOf { it.steps ?: 0 } }
    private fun kcal() = dao { d -> d.allHours().sumOf { it.kcal ?: 0 } }

    private val first = records(header(5000, 0), slots(0x50, 30, 20, 10))

    @Test fun aReadTheEndedAppDidNotStoreIsStoredAtTheNextStartOnce() {
        confirm("1", first)
        settle()
        assertEquals("only confirmed: the read still runs", 0, steps())
        start()
        settle()
        assertEquals(60, steps())
        assertEquals(5000, dao { it.day("2026-11-27") }!!.steps)
        assertEquals("kept for what the watch sends again", listOf("1.early"), names())
        start()
        settle()
        assertEquals("not again at the start after it", 60, steps())
    }

    @Test fun aBlockTheWatchSendsAgainCountsOnceAndTheRestIsAdded() {
        confirm("1", first)
        keep.notGiven(address, "1", data("1", first, early = true))
        settle()
        assertEquals(60, steps())
        // The next read stops early too, after the steps came again; the one after it comes to its end.
        val second = records(header(5005, 6), slots(0x50, 5, 30, 20, 10))
        confirm("2", second)
        keep.notGiven(address, "2", data("2", second, early = true))
        settle()
        assertEquals(65, steps())
        val third = records(header(5007, 11), slots(0x50, 2, 5, 30, 20, 10), slots(0x51, 128, 128, 256, 128, 128))
        confirm("3", third)
        HistoryStore.record(app, data("3", third, early = false), key)
        settle()
        assertEquals(67, steps())
        assertEquals(6, kcal())
        assertEquals("the watch sent all it had: nothing is kept", emptyList<String>(), names())
    }

    @Test fun aReadItsCallerLostIsStoredAtTheNextReadAndOnceWhenBothStoreIt() {
        confirm("1", first)
        confirm("2", records(header(5005, 6)))
        settle()
        assertEquals(60, steps())
        // Its caller comes after all.
        HistoryStore.record(app, data("1", first, early = true), key)
        settle()
        assertEquals(60, steps())
        assertEquals("the running read stays", listOf("1.early", "2.open"), names())
    }

    /** The work of the first read's start comes only when the second already runs: the second is left alone. */
    @Test fun aReadThatBeganBeforeTheWaitingWorkIsNotStoredWhileItRuns() {
        val waiting = ArrayDeque<() -> Unit>()
        val stored = mutableListOf<String?>()
        val slow = LifeLogKeep(dir, keyOf = { it }, later = { waiting += it }, store = { d, _ -> stored += d.keptAs })
        first.forEach { slow.confirmed(address, "1", it) }
        records(header(5005, 6)).forEach { slow.confirmed(address, "2", it) }
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(listOf<String?>("1"), stored)
    }

    @Test fun aNightWhoseSectionsCameInTwoReadsIsOneNight() {
        val a = records(header(5000, 0), stages())
        confirm("1", a)
        keep.notGiven(address, "1", data("1", a, early = true))
        settle()
        assertTrue("no night from its stages alone", dao { it.allNights() }.isEmpty())
        val b = records(header(5000, 5), night())
        confirm("2", b)
        HistoryStore.record(app, data("2", b, early = false), key)
        settle()
        val night = dao { it.allNights() }.single()
        assertEquals(80, night.score)
        assertEquals(listOf("light", "deep"), night.stages!!.lines().map { it.substringAfter(',') })
        assertEquals(night.fellAsleep, night.stages!!.lines().first().substringBefore(','))
    }

    @Test fun aFileThatHoldsNoWholeHeaderIsLeftOut() {
        keep.confirmed(address, "1", first[0].copyOf(first[0].size - 4))
        start()
        settle()
        assertEquals(0, steps())
        assertEquals("a file that cannot be read back stays a while", listOf("1.open"), names())
        dir.listFiles()!!.single().setLastModified(System.currentTimeMillis() - 8 * 24 * 60 * 60_000L)
        start()
        settle()
        assertEquals(emptyList<String>(), names())
    }

    /** The watch was paired again: its new address goes by the id it had. */
    @Test fun aReadOfAJoinedWatchIsStoredUnderItsIdAndItsFileGoesWhateverTheIdNow() {
        val old = "AA:BB:CC:DD:19:%02X".format(watches)
        confirm("1", first)
        WatchIds.identity = WatchIdentity(object : KeyValueStore {
            private val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys(): Set<String> = m.keys.toSet()
        }).also { it.sameWatch(address, old) }
        assertEquals("the older id", WatchKeys.of(old), key)
        start()
        settle()
        assertEquals(60, steps())
        // The joining came while the read was stored under the address' own id.
        val second = records(header(5005, 6), slots(0x50, 5))
        confirm("2", second)
        keep.stored(data("2", second, early = false), WatchKeys.of(address))
        assertEquals("the read's own file is gone, the watch's early one stays with its id", listOf("1.early"), names())
    }

    /** The names carry the phone's clock: here the second read has the earlier one. */
    @Test fun aClockSetBackBetweenTwoReadsChangesNothing() {
        val a = records(header(5000, 0), slots(0x50, 30, 20, 10), stages())
        confirm("9000", a)
        // Ended without a word (the app was killed); the next read stores it.
        val b = records(header(5005, 6), slots(0x50, 5, 30, 20, 10), night())
        confirm("1000", b)
        settle()
        assertEquals(60, steps())
        HistoryStore.record(app, data("1000", b, early = false), key)
        settle()
        assertEquals(65, steps())
        assertEquals(listOf("light", "deep"), dao { it.allNights() }.single().stages!!.lines().map { it.substringAfter(',') })
        assertEquals("the early one is not needed any more", emptyList<String>(), names())
    }

    /** Health Connect writes the days and kinds an event names: the next read's names the recovered night too, once. */
    @Test fun aRecoveredNightReachesHealthConnectWithTheNextReadOnce(): Unit = runBlocking {
        val a = records(header(5000, 0), stages(), night())
        confirm("1", a)
        keep.notGiven(address, "1", data("1", a, early = true))
        settle()
        // The app starts again before the next read.
        start()
        settle()
        val repository = mockk<GShockRepository>(relaxed = true)
        val hub = PluginHub(app, repository, mockk(relaxed = true), mockk(relaxed = true), quietSettingsAccess(), SessionManager(repository))
        val watchStore = AppStores.watchStore(app)
        val ledger = WatchStorage(watchStore.kv, watchStore, PluginNamespaces.perWatchPrefixOf("health_connect"), key)
        val watch = PairedWatch(WatchId(key), "Watch", setOf(Capability.HEALTH_LOG, Capability.HEART_RATE, Capability.SLEEP), connected = true)
        val now = mockk<EventContext>(relaxed = true) { every { pairedWatch(any()) } returns watch }
        val host = object : PluginHost by mockk<PluginHost>(relaxed = true) {
            override val apiVersion = PluginApi.VERSION
            override suspend fun context() = now
            override fun storage(watch: WatchId): PluginStorage = ledger
            override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange) = PluginResult.Ok(hub.history(watch, kind, range))
        }
        val written = mutableListOf<RecordType>()
        val sink = object : HealthSink by mockk<HealthSink>(relaxed = true) {
            override fun status() = SinkStatus.AVAILABLE
            override suspend fun granted() = setOf(RecordType.SLEEP, RecordType.STEPS)
            override suspend fun write(watch: WatchId, watchModel: String?, records: List<Pending>) { written += records.map { it.record.type } }
        }
        val writer = HealthWriter(host, sink, java.time.Clock.fixed(java.time.Instant.parse("2026-11-27T20:00:00Z"), java.time.ZoneOffset.UTC), {})
        suspend fun read(name: String, minute: Int, steps: Int): WatchEvent.HealthRead {
            val next = records(header(5000 + steps, minute), slots(0x50, steps))
            confirm(name, next)
            val d = data(name, next, early = false)
            HistoryStore.record(app, d, key)
            settle()
            return hub.healthReadEvent(key, d).also { writer.healthRead(it.watch, it.range, it.kinds) }
        }
        val second = read("2", 6, 5)
        assertTrue("$second", DataKind.Nights in second.kinds)
        assertEquals("the night, once", 1, written.count { it == RecordType.SLEEP })
        val third = read("3", 11, 7)
        assertTrue("told once: $third", DataKind.Nights !in third.kinds)
        // Told again (as after a second drop), the plugin's ledger has it.
        writer.healthRead(second.watch, second.range, second.kinds)
        assertEquals(1, written.count { it == RecordType.SLEEP })
    }

    /** Today showed the read before while the history had the recovered part (emulator 12-27). */
    @Test fun aRecoveredPartShowsOnTodayAndNeverTakesAValueBack(): Unit = runBlocking {
        val shown = key
        RecoveredDay.now = { java.time.LocalDateTime.of(2026, 11, 27, 20, 0) }
        H5600Session.watch = { shown }
        H5600Session.onStored = { d, w -> HistoryStore.record(app, d, w) }
        H5600Session.dayMergerOf = { d, w -> HistoryStore.mergeDay(app, d, w) }
        val repository = mockk<GShockRepository>(relaxed = true)
        val today = HealthViewModel(repository, mockk(relaxed = true), mockk(relaxed = true), SessionManager(repository), app).state
        suspend fun todaySteps(): Int? { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); return today.value.stepCounterData.currentDaySteps }
        confirm("1", first)
        H5600Session.store(data("1", first, early = false), shown)
        settle()
        assertEquals(5000, todaySteps())
        val told = H5600Session.lastReadOf(shown)
        val at = H5600Session.storedAtOf(shown)
        val reads = H5600Session.storedCount.value
        var events = 0
        H5600Session.onDownloaded = { events++ }

        suspend fun dropped(name: String, address: String, blocks: List<ByteArray>) {
            blocks.forEach { keep.confirmed(address, name, it) }
            keep.notGiven(address, name, data(name, blocks, early = true))
            settle()
        }
        dropped("2", address, records(header(8857, 6), slots(0x50, 5)))
        assertEquals("Today", 8857, todaySteps())
        val now = H5600Session.dataOf(shown)!!
        assertEquals("each slot once", 65, now.hourlyByHour.sumOf { it ?: 0 })
        assertEquals("plugins and routines", 8857L, (io.github.excusemi.pulsesquared.watchvalues.HealthVariables.values(now, java.time.LocalDate.of(2026, 11, 27))["health.steps_today"] as Number).toLong())
        assertEquals("no event of its own", 0, events)
        assertEquals("nothing that acts on a read runs", reads, H5600Session.storedCount.value)
        assertEquals("the next read is due as before", at, H5600Session.storedAtOf(shown))
        assertEquals("and counts from the last one told", told, H5600Session.lastReadOf(shown))

        dropped("3", address, records(header(4000, 3), slots(0x50, 1)))
        assertEquals("an older partial read", 8857, todaySteps())
        assertEquals(now.timestamp, H5600Session.dataOf(shown)!!.timestamp)
        assertEquals("the last read's time stays", now.timestamp, LastReadStore.recordedAt(app, shown))
        dropped("4", address, records(header(9900, 9, day = 26), slots(0x50, 1)))
        assertEquals("another day", 8857, todaySteps())
        dropped("5", "AA:BB:CC:DD:29:%02X".format(watches), records(header(9900, 9), slots(0x50, 1)))
        assertEquals("another watch", 8857, todaySteps())
    }

    @Test fun aReadThatCameToItsEndIsCompleteWhenRecovered() {
        confirm("1", first)
        keep.notGiven(address, "1", data("1", first, early = true))
        settle()
        confirm("2", records(header(5005, 6), slots(0x50, 5)) + LifeLogKept.end())
        start()
        settle()
        assertEquals(65, steps())
        assertEquals("nothing is waited for", emptyList<String>(), names())
    }

    /** A watch that connects while the app starts: its running read is not taken for one the last process left. */
    @Test fun aReadThatRunsAlreadyAtTheEndOfTheStartIsLeftAlone() {
        confirm("1", first)
        keep.start()
        settle()
        assertEquals(0, steps())
        assertEquals(listOf("1.open"), names())
    }

    /** After a block that could not be written no later one follows it. */
    @Test fun aReadWithAFailedWriteIsNotContinued() {
        dir.deleteRecursively()
        dir.writeText("no folder")
        assertTrue(runCatching { keep.confirmed(address, "1", first[0]) }.isFailure)
        dir.delete()
        keep.confirmed(address, "1", first[1])
        assertEquals(emptyList<String>(), names())
    }

    /** Before the watches' ids are set a joined watch's read goes to the wrong one; what follows a stored read comes last. */
    @Test fun theAppInstallsItAfterTheIdsAndRecoversAtTheEndOfItsStart() {
        val source = File("src/main/java/io/github/excusemi/pulsesquared/GShockApplication.kt").readText()
        val order = listOf("WatchIds.identity =", "LifeLogKeep.install(", "HealthRunner.install(", "setupEventBridge()", "LifeLogKeep.shared?.start()").map(source::indexOf)
        assertTrue("$order", order.all { it > 0 } && order == order.sorted())
    }

    /** The page that asked is closed while the read is being stored: it is stored all the same. */
    @Test fun aStoreWhoseCallerStopsWaitingGoesOn(): Unit = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        var stored = 0
        H5600Session.beforeStore = { asked.complete(Unit); go.await() }
        H5600Session.onStored = { _, _ -> stored++ }
        val page = async(Dispatchers.Default) { H5600Session.store(data("1", first, early = false), key) }
        asked.await()
        page.cancel()
        go.complete(Unit)
        page.join()
        assertEquals(1, stored)
    }
}
