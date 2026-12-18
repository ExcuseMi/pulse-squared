package io.github.excusemi.pulsesquared.providers.builtin.email

import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A poll against the fake server: the first look only notes the newest UID, then only new UIDs are fetched; a changed
 * UIDVALIDITY starts again without replaying; read, old and too many messages are not handed on; the rules match;
 * the fact counts unread mail from important senders; and no command that writes is ever sent.
 */
class EmailPollerTest {
    private val now = 1_796_199_243_000L + 60_000
    private val server = FakeImapServer()
    private val senders = EmailRule("r1", RuleKind.SENDERS, values = listOf("boss@example.org", "school.example"))
    private val subject = EmailRule("r2", RuleKind.SUBJECT, values = listOf("invoice", "alarm"))
    private val folder = EmailRule("r3", RuleKind.FOLDER, folder = "Work")
    private val account = EmailAccount("a1", "Work", EmailPreset.GMAIL, "imap.gmail.com", user = "ann@example.org", password = "abcd efgh ijkl mnop",
        rules = listOf(EmailRule.inbox(), senders, subject, folder))
    private val all = account.rules.map { it.id }.toSet()

    private fun poll(state: EmailState, wanted: Set<String> = all, fact: Boolean = false) = EmailPoller.poll(account, state, server, now, wanted, fact)

    /** No command that could change the mailbox, and every FETCH peeks. */
    private fun assertReadOnly() {
        val cmds = server.received.map { it.substringAfter(' ').uppercase() }
        ImapClient.FORBIDDEN.forEach { f -> assertFalse("sent $f", cmds.any { it == f || it.startsWith("$f ") }) }
        assertTrue(cmds.filter { it.startsWith("UID FETCH") && "HEADER" in it }.all { "BODY.PEEK[" in it })
        assertFalse(cmds.any { "BODY[" in it || "RFC822" in it })
        assertFalse(cmds.any { it.startsWith("SELECT") })
    }

    @Test fun theFirstLookStartsAtTheNewestAndThenOnlyNewMailComes() {
        server.add("INBOX", 10, "Old <old@example.org>", "old news")
        val first = poll(EmailState())
        assertTrue(first.hits.isEmpty())
        assertEquals(FolderState(1, 10), first.state.folders["INBOX"])
        assertEquals(FolderState(9, 0), first.state.folders["Work"])

        server.add("INBOX", 11, "\"The Boss\" <boss@example.org>", "Lunch?")
        server.add("INBOX", 12, "Shop <noreply@shop.example>", "Your invoice 42")
        server.add("INBOX", 13, "Teacher <t@mail.school.example>", "Trip")
        server.add("Work", 1, "Colleague <c@example.org>", "Report")
        val second = poll(first.state)
        assertEquals(FolderState(1, 13), second.state.folders["INBOX"])
        assertEquals(FolderState(9, 1), second.state.folders["Work"])
        val byRule = second.hits.groupBy({ it.ruleId }, { it.message })
        assertEquals(listOf(11L, 12L, 13L).map { "email:a1:<m$it@example.org>" }, byRule.getValue(EmailRule.INBOX_ID).map { it.key })
        assertEquals(listOf("The Boss", "Teacher"), byRule.getValue("r1").map { it.title })
        assertEquals(listOf("Your invoice 42"), byRule.getValue("r2").map { it.text })
        assertEquals(listOf("Colleague"), byRule.getValue("r3").map { it.title })
        // The watch: app the account's name, title the sender, text the subject.
        val m = byRule.getValue("r1").first()
        assertEquals("Work", m.app)
        assertEquals("Lunch?", m.text)
        assertEquals(EmailPoller.KIND, m.kind)
        assertFalse("the reason never holds the subject", m.reason!!.contains("Lunch"))
        assertEquals(4, (second.outcome as EmailOutcome.Ok).new)

        // Nothing new: nothing fetched.
        server.received.clear()
        val third = poll(second.state)
        assertTrue(third.hits.isEmpty())
        assertFalse(server.received.any { it.contains("UID FETCH") })
        assertReadOnly()
    }

