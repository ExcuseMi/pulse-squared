package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.ui.settings.AppLogModel
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A crash lands in the App log (kept on the phone) before the process ends, and the next start tells it once in Recent. */
class CrashLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val before = Thread.getDefaultUncaughtExceptionHandler()
    private var passedOn: Throwable? = null

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        Thread.setDefaultUncaughtExceptionHandler { _, e -> passedOn = e }
    }

    @After fun reset() {
        Thread.setDefaultUncaughtExceptionHandler(before)
        Events.clear()
        Events.sink = { AppLog.eventLine(it) }
    }

    private val at = LocalDateTime.of(2026, 11, 25, 19, 34, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun crash(e: Throwable) {
        CrashLog.install(tmp.root, "9.8.7", clock = { at })
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), e)
    }

    @Test fun aThrownExceptionLandsInTheAppLogWithVersionTimeAndTrace() {
        val e = IllegalStateException("boom", RuntimeException("inner"))
        crash(e)
        val lines = CrashLog.lines(tmp.root)
        assertTrue(lines.first(), lines.first().startsWith("2026-11-25 19:34:05.000"))
        assertTrue(lines.any { "stopped unexpectedly (app 9.8.7" in it })
        assertTrue(lines.any { "java.lang.IllegalStateException: boom" in it })
        assertTrue(lines.any { "at io.github.excusemi.pulsesquared.log.CrashLogTest" in it })
        assertTrue(lines.any { "Caused by: java.lang.RuntimeException: inner" in it })
        // The process still ends the usual way: the handler that was there gets the exception.
        assertEquals(e, passedOn)
        // The App log screen and Share read it as the app's own lines.
        val model = AppLogModel { CrashLog.merge(emptyList(), lines) }
        model.load()
        val shown = model.page(LogSource.App, showRaw = false, limit = 500)
        assertTrue(shown.any { "IllegalStateException: boom" in it.line.text })
    }

    @Test fun theNextStartTellsItOnceInRecent() {
        crash(IllegalStateException("boom"))
        CrashLog.announce(tmp.root, ZoneId.systemDefault(), Locale.UK)
        CrashLog.announce(tmp.root, ZoneId.systemDefault(), Locale.UK)
        val rows = Events.query().filter { it.kind == EventKind.APP_ERROR_RECEIVED }
        assertEquals(1, rows.size)
        assertEquals("Pulse Squared stopped unexpectedly at 19:34 (see App log)", EventText.line(rows.single()))
        // The lines stay for the App log after it was told.
        assertTrue(CrashLog.lines(tmp.root).isNotEmpty())
    }

    @Test fun noCrashNoRow() {
        CrashLog.announce(tmp.root)
        assertTrue(Events.query().isEmpty())
    }

    @Test fun aSecretInTheMessageIsRedacted() {
        crash(IllegalStateException("posting to https://h.example/api?token=abc123 failed"))
        assertFalse(CrashLog.lines(tmp.root).any { "abc123" in it })
    }

    @Test fun keptLinesAreBounded() {
        repeat(30) { CrashLog.record(tmp.root, "9.8.7", "main", IllegalStateException("boom $it"), at) }
        assertTrue(CrashLog.lines(tmp.root).size <= CrashLog.KEEP_LINES)
        assertTrue(CrashLog.lines(tmp.root).any { "boom 29" in it })
    }

    @Test fun crashLinesJoinLogcatByTime() {
        val logcat = listOf("2026-11-25 19:00:00.000  1  2 I App: before", "2026-11-25 20:00:00.000  1  2 I App: after")
        val crash = listOf("2026-11-25 19:34:05.000  0  0 E App: crash")
        assertEquals(listOf(logcat[0], crash[0], logcat[1]), CrashLog.merge(logcat, crash))
    }

    /** Review 12-18 05-M5: the uploaded log gets the crash by class only; the phone's own crash file keeps the messages. */
    @Test fun theUploadedLogHasNoExceptionMessages() {
        val store = LogStore(tmp.newFolder("applog"))
        LogStore.current = store
        try {
            CrashLog.record(tmp.root, "9.8.7", "main", NumberFormatException("For input string: \"+32470123456\""), at)
        } finally { LogStore.current = null }
        val uploaded = store.since(0).joinToString("\n") { it.toString() }
        assertTrue(uploaded, "java.lang.NumberFormatException" in uploaded)
        assertFalse(uploaded, "470123456" in uploaded || "For input string" in uploaded)
        assertTrue(CrashLog.lines(tmp.root).any { "For input string" in it })
    }

    @Test fun theEventsThatWaitedAreWrittenBeforeTheProcessEnds() {
        val file = java.io.File(tmp.root, "events/events.jsonl")
        val writer = io.github.excusemi.pulsesquared.events.HandWriter()
        try {
            Events.install(file, writer)
            val id = Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, io.github.excusemi.pulsesquared.events.Actor.app(), watch = "")!!.id
            assertFalse("it waits", file.exists())
            // Android's handler ends the process: the file has the event by then.
            var atTheEnd = false
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> atTheEnd = file.exists() && id in file.readText() }
            crash(IllegalStateException("boom"))
            assertTrue(atTheEnd)
        } finally {
            Events.install(null, Executor { it.run() })
            writer.shutdownNow()
        }
    }
}
