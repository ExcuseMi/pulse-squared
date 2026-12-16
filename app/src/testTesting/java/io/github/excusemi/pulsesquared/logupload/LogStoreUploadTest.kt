package io.github.excusemi.pulsesquared.logupload

import io.github.excusemi.pulsesquared.log.CrashLog
import io.github.excusemi.pulsesquared.log.LogStore
import io.github.excusemi.pulsesquared.log.LogStoreTree
import io.github.excusemi.pulsesquared.log.Logcat
import io.github.excusemi.pulsesquared.log.LogSource
import java.io.ByteArrayInputStream
import java.io.File
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

/**
 * The upload reads the app's own numbered log store, not logcat: on 2026-12-09 (0.1.402) the lines of 18:17:57 to
 * 18:28:43 were never uploaded, because logcat's shared ring buffer had dropped them before the next upload read it.
 * Every line goes exactly once, across failed uploads, lines logged during an upload, rotation and restarts.
 */
class LogStoreUploadTest {
    @get:Rule val dir = TemporaryFolder()
    @get:Rule val timeout: Timeout = Timeout.seconds(30)

    @After fun tearDown() { LogStore.current = null }

    private class Settings : UploadSettings {
        override val enabled = true
        override val address = "https://logs.example.org/pulsesquared/logs"
        override val token = "s3cretTokenValue"
        override val deviceId = "ab12cd34"
        override var cursor: Long? = null
        override fun saveStatus(status: UploadStatus, atMs: Long) {}
    }

    /** The server: [fail] tries fail first; [during] runs while a post is on its way (the app keeps logging). */
    private class Server(var fail: Int = 0, var during: () -> Unit = {}) {
        val accepted = ArrayList<String>()
        val bodies = ArrayList<String>()
        fun post(a: String, t: String, d: String, gz: ByteArray): PostResult {
            during()
            val body = GZIPInputStream(ByteArrayInputStream(gz)).readBytes().decodeToString()
            bodies += body
            if (fail > 0) { fail--; return PostResult.NoConnection }
            accepted += body
            return PostResult.Ok
        }
        fun lines() = accepted.flatMap { it.lines() }.filter { it.startsWith("2026-") }
    }

    private fun line(n: Int, text: String = "line $n", ms: Int = 0) = "2026-12-09 18:%02d:%02d.%03d 17283 17283 I Watch   : %s".format(17 + n / 60, n % 60, ms, text)

    private fun uploader(s: Settings, log: LogStore, server: Server) = LogUploader(s, log, header = { listOf("# Pulse Squared log upload") }, post = server::post, clock = { 5L })

    @Test fun linesLoggedBetweenUploadsAreKeptAfterLogcatWouldHaveDroppedThem() {
        val store = LogStore(dir.newFolder("log"))
        val s = Settings(); val server = Server()
        val all = (0 until 3).map { line(it) }
        all.forEach(store::append)
        uploader(s, store, server).run()
        // The drive: many lines before the next upload; the store keeps them all, logcat's buffer did not.
        val drive = (3 until 600).map { line(it, "drive $it") }
        drive.forEach(store::append)
        uploader(s, store, server).run()
        assertEquals(all + drive, server.lines())
    }

    @Test fun aFailedUploadKeepsTheCursorAndLinesLoggedMeanwhileGoNextTime() {
        val store = LogStore(dir.newFolder("log"))
        val s = Settings()
        listOf(line(0), line(1)).forEach(store::append)
        var n = 0
        val server = Server(fail = 2, during = { store.append(line(2, "logged while failing post ${n++} ran")) })
        assertTrue(uploader(s, store, server).run() is UploadOutcome.Failed)
        assertEquals(null, s.cursor)
        assertTrue(uploader(s, store, server).run() is UploadOutcome.Failed)
        assertEquals(null, s.cursor)
        server.during = {}
        assertEquals(UploadOutcome.Sent(4), uploader(s, store, server).run())
        assertEquals(UploadOutcome.NothingNew, uploader(s, store, server).run())
        val sent = server.lines()
        assertEquals(sent.distinct(), sent)
        assertEquals(4, sent.size)
    }

    @Test fun linesLoggedWhileAnUploadRunsInTheSameMillisecondOrWithAClockThatWentBackGoExactlyOnce() {
        val store = LogStore(dir.newFolder("log"))
        val s = Settings()
        store.append(line(10, "a", ms = 5))
        // While the post is on its way: a line of the same millisecond as the last one sent, and one stamped earlier.
        val meanwhile = listOf(line(10, "b", ms = 5), line(2, "clock went back"))
        var once = true
        val server = Server(during = { if (once) { once = false; meanwhile.forEach(store::append) } })
        uploader(s, store, server).run()
        uploader(s, store, server).run()
        assertEquals(listOf(line(10, "a", ms = 5)) + meanwhile, server.lines())
    }