    @Test fun aNewUidValidityStartsAgainWithoutReplaying() {
        server.add("INBOX", 5, "a@example.org", "x")
        val first = poll(EmailState())
        server.folders.getValue("INBOX").uidValidity = 2
        server.add("INBOX", 6, "boss@example.org", "renumbered")
        val r = poll(first.state)
        assertTrue(r.hits.isEmpty())
        assertEquals(FolderState(2, 6), r.state.folders["INBOX"])
        assertEquals(listOf("INBOX"), (r.outcome as EmailOutcome.Ok).resets)
        assertTrue(EmailLog.poll(account, first.state, r.outcome, null)!!.contains("UIDVALIDITY"))
    }

    @Test fun withoutUidNextTheLastUidIsAsked() {
        server.noUidNext = true
        server.add("INBOX", 40, "a@example.org", "x")
        val r = poll(EmailState(), setOf(EmailRule.INBOX_ID))
        assertEquals(FolderState(1, 40), r.state.folders["INBOX"])
        assertTrue(server.received.any { it.endsWith("UID FETCH * (UID)") })
        server.add("INBOX", 41, "a@example.org", "y")
        assertEquals(1, poll(r.state, setOf(EmailRule.INBOX_ID)).hits.size)
        assertReadOnly()
    }

    @Test fun readOldAndTooManyAreNotHandedOn() {
        val first = poll(EmailState(), setOf(EmailRule.INBOX_ID))
        server.add("INBOX", 1, "a@example.org", "read on the laptop", seen = true)
        server.add("INBOX", 2, "a@example.org", "moved in from 2019", date = "Mon, 1 Jul 2019 10:00:00 +0000")
        val r = poll(first.state, setOf(EmailRule.INBOX_ID))
        assertTrue(r.hits.isEmpty())
        val o = r.outcome as EmailOutcome.Ok
        assertEquals(1, o.seen)
        assertEquals(1, o.old)

        (3L..30L).forEach { server.add("INBOX", it, "a@example.org", "bulk $it") }
        val bulk = poll(r.state, setOf(EmailRule.INBOX_ID))
        assertEquals(EmailPoller.MAX_NEW, bulk.hits.size)
        assertEquals(8, (bulk.outcome as EmailOutcome.Ok).skipped)
        assertEquals("the newest are kept", "bulk 30", bulk.hits.last().message.text)
        assertEquals(30L, bulk.state.folders.getValue("INBOX").lastUid)
    }

    @Test fun onlyTheFoldersOfRulesThatAreOnAreOpened() {
        val r = poll(EmailState(), setOf("r3"))
        assertEquals(setOf("Work"), r.state.folders.keys)
        assertFalse(server.received.any { it.contains("EXAMINE \"INBOX\"") })
        // A folder that went: noted, the others go on.
        val gone = account.copy(rules = listOf(folder.copy(folder = "Gone"), EmailRule.inbox()))
        val r2 = EmailPoller.poll(gone, EmailState(), server, now, setOf("r3", EmailRule.INBOX_ID), false)
        assertEquals(listOf("Gone"), (r2.outcome as EmailOutcome.Ok).missing)
        assertEquals(setOf("INBOX"), r2.state.folders.keys)
    }

    @Test fun theFactCountsUnreadMailFromImportantSenders() {
        server.add("INBOX", 1, "boss@example.org", "read", seen = true)
        server.add("INBOX", 2, "someone@example.org", "unread, not important")
        val no = poll(EmailState(), emptySet(), fact = true)
        assertEquals(false, no.unreadImportant)
        assertEquals(0, no.state.unreadImportant)
        server.add("INBOX", 3, "Head <head@school.example>", "unread and important")
        val yes = poll(no.state, emptySet(), fact = true)
        assertEquals(true, yes.unreadImportant)
        assertEquals(1, yes.state.unreadImportant)
        assertNull("not asked: unknown", poll(yes.state, emptySet(), fact = false).unreadImportant)
        assertReadOnly()
    }

