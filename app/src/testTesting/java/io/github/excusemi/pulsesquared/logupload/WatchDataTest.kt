package io.github.excusemi.pulsesquared.logupload

import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.GZIPInputStream
import org.avmedia.gshockapi.io.WatchDataTap
import org.avmedia.gshockapi.model.SleepData
import org.avmedia.gshockapi.model.SleepNight
import org.avmedia.gshockapi.model.SleepStage
import org.avmedia.gshockapi.model.WorkoutSample
import org.avmedia.gshockapi.model.WorkoutSession
import org.avmedia.gshockapi.model.WorkoutSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchDataTest {
    private val day = 24L * 60 * 60 * 1000
    private val t0 = 1_795_000_000_000L

    private fun tmp(): File = Files.createTempDirectory("watchdata").toFile().also { it.deleteOnExit() }

    private fun night() = SleepNight(
        date = LocalDate.of(2026, 11, 26), zoneQuarterHours = 4, sleepScore = 81, rechargeStatus = 3, rechargeLevel = 5,
        fellAsleep = LocalDateTime.of(2026, 11, 26, 23, 12), wokeUp = LocalDateTime.of(2026, 11, 27, 6, 58),
        totalSleepMinutes = 440, deepMinutes = 70, lightMinutes = 250, remMinutes = 95, awakeMinutes = 25,
        heartRateNight = 52, heartRateBaseline = 54, heartRateVariability = 41, breathingRate = 14.5f, breathingBaseline = Float.NaN,
    )

    private val stages = listOf(SleepStage(LocalDateTime.of(2026, 11, 26, 23, 12), "light"), SleepStage(LocalDateTime.of(2026, 11, 26, 23, 40), "deep"))

    private fun sleepRead() = WatchDataTap.Read("sleep", byteArrayOf(0x5A, 0x01, 0xFE.toByte()), SleepData(night(), listOf(night()), stages, stages[0].time),
        mapOf("0x53" to byteArrayOf(0x53, 0x10)), model = "DW-H5600")

    private fun line(read: WatchDataTap.Read, seq: Long = 1, at: Long = t0) = WatchDataLine.of(read, seq, at, "fallback", "1.2.3")

    @Test fun aLineHoldsTheRawBytesAndTheDecodingAsTheAppUnderstoodIt() {
        val o = JsonParser.parseString(line(sleepRead())!!).asJsonObject
        assertEquals(1L, o["seq"].asLong)
        assertEquals("sleep", o["kind"].asString)
        assertEquals("DW-H5600", o["model"].asString)
        assertEquals("5A 01 FE", o["raw"].asString)
        assertEquals("53 10", o["parts"].asJsonObject["0x53"].asString)
        val d = o["decoded"].asJsonObject
        assertEquals(81, d["night"].asJsonObject["sleepScore"].asInt)
        assertEquals("2026-11-26T23:12", d["night"].asJsonObject["fellAsleep"].asString)
        assertEquals(440, d["night"].asJsonObject["totalSleepMinutes"].asInt)
        assertEquals("2026-11-26T23:40", d["stages"].asJsonArray[1].asJsonObject["time"].asString)
        assertEquals("deep", d["stages"].asJsonArray[1].asJsonObject["stage"].asString)
        assertEquals(t0, WatchDataLine.timeOf(line(sleepRead())!!))
    }

    @Test fun theModelComesFromTheAppWhenTheLibraryDoesNotKnowIt() {
        val o = JsonParser.parseString(line(WatchDataTap.Read("lifelog", byteArrayOf(0), null))!!).asJsonObject
        assertEquals("fallback", o["model"].asString)
        assertTrue(o["decoded"].isJsonNull)
    }

    @Test fun aSettingIsDecodedAndTheConditionIsItsOwnKind() {
        val s = WatchDataLine.of(WatchDataTap.Read("setting", byteArrayOf(0x43, 0x10, 0x27), null, code = 0x43), 1, t0, "m", "a",
            setting = { mapOf("step_goal" to 10000) })!!
        val o = JsonParser.parseString(s).asJsonObject
        assertEquals("0x43", o["code"].asString)
        assertEquals(10000, o["decoded"].asJsonObject["step_goal"].asInt)
        val c = WatchDataLine.of(WatchDataTap.Read("setting", byteArrayOf(0x28, 0x05, 0x15), null, code = 0x28), 2, t0, "m", "a",
            condition = { mapOf("batteryLevel" to 5) })!!
        assertEquals("condition", JsonParser.parseString(c).asJsonObject["kind"].asString)
    }

    @Test fun noPlacesAndNothingButWatchReads() {
        // The home location and the cities are never kept.
        for (code in WatchDataLine.PLACE_CODES) assertNull(line(WatchDataTap.Read("setting", byteArrayOf(code.toByte(), 1, 2), null, code = code)))
        // Only the watch's reads: a notification or anything else handed over is not kept.
        assertNull(line(WatchDataTap.Read("notification", "Dinner at 8".toByteArray(), "Dinner at 8")))
        // A workout's track: no position in the decoding, and the data blocks that hold them are left out.
        val session = WorkoutSession(slot = 1, sport = 1, sportName = "Running", startUtcMillis = 1L, endUtcMillis = 2L, utcOffsetRaw = 4,
            hasGps = true, formatVersion = 1, summary = WorkoutSummary(totalSeconds = 600), laps = emptyList(),
            samples = listOf(WorkoutSample(elapsedSeconds = 1, paused = false, heartRate = 120, latitude = 52.3743, longitude = 4.8774)))
        val w = line(WatchDataTap.Read("workout", byteArrayOf(1, 2), session, mapOf("data" to byteArrayOf(9, 9), "laps" to byteArrayOf(7))))!!
        assertFalse(w, "52.3743" in w || "4.8774" in w)
        val o = JsonParser.parseString(w).asJsonObject
        assertFalse(o["parts"].asJsonObject.has("data"))
        assertEquals("07", o["parts"].asJsonObject["laps"].asString)
        assertEquals(120, o["decoded"].asJsonObject["samples"].asJsonArray[0].asJsonObject["heartRate"].asInt)
        assertEquals("positions", o["decoded"].asJsonObject["dataLeftOut"].asString)
    }

    @Test fun rawHexSurvivesTheMaskButASecretDoesNot() {
        val s = Store()
        val raw = ByteArray(64) { (it * 37).toByte() }
        val l = line(WatchDataTap.Read("lifelog", raw, mapOf("note" to "token=${s.token} at ${s.address}")))!!
        val masked = LogUploader.mask(l, s)
        assertTrue(WatchDataLine.hex(raw) in masked)
        assertFalse(s.token in masked)
        assertFalse(s.address in masked)
    }

    @Test fun theRingKeepsSevenDaysAndItsBound() {
        var now = t0
        val ring = WatchDataRing(File(tmp(), "d/w.jsonl"), maxBytes = 4_000, clock = { now })
        repeat(200) { i -> ring.append { seq -> line(sleepRead(), seq, now + i) } }
        assertTrue("${ring.sizeBytes()}", ring.sizeBytes() <= 4_000)
        val seqs = ring.lines().map { WatchDataLine.seqOf(it)!! }
        assertEquals(200L, seqs.last())
        assertEquals((seqs.first()..200L).toList(), seqs)
        // A week on, the old lines go at the next trim; the numbers go on.
        now += 8 * day
        ring.append { seq -> line(sleepRead(), seq, now) }
        assertEquals(listOf(201L), ring.lines().map { WatchDataLine.seqOf(it) })
    }

    @Test fun aNewRingOnAKeptFileGoesOnFromItsLastNumber() {
        val f = File(tmp(), "w.jsonl")
        WatchDataRing(f, clock = { t0 }).apply { repeat(3) { append { seq -> line(sleepRead(), seq) } } }
        assertEquals(4L, WatchDataRing(f, clock = { t0 }).nextSeq())
    }

    private class Store(override var enabled: Boolean = true, override var address: String = "https://logs.example.org/pulsesquared/logs",
                        override var token: String = "s3cretTokenValue") : UploadSettings {
        override val deviceId = "ab12cd34"
        override var cursor: LogCursor? = null
        override fun saveStatus(status: UploadStatus, atMs: Long) {}
    }

    private class Server(val results: MutableList<PostResult> = mutableListOf()) {
        val accepted = ArrayList<List<String>>()
        var tries = 0
        fun post(a: String, t: String, d: String, gz: ByteArray): PostResult {
            tries++
            val r = if (results.isEmpty()) PostResult.Ok else results.removeAt(0)
            if (r == PostResult.Ok) accepted += GZIPInputStream(ByteArrayInputStream(gz)).readBytes().decodeToString().lines().filter { it.isNotBlank() }
            return r
        }
    }

    private class Up(val s: Store = Store(), var sharing: Boolean = true, val server: Server = Server()) {
        val lines = ArrayList<String>()
        var cursor = 0L
        var status: UploadStatus? = null
        val up = WatchDataUploader(s, { sharing }, { lines }, { cursor }, { cursor = it }, { st, _ -> status = st }, server::post, clock = { 9L })
    }

    @Test fun theCursorSendsEachLineOnceAndAFailureSendsItAgain() {
        val u = Up(server = Server(mutableListOf(PostResult.NoConnection)))
        u.lines += (1L..3L).map { line(sleepRead(), it)!! }
        assertEquals(UploadOutcome.Failed(UploadStatus.Unreachable, retry = true), u.up.run())
        assertEquals(0L, u.cursor)
        assertEquals(UploadOutcome.Sent(3), u.up.run())
        assertEquals(3L, u.cursor)
        assertEquals(UploadOutcome.NothingNew, u.up.run())
        u.lines += line(sleepRead(), 4)!!
        assertEquals(UploadOutcome.Sent(1), u.up.run())
        assertEquals(listOf(1L, 2L, 3L, 4L), u.server.accepted.flatten().map { WatchDataLine.seqOf(it) })
        assertEquals(UploadStatus.Sent, u.status)
        // A refused token is not tried again.
        u.lines += line(sleepRead(), 5)!!
        u.server.results += PostResult.Rejected(401)
        assertEquals(UploadOutcome.Failed(UploadStatus.WrongToken, retry = false), u.up.run())
        assertEquals(4L, u.cursor)
    }

    @Test fun aClearedFileStartsTheCursorAgain() {
        val u = Up()
        u.cursor = 50
        u.lines += (1L..2L).map { line(sleepRead(), it)!! }
        assertEquals(UploadOutcome.Sent(2), u.up.run())
        assertEquals(2L, u.cursor)
    }

    @Test fun onlyWhileShareWatchDataIsOnAndTheBuildCanSend() {
        val off = Up(sharing = false).apply { lines += line(sleepRead())!! }
        assertEquals(UploadOutcome.NotConfigured, off.up.run())
        // On its own switch: "Share the app log" off does not hold it back.
        val noLog = Up(s = Store(enabled = false)).apply { lines += line(sleepRead())!! }
        assertEquals(UploadOutcome.Sent(1), noLog.up.run())
        val noToken = Up(s = Store(token = "")).apply { lines += line(sleepRead())!! }
        assertEquals(UploadOutcome.NotConfigured, noToken.up.run())
        assertEquals(0, off.server.tries + noToken.server.tries)
    }

    @Test fun turnedOffBetweenPartsTheNextPartDoesNotGo() {
        val u = Up()
        u.lines += (1L..30L).map { line(WatchDataTap.Read("lifelog", ByteArray(100_000), null), it)!! }
        val server = u.server
        var calls = 0
        val up = WatchDataUploader(u.s, { calls++ < 1 }, { u.lines }, { u.cursor }, { u.cursor = it }, { _, _ -> }, server::post)
        // On at the start, off by the first part: nothing goes.
        assertEquals(UploadOutcome.NotConfigured, up.run())
        assertEquals(0, server.tries)
        // On at the start and for the first part, off before the second: one part went, no more.
        calls = -1
        assertTrue(up.run() is UploadOutcome.Sent)
        assertEquals(1, server.tries)
    }

    @Test fun clearingTheKeptLinesKeepsTheNumbering() {
        val f = File(tmp(), "w.jsonl")
        val ring = WatchDataRing(f)
        repeat(3) { ring.append { seq -> line(sleepRead(), seq) } }
        ring.clear()
        assertTrue(ring.lines().isEmpty())
        ring.append { seq -> line(sleepRead(), seq) }
        assertEquals(listOf(4L), ring.lines().map { WatchDataLine.seqOf(it) })
    }

    @Test fun bigBacklogsGoInParts() {
        val big = (1L..30L).map { line(WatchDataTap.Read("lifelog", ByteArray(20_000), null), it)!! }
        val (part, last) = WatchDataUploader.next(big, 0, 100_000)
        assertTrue(part.size in 1..29)
        assertEquals(part.size.toLong(), last)
        assertEquals(30 - part.size, WatchDataUploader.next(big, last, 10_000_000).first.size)
    }
}
