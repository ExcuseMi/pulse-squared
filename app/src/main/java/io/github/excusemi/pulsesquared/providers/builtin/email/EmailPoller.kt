package io.github.excusemi.pulsesquared.providers.builtin.email

import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import java.io.IOException

/**
 * One poll of one account, pure apart from the [ImapConnector]: sign in, EXAMINE each folder a wanted rule looks at,
 * fetch the headers of the UIDs above the last one seen, match them to the rules, and work out the fact "unread mail
 * from important senders". UIDVALIDITY aware: a folder seen for the first time, or whose UIDVALIDITY changed, only
 * takes its newest UID as the start (nothing old is replayed). Read-only throughout ([ImapClient]).
 */
object EmailPoller {
    /** At most this many new messages per folder and poll; more (a folder filled at once) are skipped and counted. */
    const val MAX_NEW = 20
    /** A message new to a folder but older than this (moved in, imported) is not news. */
    const val MAX_AGE_MS = 24 * 3_600_000L
    /** The unread messages looked at for the fact, newest first. */
    const val UNREAD_LOOK = 50

    /** What is missing for a poll, in the log's words; null: nothing. */
    fun invalid(a: EmailAccount): String? = when {
        a.host.isBlank() -> "server"
        a.port !in 1..65535 -> "port"
        a.user.isNullOrBlank() -> "user"
        a.password.isNullOrEmpty() -> "app password"
        else -> null
    }

    /** Opens, signs in, runs [block], logs out. */
    fun <T> session(a: EmailAccount, connector: ImapConnector, block: (ImapClient) -> T): T {
        val client = ImapClient(connector.open(a.host.trim(), a.port))
        try {
            client.greet()
            if (client.capabilities.isEmpty()) client.capability()
            client.login(a.user!!.trim(), a.password!!)
            if ("IMAP4REV1" !in client.capabilities && "IMAP4REV2" !in client.capabilities) client.capability()
            val r = block(client)
            client.logout()
            return r
        } finally { client.close() }
    }

    /** A failure as an outcome; never the password (the client's messages hold none). */
    fun failure(e: Throwable): EmailOutcome = when {
        e is ImapException && e.kind == ImapException.Kind.AUTH -> EmailOutcome.AuthFailed(e.message.orEmpty().take(160))
        e is ImapException -> EmailOutcome.Failed(e.message.orEmpty().take(160))
        e is IOException -> EmailOutcome.NoConnection(e.javaClass.simpleName)
        else -> EmailOutcome.Failed(e.javaClass.simpleName)
    }

    /** Connection test for the account page: sign in and LIST. */
    fun test(a: EmailAccount, connector: ImapConnector): EmailTest {
        invalid(a)?.let { return EmailTest.Failed(EmailOutcome.Invalid(it)) }
        return try {
            session(a, connector) { c -> EmailTest.Ok(c.list().filter { it.selectable }.sortedWith(compareBy({ !it.raw.equals("INBOX", true) }, { it.name.lowercase() })), "IDLE" in c.capabilities) }
        } catch (e: Throwable) { EmailTest.Failed(failure(e)) }
    }

    /**
     * Polls [a]. [wanted]: the ids of the rules whose source is on somewhere (only their folders are opened);
     * [factWanted]: work out the unread-important fact (its senders rules' folders). Folders no wanted rule looks at
     * lose their state, so a rule turned on later starts fresh.
     */
    fun poll(a: EmailAccount, before: EmailState, connector: ImapConnector, now: Long, wanted: Set<String>, factWanted: Boolean): EmailPollResult {
        invalid(a)?.let { return EmailPollResult(emptyList(), before.copy(lastPollMs = now), EmailOutcome.Invalid(it), null) }
        val rules = a.rules.filter { it.id in wanted }
        val senders = a.rules.filter { it.kind == RuleKind.SENDERS }
        return try {
            session(a, connector) { c ->
                val folders = LinkedHashMap<String, FolderState>()
                val hits = mutableListOf<EmailHit>()
                var seen = 0; var old = 0; var skipped = 0
                val resets = mutableListOf<String>()
                val missing = mutableListOf<String>()
                for (folder in rules.map { it.folder }.distinct()) {
                    val ex = try { c.examine(folder) } catch (e: ImapException) {
                        if (e.kind != ImapException.Kind.NO_FOLDER) throw e
                        missing += folder
                        continue
                    }
                    val prior = before.folders[folder]
                    val validity = ex.uidValidity ?: 0L
                    if (prior == null || prior.uidValidity != validity) {
                        // First look or the server renumbered: start at the newest, replay nothing.
                        val last = ex.uidNext?.let { it - 1 } ?: if (ex.exists == 0) 0L else c.lastUid() ?: 0L
                        folders[folder] = FolderState(validity, last)
                        if (prior != null) resets += folder
                        continue
                    }
                    if (ex.exists == 0 || (ex.uidNext != null && ex.uidNext <= prior.lastUid + 1)) { folders[folder] = prior; continue }
                    val got = c.fetchHeaders("${prior.lastUid + 1}:*").filter { it.uid > prior.lastUid }.sortedBy { it.uid }
                    folders[folder] = FolderState(validity, maxOf(prior.lastUid, got.maxOfOrNull { it.uid } ?: prior.lastUid))
                    skipped += (got.size - MAX_NEW).coerceAtLeast(0)
                    for (m in got.takeLast(MAX_NEW)) {
                        val h = MailHeaders.parse(m.header)
                        if (m.seen) { seen++; continue }
                        if (h.dateMs != null && now - h.dateMs > MAX_AGE_MS) { old++; continue }
                        rules.filter { it.folder == folder && it.matches(h.from, h.subject) }.forEach { r ->
                            hits += EmailHit(r.id, message(a, r, folder, validity, m.uid, h))
                        }
                    }
                }
                val unread = if (factWanted && senders.isNotEmpty()) unreadImportant(c, senders) else null
                val outcome = EmailOutcome.Ok(hits.map { it.message.key }.distinct().size, seen, old, skipped, resets, missing)
                EmailPollResult(hits, EmailState(folders, null, now, now, unread), outcome, unread?.let { it > 0 })
            }
        } catch (e: Throwable) {
            val o = failure(e)
            EmailPollResult(emptyList(), before.copy(lastError = EmailLog.errorKey(o), lastPollMs = now), o, null)
        }
    }

    /** How many of the newest unread messages in the senders rules' folders come from one of their senders. */
    private fun unreadImportant(c: ImapClient, senders: List<EmailRule>): Int {
        var count = 0
        for ((folder, list) in senders.groupBy { it.folder }) {
            val uids = try { c.examine(folder); c.unseen() } catch (e: ImapException) { if (e.kind == ImapException.Kind.NO_FOLDER) continue else throw e }
            val look = uids.sorted().takeLast(UNREAD_LOOK)
            if (look.isEmpty()) continue
            count += c.fetchHeaders(look.joinToString(","), "FROM").count { m ->
                val from = MailHeaders.parse(m.header).from
                !m.seen && list.any { it.matches(from, "") }
            }
        }
        return count
    }

    /** The watch's message: app the account's name, title the sender, text the subject. Never logged. */
    fun message(a: EmailAccount, r: EmailRule, folder: String, validity: Long, uid: Long, h: MailHeader) = BuiltinMessage(
        title = h.from?.shown ?: "?",
        text = h.subject,
        key = "email:${a.id}:" + (h.messageId ?: "$folder/$validity/$uid"),
        kind = KIND,
        app = a.shown,
        reason = "new mail (${EmailLog.ruleWord(r.kind)})",
    )

    const val KIND = "email"
}