    @Test fun rotationLosesNoUnsentLineAndEachLineGoesOnce() {
        // Small segments: the lines span many files, the cursor crosses rotations.
        val store = LogStore(dir.newFolder("log"), segmentBytes = 300, keepSegments = 50)
        val s = Settings(); val server = Server()
        val all = ArrayList<String>()
        for (round in 0 until 5) {
            repeat(7) { val l = line(round * 7 + it); all += l; store.append(l) }
            uploader(s, store, server).run()
        }
        assertTrue(dir.root.resolve("log").listFiles()!!.size > 3)
        assertEquals(all, server.lines())
    }

    @Test fun linesRotatedAwayBeforeTheyWentAreCountedInTheUpload() {
        val store = LogStore(dir.newFolder("log"), segmentBytes = 300, keepSegments = 2)
        val s = Settings(); val server = Server()
        store.append(line(0))
        uploader(s, store, server).run()
        (1 until 40).forEach { store.append(line(it)) }
        uploader(s, store, server).run()
        val kept = store.since(0)
        val lost = kept.first().seq - 1
        assertTrue(lost > 0)
        assertTrue(server.accepted.last(), "# Lost: $lost lines left the phone's log before they were sent" in server.accepted.last())
        assertEquals(listOf(line(0)) + kept.map { it.text }, server.lines())
    }

    @Test fun afterARestartTheNumbersGoOnAndNothingIsSentTwice() {
        val folder = dir.newFolder("log")
        val s = Settings(); val server = Server()
        LogStore(folder).apply { append(line(0)); append(line(1)) }.also { uploader(s, it, server).run() }
        // The process ended in the middle of a line.
        val file = folder.listFiles()!!.single()
        file.appendText("2026-12-09 18:17:02.000 17283 17283 I Watch   : cut")
        val again = LogStore(folder)
        assertEquals(3L, again.next())
        again.append(line(3))
        uploader(s, again, server).run()
        assertEquals(listOf(line(0), line(1), "2026-12-09 18:17:02.000 17283 17283 I Watch   : cut", line(3)), server.lines())
        // A cursor past the end (the store was cleared, the setting kept): the store is sent from its start.
        val cleared = LogStore(dir.newFolder("cleared")).apply { append(line(9)) }
        uploader(s, cleared, server).run()
        assertEquals(line(9), server.lines().last())
    }

    @Test fun theTreeWritesLinesAsLogcatDoesInfoAndUp() {
        val store = LogStore(dir.newFolder("log"))
        val tree = LogStoreTree(store, pid = { 17283 }, tid = { 17331 }, clock = { java.time.Instant.parse("2026-12-09T17:17:57.227Z").toEpochMilli() },
            zone = { ZoneId.of("Europe/Brussels") })
        timber.log.Timber.plant(tree)
        try {
            timber.log.Timber.tag("Watch").i("read 0x18 waits")
            timber.log.Timber.tag("Watch").d("debug is left out")
            timber.log.Timber.tag("App").w("two\nlines")
        } finally {
            timber.log.Timber.uproot(tree)
        }
        val lines = store.since(0).map { it.text }
        assertEquals(listOf("2026-12-09 18:17:57.227 17283 17331 I Watch   : read 0x18 waits",
            "2026-12-09 18:17:57.227 17283 17331 W App     : two", "2026-12-09 18:17:57.227 17283 17331 W App     : lines"), lines)
        val parsed = Logcat.parse(lines[0])!!
        assertEquals(LogSource.Watch, parsed.source)
        assertEquals("read 0x18 waits", parsed.text)
    }

    @Test fun aCrashIsKeptInTheStoreForTheUpload() {
        val store = LogStore(dir.newFolder("log"))
        LogStore.current = store
        CrashLog.record(dir.newFolder("crash"), "0.1.402", "main", IllegalStateException("boom"), java.time.Instant.parse("2026-12-09T17:17:57.227Z").toEpochMilli())
        val lines = store.since(0).map { it.text }
        assertTrue(lines.first(), lines.first().contains("Pulse Squared stopped unexpectedly (app 0.1.402, thread main)"))
        val s = Settings(); val server = Server()
        uploader(s, store, server).run()
        assertEquals(lines.map { LogUploader.mask(it, s) }, server.lines())
    }
}