    @Test fun failuresAreOutcomesAndKeepTheState() {
        val first = poll(EmailState())
        server.password = "changed"
        val auth = poll(first.state)
        assertTrue(auth.outcome is EmailOutcome.AuthFailed)
        assertEquals(first.state.folders, auth.state.folders)
        assertEquals("auth", auth.state.lastError)
        assertTrue(EmailLog.poll(account, first.state, auth.outcome, null)!!.contains("refused the sign-in"))
        assertNull("the same failure is logged once", EmailLog.poll(account, auth.state, auth.outcome, null))

        server.refuseConnect = UnknownHostException("imap.gmail.com")
        val net = poll(first.state)
        assertEquals(EmailOutcome.NoConnection("UnknownHostException"), net.outcome)
        assertEquals(EmailOutcome.Invalid("app password"), EmailPoller.poll(account.copy(password = null), EmailState(), server, now, all, false).outcome)
    }

    @Test fun noLogLineHoldsTheUserPasswordOrASubject() {
        val first = poll(EmailState())
        server.add("INBOX", 1, "boss@example.org", "Secret project")
        val r = poll(first.state)
        val lines = listOfNotNull(EmailLog.poll(account, first.state, r.outcome, 1), EmailLog.test(account, EmailPoller.test(account, server)),
            EmailLog.instantOn(account), EmailLog.failure(EmailLog.label(account), EmailOutcome.AuthFailed("x")))
        lines.forEach { l ->
            assertFalse(l, "ann@example.org" in l || "abcd efgh" in l || "Secret project" in l || "boss@" in l)
        }
        assertTrue(lines.first().startsWith("Email imap.gmail.com Work: 1 new"))
    }

    @Test fun theConnectionTestListsSelectableFoldersInboxFirst() {
        val t = EmailPoller.test(account, server) as EmailTest.Ok
        assertEquals("INBOX", t.folders.first().raw)
        assertTrue(t.folders.any { it.raw == "[Gmail]/All Mail" })
        assertFalse(t.folders.any { it.raw == "[Gmail]" })
        assertTrue(t.idle)
        assertEquals("Entwürfe", t.folders.first { it.raw == "Entw&APw-rfe" }.name)
    }

    @Test fun idleWakesOnNewMailAndStops() {
        server.idleEvents += "* 3 EXISTS"
        val stop = IdleStop()
        var changes = 0
        val log = mutableListOf<String>()
        EmailIdle(account, server, 60_000, { log += it }, sleep = { stop.stop() }) {
            changes++
            stop.stop()
        }.run(stop)
        assertEquals(1, changes)
        assertTrue(server.received.any { it.endsWith(" IDLE") })
        assertTrue("IDLE is ended with DONE", server.received.contains("DONE"))
        assertTrue(server.received.any { it.contains("EXAMINE \"INBOX\"") })
        assertReadOnly()
        assertTrue(log.first().contains("instant on"))
    }

    @Test fun idleEndsWhenTheServerHasNone() {
        server.capabilities = "IMAP4rev1 AUTH=PLAIN"
        val log = mutableListOf<String>()
        EmailIdle(account, server, 60_000, { log += it }, sleep = {}) {}.run(IdleStop())
        assertTrue(log.last().contains("has no IDLE"))
    }

    @Test fun rulesMatchAddressesDomainsAndWords() {
        assertTrue(EmailRules.senderMatches(listOf("Boss@Example.org"), "boss@example.org"))
        assertTrue(EmailRules.senderMatches(listOf("example.org"), "x@mail.example.org"))
        assertTrue(EmailRules.senderMatches(listOf("@example.org"), "x@example.org"))
        assertFalse(EmailRules.senderMatches(listOf("example.org"), "x@notexample.org"))
        assertFalse(EmailRules.senderMatches(listOf(""), "x@example.org"))
        assertTrue(EmailRules.subjectMatches(listOf("Invoice"), "Your INVOICE is ready"))
        assertFalse(EmailRules.subjectMatches(emptyList(), "anything"))
        assertEquals(listOf("a@x.org", "y.org", "b@z"), EmailRules.split("a@x.org, y.org; b@z,,a@x.org"))
    }

    // The server's own words in a refused sign-in can hold the address: the log line hides it.
    @Test fun aRefusedSignInLineHidesTheAddress() {
        val line = EmailLog.failure("mail", EmailOutcome.AuthFailed("[AUTHENTICATIONFAILED] invalid credentials for sam@example.org"))
        assertFalse(line, "sam@example.org" in line)
        assertTrue(line, line.contains("invalid credentials for <address>"))
    }
}
