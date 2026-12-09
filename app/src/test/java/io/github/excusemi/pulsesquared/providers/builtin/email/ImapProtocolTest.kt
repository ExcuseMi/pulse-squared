package io.github.excusemi.pulsesquared.providers.builtin.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The IMAP reader on recorded server replies (Gmail, Outlook and Dovecot shapes, addresses made up), the header
 * decoding, modified UTF-7 folder names, and the client's read-only guard.
 */
class ImapProtocolTest {
    private fun resp(s: String) = ImapResponse(s.toByteArray(Charsets.UTF_8))

    /** A wire that replays [lines] (CRLF-joined, literals inline) and keeps what the client wrote. */
    private class Replay(text: String) : ImapWire {
        private val b = text.replace(Regex("(?<!\r)\n"), "\r\n").toByteArray(Charsets.UTF_8)
        private var pos = 0
        val written = mutableListOf<String>()
        override fun write(line: String) { written += line }
        override fun readLine(): ByteArray? {
            if (pos >= b.size) return null
            val start = pos
            while (pos < b.size - 1 && !(b[pos] == '\r'.code.toByte() && b[pos + 1] == '\n'.code.toByte())) pos++
            return b.copyOfRange(start, pos).also { pos += 2 }
        }
        override fun read(n: Int): ByteArray = b.copyOfRange(pos, pos + n).also { pos += n }
        override fun close() {}
    }

    @Test fun aGmailFetchWithTheHeaderAsALiteral() {
        val header = "From: =?UTF-8?Q?Ren=C3=A9e_de_Vries?= <renee@example.org>\r\nSubject: =?UTF-8?B?RmFjdHV1ciBkZWNlbWJlciDwn5Oo?=\r\nDate: Wed, 2 Dec 2026 09:14:03 +0100 (CET)\r\nMessage-ID: <abc@mail.example.org>\r\n\r\n"
        val size = header.toByteArray(Charsets.UTF_8).size
        val c = ImapClient(Replay("P1 OK done\n* 12 FETCH (UID 4021 FLAGS (\\Flagged) BODY[HEADER.FIELDS (FROM SUBJECT DATE MESSAGE-ID)] {$size}\n$header)\nP2 OK Success\n"))
        // P1 is the tag of a first command; the replay answers the next one with P2.
        runCatching { c.capability() }
        val got = c.fetchHeaders("4000:*").single()
        assertEquals(4021L, got.uid)
        assertFalse(got.seen)
        val h = MailHeaders.parse(got.header)
        assertEquals("Renée de Vries", h.from?.name)
        assertEquals("renee@example.org", h.from?.address)
        assertEquals("Factuur december 📨", h.subject)
        assertEquals("<abc@mail.example.org>", h.messageId)
        assertEquals(1_796_199_243_000L, h.dateMs)
    }

    @Test fun flagsFirstAndAQuotedHeaderAreReadToo() {
        val r = resp("* 3 FETCH (FLAGS (\\Seen \$Junk) UID 77 BODY[HEADER.FIELDS (FROM)] \"From: bob@example.org\\r\\n\")")
        val f = ImapRead.fetched(r)!!
        assertEquals(77L, f.uid)
        assertTrue(f.seen)
        // A FETCH that only tells new flags (IDLE) has no UID: skipped.
        assertNull(ImapRead.fetched(resp("* 3 FETCH (FLAGS (\\Seen))")))
    }

    @Test fun examineCodesAndSearch() {
        val ex = ImapRead.examine(listOf(
            resp("* FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)"),
            resp("* OK [PERMANENTFLAGS ()] Read-only mailbox."),
            resp("* 172 EXISTS"),
            resp("* OK [UIDVALIDITY 3857529045] UIDs valid"),
            resp("* OK [UIDNEXT 4392] Predicted next UID"),
        ))
        assertEquals(ImapExamine(172, 3857529045L, 4392L), ex)
        assertEquals(listOf(2L, 84L, 882L), ImapRead.search(listOf(resp("* SEARCH 2 84 882"))))
        assertEquals(emptyList<Long>(), ImapRead.search(listOf(resp("* SEARCH"))))
        assertEquals(setOf("IMAP4REV1", "IDLE", "AUTH=PLAIN"), ImapRead.capabilities(listOf(resp("* OK [CAPABILITY IMAP4rev1 IDLE AUTH=PLAIN] Dovecot ready."))))
    }

