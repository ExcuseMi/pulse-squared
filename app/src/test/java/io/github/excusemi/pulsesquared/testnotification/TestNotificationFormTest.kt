package io.github.excusemi.pulsesquared.testnotification

import java.time.LocalDateTime
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TestNotificationFormTest {
    private val form = TestNotificationForm(NotificationType.EMAIL, "App", "Title", "Text", "Short", "20261201T083005")

    @Test
    fun buildsTheNotificationFromTheForm() {
        val n = form.build()
        assertEquals(NotificationType.EMAIL, n.type)
        assertEquals("20261201T083005", n.timestamp)
        // The title on the watch's first line, the text on its second; nothing is left for the detail view.
        assertEquals(listOf("Title", "Text", ""), listOf(n.app, n.title, n.text))
        // Sent with its type in words: each in a field of its own; the text on the second line when there is no title.
        assertEquals(listOf("Title", "Email", "Text"), form.copy(typeName = "Email").build().let { listOf(it.app, it.title, it.text) })
        assertEquals(listOf("Text", "08:30", ""), form.copy(typeName = "Email", title = " ").build().let { listOf(it.app, it.title, it.text) })
        assertEquals(listOf("App", "08:30"), form.copy(title = "", text = "").build().let { listOf(it.app, it.title) })
        assertEquals("Short", n.shortText)
        assertNull(form.problem)
    }

    @Test
    fun bytesCountTheUtf8Bytes() {
        assertEquals(4, TestNotificationForm.bytes("Test"))
        assertEquals(2, TestNotificationForm.bytes("é"))
        assertEquals(4, TestNotificationForm.bytes("😀"))
    }

    @Test
    fun theTextsOverTheLimitsAreCutLikeAPhoneNotification() {
        val n = form.copy(text = "a".repeat(300), shortText = "b".repeat(50)).build()
        assertEquals(TestNotificationForm.SHORT_TEXT_MAX, n.shortText.length)
        assertEquals(TestNotificationForm.COMBINED_MAX - TestNotificationForm.SHORT_TEXT_MAX, n.text.length)
        assertEquals(TestNotificationForm.TEXT_MAX, form.copy(text = "a".repeat(300), shortText = "").build().text.length)
    }

    @Test
    fun theTimeIsTheFrameTime() {
        assertEquals("20260105T070809", TestNotificationForm.now(LocalDateTime.of(2026, 1, 5, 7, 8, 9)))
        assertTrue(TestNotificationForm.timeOk("20261201T183005"))
        assertFalse(TestNotificationForm.timeOk("20261301T183005"))
        assertFalse(TestNotificationForm.timeOk("20260230T183005"))
        assertFalse(TestNotificationForm.timeOk("20261201 183005"))
        assertFalse(TestNotificationForm.timeOk("2026120T183005"))
        assertEquals(TestNotificationForm.Problem.BAD_TIME, form.copy(timestamp = "now").problem)
    }

    @Test
    fun aNameOrTitleOverTheFrameLimitStopsTheSend() {
        assertEquals(TestNotificationForm.Problem.APP_TOO_LONG, form.copy(app = "a".repeat(256)).problem)
        assertEquals(TestNotificationForm.Problem.TITLE_TOO_LONG, form.copy(title = "é".repeat(128)).problem)
        assertNull(form.copy(title = "a".repeat(255)).problem)
    }

    @Test
    fun theLogLineHasTheTypeAndOutcomeButNoText() {
        assertEquals("Test notification (EMAIL, pattern normal): sent", TestNotificationForm.logLine(NotificationType.EMAIL, TestResult.Sent))
        assertEquals("Test notification (EMAIL, pattern normal): sent", TestNotificationForm.logLine(NotificationType.EMAIL, TestResult.Sent, "own:ab12"))
        assertEquals("normal", form.pattern)
        assertEquals("Test notification (MESSAGE, pattern normal): not delivered (the write to the watch failed)",
            TestNotificationForm.logLine(NotificationType.MESSAGE, TestResult.of(NotificationSender.Outcome.WRITE_FAILED)))
        assertEquals(TestResult.NotDelivered(null), TestResult.of(null))
        assertTrue(TestNotificationForm.logLine(NotificationType.GENERIC, TestResult.NotConnected).contains("no watch connected"))
    }
}
