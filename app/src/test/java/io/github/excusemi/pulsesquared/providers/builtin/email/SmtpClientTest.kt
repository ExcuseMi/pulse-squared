package io.github.excusemi.pulsesquared.providers.builtin.email

import io.github.excusemi.pulsesquared.messages.OutMessage
import io.github.excusemi.pulsesquared.messages.SendFailure
import io.github.excusemi.pulsesquared.messages.SendResult
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sending over SMTP against a fake server: TLS, the sign-in, the recipients, the message, and every failure in words. */
class SmtpClientTest {
    private val now = ZonedDateTime.of(2026, 12, 3, 9, 14, 3, 0, ZoneId.of("Europe/Amsterdam"))
    private val gmail = EmailAccount("a1", "Work", EmailPreset.GMAIL, "imap.gmail.com", user = "ann@example.org", password = "abcd efgh ijkl mnop")
    private val outlook = gmail.copy(preset = EmailPreset.OUTLOOK, host = "outlook.office365.com")
    private val msg = OutMessage(listOf("bob@example.org", "carl@example.net"), "Help", "I pressed the button.\n.A line with a dot\nÄnd UTF-8 ✓")

    @Test fun eachPresetHasItsSendingServer() {
        assertEquals(SmtpServer("smtp.gmail.com", 465, SmtpSecurity.TLS), EmailPreset.GMAIL.smtp)
        assertEquals(SmtpServer("smtp-mail.outlook.com", 587, SmtpSecurity.STARTTLS), EmailPreset.OUTLOOK.smtp)
        assertEquals(SmtpServer("smtp.mail.me.com", 587, SmtpSecurity.STARTTLS), EmailPreset.ICLOUD.smtp)
        // A custom account: what is typed, 587 when no port, 465 is TLS at once; none typed: no sending.
        val custom = EmailAccount("c", preset = EmailPreset.CUSTOM, host = "imap.example.org")
        assertEquals(null, custom.smtp)
        assertEquals(SmtpServer("smtp.example.org", 587, SmtpSecurity.STARTTLS), custom.copy(smtpHost = " smtp.example.org ").smtp)
        assertEquals(SmtpServer("smtp.example.org", 465, SmtpSecurity.TLS), custom.copy(smtpHost = "smtp.example.org", smtpPort = 465).smtp)
    }

    @Test fun gmailSendsOverTlsAtOnceAndThe250CountsAsSent() {
        val server = FakeSmtpServer()
        assertEquals(SendResult.Sent, EmailSend.send(gmail, msg, server, now))
        assertEquals(SmtpServer("smtp.gmail.com", 465, SmtpSecurity.TLS), server.opened)
        assertFalse("no STARTTLS on an implicit TLS port", server.received.contains("STARTTLS"))
        assertTrue(server.received.contains("MAIL FROM:<ann@example.org>"))
        assertTrue(server.received.containsAll(listOf("RCPT TO:<bob@example.org>", "RCPT TO:<carl@example.net>")))
        val m = server.messages.single()
        assertTrue(m.contains("From: ann@example.org\r\n"))
        assertTrue(m.contains("To: bob@example.org, carl@example.net\r\n"))
        assertTrue(m.contains("Subject: Help\r\n"))
        assertTrue(m.contains("Date: Thu, 3 Dec 2026 09:14:03 +0100\r\n"))
        assertTrue(m.contains("Content-Type: text/plain; charset=UTF-8\r\n"))
        // The text as base64 of UTF-8 with CRLF line ends (a line with a dot needs no stuffing then).
        val body = m.substringAfter("\r\n\r\n").replace("\r\n", "")
        assertEquals("I pressed the button.\r\n.A line with a dot\r\nÄnd UTF-8 ✓", String(Base64.getDecoder().decode(body), Charsets.UTF_8))
        assertEquals("QUIT", server.received.last())
    }

    @Test fun outlookStartsTlsBeforeTheSignInAndUsesLoginWhenPlainIsNotOffered() {
        val server = FakeSmtpServer(mechanisms = "LOGIN XOAUTH2")
        assertEquals(SendResult.Sent, EmailSend.send(outlook, msg, server, now))
        val r = server.received
        assertEquals(listOf("EHLO localhost", "STARTTLS", "EHLO localhost", "AUTH LOGIN"), r.take(4))
        // The password goes base64 after TLS only, never in the commands the client keeps.
        assertTrue(r.contains(Base64.getEncoder().encodeToString("abcd efgh ijkl mnop".toByteArray())))
    }