    @Test fun listNamesQuotedLiteralAndUtf7() {
        val c = ImapClient(Replay("* LIST (\\HasNoChildren) \"/\" \"INBOX\"\n* LIST (\\HasNoChildren) \"/\" {16}\n[Gmail]/All Mail\n* LIST (\\Noselect \\HasChildren) \".\" \"Entw&APw-rfe\"\n* LIST (\\HasNoChildren) NIL Archive\nP1 OK LIST completed\n"))
        val folders = c.list()
        assertEquals(listOf("INBOX", "[Gmail]/All Mail", "Entw&APw-rfe", "Archive"), folders.map { it.raw })
        assertEquals("Entwürfe", folders[2].name)
        assertFalse(folders[2].selectable)
        assertTrue(folders[1].selectable)
    }

    @Test fun modifiedUtf7BothWays() {
        listOf("INBOX", "Entwürfe", "Boîte d'envoi", "日本語", "A&B", "[Gmail]/Alle berichten").forEach {
            assertEquals(it, ModifiedUtf7.decode(ModifiedUtf7.encode(it)))
        }
        assertEquals("Entw&APw-rfe", ModifiedUtf7.encode("Entwürfe"))
        assertEquals("A&-B", ModifiedUtf7.encode("A&B"))
    }

    @Test fun senderFormsAndEncodedWords() {
        assertEquals(MailAddress("Ann de Vries", "ann@example.org"), MailHeaders.address("\"Ann de Vries\" <Ann@Example.org>"))
        assertEquals(MailAddress("Ann", "ann@example.org"), MailHeaders.address("Ann <ann@example.org>"))
        assertEquals(MailAddress(null, "ann@example.org"), MailHeaders.address("ann@example.org"))
        assertEquals(MailAddress("Ann", "ann@example.org"), MailHeaders.address("ann@example.org (Ann)"))
        assertEquals("Café crème", MailHeaders.decodeWords("=?ISO-8859-1?Q?Caf=E9?= =?ISO-8859-1?Q?_cr=E8me?="))
        assertEquals("plain", MailHeaders.decodeWords("plain"))
        // Folded lines are joined.
        val h = MailHeaders.parse("Subject: a long\r\n subject\r\nFrom: x@y.org\r\n\r\n".toByteArray())
        assertEquals("a long subject", h.subject)
        // 8-bit Latin-1 header bytes do not break.
        assertEquals("Grüße", MailHeaders.parse(byteArrayOf(*"Subject: Gr".toByteArray(), 0xfc.toByte(), 0xdf.toByte(), *"e\r\n".toByteArray())).subject)
    }

    @Test fun theGuardRefusesEverythingThatWrites() {
        listOf("STORE 1 +FLAGS (\\Seen)", "UID STORE 5 +FLAGS (\\Seen)", "SELECT INBOX", "COPY 1 Trash", "UID MOVE 3 Archive", "EXPUNGE", "APPEND INBOX {3}",
            "DELETE Work", "CREATE X", "UID FETCH 1:* (BODY[HEADER])", "UID FETCH 1 (RFC822)", "UID FETCH 1 (BODY[])", "UID FETCH 1 (RFC822.HEADER)").forEach { cmd ->
            try { ImapClient.check(cmd); fail("allowed: $cmd") } catch (e: ImapException) { assertEquals(ImapException.Kind.READ_ONLY, e.kind) }
        }
        listOf("EXAMINE \"INBOX\"", "UID FETCH 5:* (UID FLAGS BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE MESSAGE-ID)])", "UID SEARCH UNSEEN", "LIST \"\" \"*\"", "IDLE", "LOGOUT",
            "UID FETCH * (UID)").forEach(ImapClient::check)
    }

    @Test fun aPasswordWithQuotesIsQuotedAndNeverInTheSentList() {
        val w = Replay("P1 OK LOGIN completed\n")
        val c = ImapClient(w)
        c.login("ann@example.org", "p\"a\\ss")
        assertEquals("P1 LOGIN \"ann@example.org\" \"p\\\"a\\\\ss\"", w.written.single())
        assertEquals(listOf("LOGIN *** ***"), c.sent)
    }

    @Test fun aRefusedLoginIsAnAuthFailure() {
        val c = ImapClient(Replay("P1 NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)\n"))
        try { c.login("a", "b"); fail() } catch (e: ImapException) {
            assertEquals(ImapException.Kind.AUTH, e.kind)
            assertFalse("b" in e.message.orEmpty().split(' '))
        }
    }
}
