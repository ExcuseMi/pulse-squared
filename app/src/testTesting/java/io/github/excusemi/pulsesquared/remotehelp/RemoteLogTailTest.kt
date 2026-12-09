package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.logupload.LogCursor
import io.github.excusemi.pulsesquared.logupload.UploadSettings
import io.github.excusemi.pulsesquared.logupload.UploadStatus
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLogTailTest {
    private fun parse(json: String) = RemoteLogTail.parse(JsonParser.parseString(json).asJsonObject)

    private val settings = object : UploadSettings {
        override val enabled = true
        override val address = "https://logs.example.org/x/logs"
        override val token = "s3cr3t-token-value"
        override val deviceId = "abcd1234"
        override var cursor: LogCursor? = null
        override fun saveStatus(status: UploadStatus, atMs: Long) = Unit
    }

    private val now = LocalDateTime.of(2026, 11, 27, 12, 0, 0)

    private fun line(time: String, tag: String, text: String) = "2026-11-27 $time.000  1234  1250 I $tag: $text"

    @Test fun theArgumentsHaveTheirDefaultsAndLimits() {
        assertEquals(RemoteLogTail.Args(200, null, null), parse("{}").getOrThrow())
        assertEquals(RemoteLogTail.Args(2000, "watch", RemoteLogTail.Since.Seconds(90)), parse("""{"lines":2000,"grep":"watch","since":90}""").getOrThrow())
        assertEquals(RemoteLogTail.Args(5, null, RemoteLogTail.Since.Seconds(30)), parse("""{"lines":"5","since":"30"}""").getOrThrow())
        assertEquals(RemoteLogTail.Since.At(LocalTime.of(9, 5, 7)), parse("""{"since":"09:05:07"}""").getOrThrow().since)
        assertEquals(RemoteLogTail.Since.At(LocalTime.of(9, 5)), parse("""{"since":"9:05"}""").getOrThrow().since)
        assertEquals(null, parse("""{"grep":""}""").getOrThrow().grep)
        listOf("""{"lines":0}""", """{"lines":2001}""", """{"lines":"many"}""", """{"grep":5}""", """{"since":0}""", """{"since":"25:00"}""",
            """{"since":"yesterday"}""", """{"since":[1]}""", """{"grep":"${"x".repeat(201)}"}""")
            .forEach { assertTrue(it, parse(it).isFailure) }
    }

    @Test fun logTailIsACommandKindAndQuiet() {
        assertTrue(RemoteLogTail.KIND in RemoteGate.KINDS)
        assertTrue(RemoteLogTail.KIND in RemoteGate.QUIET_KINDS)
        assertFalse(RemoteLogTail.KIND in RemoteGate.UI_KINDS)
    }

    @Test fun linesAreMaskedLikeTheUpload() {
        val all = listOf(
            line("11:00:00", "Watch", "connected to AA:BB:CC:DD:06:3D"),
            line("11:00:01", "App", "posting to https://logs.example.org/x/logs with s3cr3t-token-value"),
            line("11:00:02", "Home Assistant", "reached 192.168.1.20"),
            line("11:00:03", "SomeSystemTag", "not one of ours"),
            "a line without a stamp",
        )
        val t = RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, null, null), now)
        assertEquals(3, t.lines.size)
        assertTrue(t.lines[0], t.lines[0].endsWith("connected to xx:xx:xx:xx:06:3D"))
        assertFalse(t.text, t.text.contains("s3cr3t-token-value"))
        assertFalse(t.text, t.text.contains("logs.example.org"))
        assertFalse(t.text, t.text.contains("192.168.1.20"))
        assertFalse(t.text, t.text.contains("not one of ours"))
    }

    @Test fun grepLooksAtTheMaskedTextAndIgnoresCase() {
        val all = listOf(line("11:00:00", "Watch", "connected to AA:BB:CC:DD:06:3D"), line("11:00:01", "App", "Upload done"))
        assertEquals(1, RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, "UPLOAD", null), now).lines.size)
        // What the mask hides cannot be searched for.
        assertTrue(RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, "AA:BB", null), now).lines.isEmpty())
        assertEquals(1, RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, "06:3d", null), now).lines.size)
    }

    @Test fun theNewestLinesUpToTheLimit() {
        val all = (0 until 50).map { line("11:%02d:00".format(it), "App", "line $it") }
        val t = RemoteLogTail.select(all, settings, RemoteLogTail.Args(10, null, null), now)
        assertEquals(10, t.lines.size)
        assertTrue(t.lines.first().endsWith("line 40"))
        assertTrue(t.lines.last().endsWith("line 49"))
        assertEquals("10 lines of 50 matching", t.summary)
        assertEquals("no matching lines", RemoteLogTail.select(all, settings, RemoteLogTail.Args(10, "nothing", null), now).summary)
    }

    @Test fun aLongAnswerKeepsItsNewestLines() {
        val big = "y".repeat(1000)
        val all = (0 until 600).map { line("11:%02d:%02d".format(it / 60, it % 60), "App", "$it $big") }
        val t = RemoteLogTail.select(all, settings, RemoteLogTail.Args(2000, null, null), now)
        assertTrue(t.cut)
        assertTrue(t.text.length <= RemoteLogTail.MAX_CHARS)
        assertTrue(t.lines.last().contains(" 599 "))
    }

    @Test fun sinceIsSecondsBackOrAPhoneTime() {
        val all = listOf(line("10:00:00", "App", "early"), line("11:59:00", "App", "late"))
        assertEquals(listOf("late"), RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, null, RemoteLogTail.Since.Seconds(120)), now).lines.map { it.substringAfterLast(": ") })
        assertEquals(2, RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, null, RemoteLogTail.Since.At(LocalTime.of(10, 0))), now).lines.size)
        assertEquals(1, RemoteLogTail.select(all, settings, RemoteLogTail.Args(200, null, RemoteLogTail.Since.At(LocalTime.of(10, 0, 1))), now).lines.size)
        // A time still to come today is yesterday's.
        assertEquals("2026-11-26 13:00:00.000", RemoteLogTail.from(RemoteLogTail.Since.At(LocalTime.of(13, 0)), now))
    }
}