    @Test fun theSignInIsHiddenInWhatTheClientKeeps() {
        val server = FakeSmtpServer()
        val c = SmtpClient(server.open(EmailPreset.GMAIL.smtp!!))
        c.greet(); c.ehlo(); c.login("ann@example.org", "abcd efgh ijkl mnop")
        assertEquals(listOf("EHLO localhost", "AUTH PLAIN ***"), c.sent)
        assertFalse(c.sent.any { "abcd" in it || Base64.getEncoder().encodeToString("\u0000ann@example.org\u0000abcd efgh ijkl mnop".toByteArray()) in it })
    }

    @Test fun aServerWithoutStartTlsNeverGetsThePassword() {
        val server = FakeSmtpServer(offerStartTls = false)
        val r = EmailSend.send(outlook, msg, server, now) as SendResult.Failed
        assertEquals(SendFailure.SERVER, r.failure)
        assertTrue(r.detail, r.detail.contains("STARTTLS"))
        assertFalse(server.received.any { it.startsWith("AUTH") })
    }

    @Test fun aWrongPasswordIsPasswordRefused() {
        val r = EmailSend.send(gmail.copy(password = "wrong"), msg, FakeSmtpServer(), now) as SendResult.Failed
        assertEquals(SendFailure.AUTH, r.failure)
        assertTrue(r.detail.startsWith("AUTH 535"))
        val login = EmailSend.send(outlook.copy(password = "wrong"), msg, FakeSmtpServer(mechanisms = "LOGIN"), now) as SendResult.Failed
        assertEquals(SendFailure.AUTH, login.failure)
    }

    @Test fun aRefusedRecipientIsAddressRefusedWithoutTheAddressInTheWords() {
        val server = FakeSmtpServer(refused = mutableSetOf("carl@example.net"))
        val r = EmailSend.send(gmail, msg, server, now) as SendResult.Failed
        assertEquals(SendFailure.ADDRESS, r.failure)
        assertFalse(r.detail, r.detail.contains("carl@"))
        assertTrue(r.detail, r.detail.contains("<address>"))
        assertTrue("nothing is sent then", server.messages.isEmpty())
    }

    @Test fun noConnectionAndAServerErrorAndAnAccountNotComplete() {
        val down = FakeSmtpServer().apply { refuseConnect = java.net.UnknownHostException("smtp.gmail.com") }
        assertEquals(SendFailure.NO_NETWORK, (EmailSend.send(gmail, msg, down, now) as SendResult.Failed).failure)
        val busy = FakeSmtpServer(endReply = "451 4.3.0 Mail server temporarily rejected message")
        val r = EmailSend.send(gmail, msg, busy, now) as SendResult.Failed
        assertEquals(SendFailure.SERVER, r.failure)
        assertTrue(r.detail.contains("451"))
        assertEquals(SendFailure.SETUP, (EmailSend.send(gmail.copy(password = null), msg, FakeSmtpServer(), now) as SendResult.Failed).failure)
        assertEquals(SendFailure.SETUP, (EmailSend.send(EmailAccount("c", host = "imap.example.org", user = "u", password = "p"), msg, FakeSmtpServer(), now) as SendResult.Failed).failure)
    }

    @Test fun aSubjectThatIsNotAsciiIsAnEncodedWordAndNoHeaderTakesALineBreak() {
        assertEquals("Hulp nodig", MailText.header("Hulp nodig"))
        assertEquals("=?UTF-8?B?" + Base64.getEncoder().encodeToString("Hulp ✓".toByteArray()) + "?=", MailText.header("Hulp ✓"))
        assertEquals("a Bcc: x@y.z", MailText.header("a\r\nBcc: x@y.z"))
        assertEquals("x@y.zBcc:", SmtpClient.clean("x@y.z\r\nBcc:"))
    }

    @Test fun aDotAtTheStartOfALineIsDoubledInTheData() {
        val server = FakeSmtpServer()
        val c = SmtpClient(server.open(EmailPreset.GMAIL.smtp!!))
        c.greet(); c.ehlo(); c.login("ann@example.org", "abcd efgh ijkl mnop"); c.mailFrom("ann@example.org"); c.rcptTo("bob@example.org")
        c.data("Subject: x\r\n\r\n.one\r\ntwo")
        assertTrue(server.received.contains("..one"))
        assertEquals("Subject: x\r\n\r\n.one\r\ntwo\r\n", server.messages.single())
    }
}
