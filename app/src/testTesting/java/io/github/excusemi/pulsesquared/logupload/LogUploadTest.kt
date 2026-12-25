package io.github.excusemi.pulsesquared.logupload

import io.github.excusemi.pulsesquared.backup.ExportRules
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogUploadTest {
    private class Store(
        override var enabled: Boolean = true,
        override var address: String = "https://logs.example.org/pulsesquared/logs",
        override var token: String = "s3cretTokenValue",
    ) : UploadSettings {
        override val deviceId = "ab12cd34"
        override var cursor: Long? = null
        var status: Pair<UploadStatus, Long>? = null
        override fun saveStatus(status: UploadStatus, atMs: Long) { this.status = status to atMs }
    }

    private class Posts(var results: MutableList<PostResult> = mutableListOf()) {
        val bodies = ArrayList<String>()
        /** The bodies the server took (a failed try is in [bodies] only). */
        val accepted = ArrayList<String>()
        val devices = ArrayList<String>()
        fun post(address: String, token: String, device: String, gz: ByteArray): PostResult {
            bodies += GZIPInputStream(ByteArrayInputStream(gz)).readBytes().decodeToString()
            devices += device
            val r = if (results.isEmpty()) PostResult.Ok else results.removeAt(0)
            if (r == PostResult.Ok) accepted += bodies.last()
            return r
        }
    }

    private fun line(sec: Int, text: String, ms: Int = 0, tag: String = "App") =
        "2026-11-27 21:04:%02d.%03d  100  200 I %s: %s".format(sec, ms, tag, text)

    private fun uploader(s: Store, p: Posts, lines: () -> List<String>) =
        LogUploader(s, ListLog(lines), header = { listOf("# Pulse Squared log upload", "# Device: ${s.deviceId}") }, post = p::post, clock = { 5L })

    private fun sentLines(p: Posts) = p.bodies.flatMap { it.lines() }.filter { it.startsWith("2026-") }

    @Test fun cursorSendsEachLineOnce() {
        val log = mutableListOf(line(1, "one"), line(2, "two"))
        val s = Store(); val p = Posts()
        val up = uploader(s, p) { log }
        assertEquals(UploadOutcome.Sent(2), up.run())
        assertEquals(UploadOutcome.NothingNew, up.run())
        log += line(3, "three")
        assertEquals(UploadOutcome.Sent(1), up.run())
        assertEquals(listOf(line(1, "one"), line(2, "two"), line(3, "three")), sentLines(p))
        assertEquals(UploadStatus.Sent, s.status?.first)
    }

    @Test fun linesWithTheSameMillisecondAreNotRepeatedNorLost() {
        val log = mutableListOf(line(1, "a", 5), line(1, "b", 5))
        val s = Store(); val p = Posts()
        val up = uploader(s, p) { log }
        up.run()
        log += line(1, "c", 5)
        up.run()
        assertEquals(listOf(line(1, "a", 5), line(1, "b", 5), line(1, "c", 5)), sentLines(p))
    }

    @Test fun afterAFailureTheSameLinesGoAgainAndThenNothingMore() {
        val log = listOf(line(1, "one"), line(2, "two"))
        val s = Store(); val p = Posts(mutableListOf(PostResult.NoConnection, PostResult.Rejected(503)))
        val up = uploader(s, p) { log }
        assertEquals(UploadOutcome.Failed(UploadStatus.Unreachable, retry = true), up.run())
        assertNull(s.cursor)
        assertEquals(UploadOutcome.Failed(UploadStatus.Http(503), retry = true), up.run())
        assertNull(s.cursor)
        assertEquals(UploadOutcome.Sent(2), up.run())
        assertEquals(UploadOutcome.NothingNew, up.run())
        assertEquals(listOf(line(1, "one"), line(2, "two")), p.bodies.last().lines().filter { it.startsWith("2026-") })
    }

    @Test fun aRefusedTokenIsNotRetried() {
        val s = Store(); val p = Posts(mutableListOf(PostResult.Rejected(401)))
        assertEquals(UploadOutcome.Failed(UploadStatus.WrongToken, retry = false), uploader(s, p) { listOf(line(1, "x")) }.run())
        assertEquals(UploadStatus.WrongToken, s.status?.first)
    }

    @Test fun aLongLogGoesInPartsAndResumesAfterAFailedPart() {
        val big = (0 until 30).map { line(it, "x".repeat(100_000), tag = "Watch") }
        val s = Store(); val p = Posts(mutableListOf(PostResult.Ok, PostResult.NoConnection))
        val up = uploader(s, p) { big }
        assertTrue(up.run() is UploadOutcome.Failed)
        val first = p.accepted.flatMap { it.lines() }.count { it.startsWith("2026-") }
        assertTrue(first in 1 until 30)
        up.run()
        // The failed part is sent again whole; every line arrives, and no line arrives twice.
        assertEquals(big, p.accepted.flatMap { it.lines() }.filter { it.startsWith("2026-") })
    }

    @Test fun maskingIsAppliedToLinesTheTokenAndTheAddress() {
        val s = Store()
        val p = Posts()
        val log = listOf(
            line(1, "call with Bearer abcdef123456 done"),
            line(2, "token is s3cretTokenValue here"),
            line(3, "posting to https://logs.example.org/pulsesquared/logs now"),
            line(4, "url https://u:pw@host.example/x?api_key=zzz999"),
        )
        uploader(s, p) { log }.run()
        val text = p.bodies.single()
        for (secret in listOf("abcdef123456", "s3cretTokenValue", "logs.example.org", "pw@", "zzz999")) assertFalse(secret, secret in text)
        assertTrue("[redacted]" in text)
    }

    @Test fun theHeaderComesFirst() {
        val p = Posts()
        uploader(Store(), p) { listOf(line(1, "one")) }.run()
        assertEquals(listOf("# Pulse Squared log upload", "# Device: ab12cd34", ""), p.bodies.single().lines().take(3))
        assertEquals("ab12cd34", p.devices.single())
    }

    @Test fun nothingIsSentWithoutAnAddressOrATokenOrWhenOff() {
        val log = { listOf(line(1, "one")) }
        for (s in listOf(Store(address = ""), Store(token = ""), Store(address = "not a url"), Store(address = "   "), Store(enabled = false))) {
            val p = Posts()
            assertEquals(UploadOutcome.NotConfigured, uploader(s, p, log).run())
            assertTrue(p.bodies.isEmpty())
        }
    }

    @Test fun turnedOffDuringALongUploadTheNextPartDoesNotGo() {
        val s = Store()
        val p = Posts()
        val big = (0 until 59).map { line(it, "x".repeat(60_000)) }
        // The server takes the first part, and the switch goes off meanwhile.
        val up = LogUploader(s, ListLog { big }, header = { emptyList() }, post = { a, t, d, gz -> p.post(a, t, d, gz).also { s.enabled = false } }, clock = { 5L })
        assertTrue(up.run() is UploadOutcome.Sent)
        assertEquals(1, p.bodies.size)
        assertEquals(UploadOutcome.NotConfigured, up.run())
        assertEquals(1, p.bodies.size)
    }

    @Test fun personalDataIsTakenOutOfTheUpload() {
        val s = Store()
        val p = Posts()
        val log = listOf(
            line(1, "Connected to GBD-H2000 (D4:36:39:AA:BB:CC)", tag = "Watch"),
            line(2, "read 0x1F waits, rx 1F 00 42 52 55 53 53 45 4C 53", tag = "Watch"),
            line(3, "read 0x45 rx 45 00 7F FE 7F FF 6F E6", tag = "Watch"),
            line(4, "read 0x28 rx 28 00 45 1E 24 01", tag = "Watch"),
            line(5, "Phone notification from WhatsApp: to GBD-H2000"),
            line(6, "Notification from Signal skipped (phone notifications are off)"),
            line(7, "Phone events: position checked (13 m): Home, Gym"),
            line(8, "Left Werk"),
            line(9, "Left home"),
            line(10, "MQTT: connecting to mqtt://homeassistant.local:1883"),
            line(11, "Home Assistant: not connected: failed to connect to /192.168.1.20 (port 8123)"),
            line(12, "Surf alert: no forecast for Scheveningen (timeout)"),
        )
        uploader(s, p) { log }.run()
        val text = p.bodies.single()
        for (gone in listOf("AA:BB", "42 52 55", "7F FE", "WhatsApp", "Signal", "Gym", "Werk", "homeassistant.local", "192.168", "Scheveningen")) assertFalse(gone, gone in text)
        // What helps to find a problem stays: the watch, the end of its address, the codes and the other frames.
        for (kept in listOf("GBD-H2000", "xx:xx:xx:xx:BB:CC", "rx 1F 00 [personal]", "rx 45 00 [personal]", "rx 28 00 45 1E 24 01",
            "Phone notification from [app]: to GBD-H2000", "position checked (13 m): [places]", "Left [place]", "Left home", "mqtt://[host]:1883",
            "no forecast for [place] (timeout)")) assertTrue(kept, kept in text)
    }

    /** No "Advanced" in a title (EN, NL and DE), and the unused settings_advanced is gone. */
    @Test fun noAdvancedInTheUploadServerTitle() {
        for (dir in listOf("values", "values-nl", "values-de")) {
            val title = Regex("""<string name="share_advanced_title">([^<]*)</string>""").find(java.io.File("src/testing/res/$dir/strings_logupload.xml").readText())!!.groupValues[1]
            assertFalse(title, title.contains("Advanced") || title.contains("Geavanceerd") || title.contains("Erweitert"))
            assertFalse(java.io.File("src/main/res/$dir/strings_settings3.xml").readText().contains("name=\"settings_advanced\""))
        }
    }

    @Test fun theBuiltInServerAndTheAdvancedOverride() {
        val builtIn = "https://trmnl.example/pulse-squared/logs" to "send-only"
        assertEquals(builtIn, UploadServer.pick("", "", builtIn.first, builtIn.second))
        assertEquals(builtIn, UploadServer.pick("  ", "stale", builtIn.first, builtIn.second))
        assertEquals("https://mine.example/logs" to "mine", UploadServer.pick(" https://mine.example/logs ", "mine", builtIn.first, builtIn.second))
        // An override without its own token is not set up: the built-in token never goes to another server.
        assertEquals("https://mine.example/logs" to "", UploadServer.pick("https://mine.example/logs", "", builtIn.first, builtIn.second))
        // A build without the token cannot send.
        assertFalse(LogUploader.configured(Store(address = builtIn.first, token = "")))
        assertEquals("GW-B5600 (2)", UploadServer.headerValue("GW-B5600 (2)\n\t"))
    }

    @Test fun theSupportIdShowsOnlyWhileSomethingIsShared() {
        assertNull(SharingState(log = false, data = false, remote = false).supportId("a1b2c3d4"))
        for (s in listOf(SharingState(true, false, false), SharingState(false, true, false), SharingState(false, false, true)))
            assertEquals("a1b2c3d4", s.supportId("a1b2c3d4"))
        // Remote help alone runs no upload job.
        assertFalse(SharingState(false, false, true).uploads)
        assertTrue(SharingState(false, true, false).uploads)
    }

    @Test fun linesOfOtherSourcesAndLogcatHeadersAreLeftOut() {
        val p = Posts()
        val log = listOf("--------- beginning of main", "2026-11-27 21:04:01.000  1  2 D OpenGLRenderer: not ours", line(2, "ours"))
        uploader(Store(), p) { log }.run()
        assertEquals(listOf(line(2, "ours")), sentLines(p))
    }

    /** The shared App log (share sheet) is filtered and masked like the upload. */
    @Test fun theSharedLogIsFilteredAndMaskedLikeTheUpload() {
        val s = Store()
        val log = listOf("--------- beginning of main", "2026-11-27 21:04:01.000  1  2 D OpenGLRenderer: not ours",
            line(2, "token s3cretTokenValue for https://ha.example.org/api"), line(3, "watch AA:BB:CC:DD:EE:FF"))
        val shared = LogUploader.shareable(log, s)
        assertEquals(2, shared.size)
        assertFalse(shared.any { "not ours" in it || "s3cretTokenValue" in it || "ha.example.org" in it || "AA:BB:CC:DD" in it })
        assertTrue(shared[1].endsWith("watch xx:xx:xx:xx:EE:FF"))
    }

    /** A phone notification's title and text never reach the log. */
    @Test fun aNotificationIsLoggedWithoutItsContent() {
        val n = io.github.excusemi.pulsesquared.services.NotificationInfo("com.chat", "Chat", "Anna", "See you at 8 at the station", "", org.avmedia.gshockapi.NotificationType.GENERIC, 1L)
        for (line in listOf(n.logLine(), n.toString())) {
            assertFalse(line, "Anna" in line || "station" in line)
            assertTrue(line, "com.chat" in line && "27 chars" in line)
        }
    }

    @Test fun debounceLetsOneTriggerThroughPerTwoMinutes() {
        var now = 1_000_000L
        var saved = 0L
        val d = UploadDebounce(clock = { now }, load = { saved }, save = { saved = it })
        assertTrue(d.allow())
        now += 60_000
        assertFalse(d.allow())
        now += 59_000
        assertFalse(d.allow())
        now += 1_001
        assertTrue(d.allow())
        assertFalse(d.allow())
    }

    @Test fun statusRoundTrips() {
        for (st in listOf(UploadStatus.Sent, UploadStatus.WrongToken, UploadStatus.Unreachable, UploadStatus.TooBig, UploadStatus.Http(500))) {
            assertEquals(st to 42L, UploadStatus.parse(st.format(42)))
        }
        assertNull(UploadStatus.parse("x|1"))
    }

    @Test fun theTokenAndTheAddressNeverLeaveInAnExport() {
        assertEquals(ExportRules.Verdict.SECRET, ExportRules.verdict("log_upload_token", "short"))
        assertEquals(ExportRules.Verdict.SECRET, ExportRules.verdict("log_upload_address", "https://logs.example.org/pulsesquared/logs"))
        assertEquals(ExportRules.Verdict.LEFT_OUT, ExportRules.verdict("log_upload_device", "ab12cd34"))
        assertNotNull(LogUploader.address("https://logs.example.org/x"))
    }
}

/** A log of [lines] numbered by place (lines only ever added at the end), for tests. */
internal class ListLog(private val lines: () -> List<String>) : io.github.excusemi.pulsesquared.log.NumberedLog {
    override fun since(seq: Long) = lines().withIndex().drop(seq.toInt()).map { io.github.excusemi.pulsesquared.log.NumberedLine(it.index.toLong(), it.value) }
    override fun next() = lines().size.toLong()
}
