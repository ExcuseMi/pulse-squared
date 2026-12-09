package io.github.excusemi.pulsesquared.providers.builtin.email

import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException

/**
 * A fake IMAP server behind an [ImapWire]: folders with UIDVALIDITY and messages (uid, flags, header), one user and app
 * password, the commands a read-only client needs, and IDLE (pushes [idleEvents], then times out like a quiet socket).
 * It answers in the shapes Gmail, Outlook and Dovecot use (header as a literal, codes in brackets). Every line the
 * client sends is in [received].
 */
class FakeImapServer(
    var user: String = "ann@example.org",
    var password: String = "abcd efgh ijkl mnop",
    var capabilities: String = "IMAP4rev1 UNSELECT IDLE NAMESPACE QUOTA ID XLIST CHILDREN X-GM-EXT-1 UIDPLUS AUTH=PLAIN",
    /** Leave out UIDNEXT in EXAMINE (some servers do). */
    var noUidNext: Boolean = false,
) : ImapConnector {
    class Msg(val uid: Long, val header: String, var flags: Set<String> = emptySet())
    class Folder(var uidValidity: Long, val messages: MutableList<Msg> = mutableListOf()) {
        val uidNext get() = (messages.maxOfOrNull { it.uid } ?: 0) + 1
    }

    val folders = linkedMapOf("INBOX" to Folder(1), "[Gmail]/All Mail" to Folder(7), "Entw&APw-rfe" to Folder(3), "Work" to Folder(9))
    val received = mutableListOf<String>()
    val idleEvents = ArrayDeque<String>()
    var opens = 0
    var refuseConnect: java.io.IOException? = null

    fun add(folder: String, uid: Long, from: String, subject: String, date: String = "Wed, 02 Dec 2026 09:14:03 +0100", seen: Boolean = false, id: String? = "<m$uid@example.org>") {
        val h = "From: $from\r\nSubject: $subject\r\nDate: $date\r\n" + (id?.let { "Message-ID: $it\r\n" } ?: "") + "\r\n"
        folders.getValue(folder).messages += Msg(uid, h, if (seen) setOf("\\Seen") else emptySet())
    }

    override fun open(host: String, port: Int): ImapWire {
        refuseConnect?.let { throw it }
        opens++
        return Wire()
    }

    inner class Wire : ImapWire {
        private val out = ByteArrayOutputStream()
        private var buf = ByteArray(0)
        private var pos = 0
        private var selected: Folder? = null
        private var authed = false
        private var idleTag: String? = null

        init { line("* OK [CAPABILITY IMAP4rev1 LITERAL+ SASL-IR LOGIN-REFERRALS ID ENABLE IDLE AUTH=PLAIN] Fake ready.") }

        private fun line(s: String) { out.write((s + "\r\n").toByteArray(Charsets.UTF_8)); flush() }
        private fun raw(b: ByteArray) { out.write(b); flush() }
        private fun flush() { buf = buf.copyOfRange(pos, buf.size) + out.toByteArray(); pos = 0; out.reset() }

        override fun write(line: String) {
            received += line
            if (idleTag != null) {
                if (line == "DONE") { val t = idleTag; idleTag = null; line("$t OK IDLE terminated") }
                return
            }
            val tag = line.substringBefore(' ')
            val cmd = line.substringAfter(' ')
            val verb = cmd.substringBefore(' ').uppercase()
            when {
                verb == "CAPABILITY" -> { line("* CAPABILITY $capabilities"); line("$tag OK done") }
                verb == "LOGIN" -> {
                    val args = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(cmd).map { it.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\") }.toList()
                    if (args.getOrNull(0) == user && args.getOrNull(1) == password) { authed = true; line("$tag OK [CAPABILITY $capabilities] ann authenticated (Success)") }
                    else line("$tag NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)")
                }
                !authed -> line("$tag BAD not authenticated")
                verb == "LIST" -> {
                    folders.keys.forEach { name ->
                        if (name.contains(' ')) { val b = name.toByteArray(); line("* LIST (\\HasNoChildren) \"/\" {${b.size}}"); raw(b + "\r\n".toByteArray()) }
                        else line("* LIST (\\HasNoChildren) \"/\" \"$name\"")
                    }
                    line("* LIST (\\Noselect \\HasChildren) \"/\" \"[Gmail]\"")
                    line("$tag OK Success")
                }
                verb == "EXAMINE" -> {
                    val name = Regex("\"(.*)\"").find(cmd)?.groupValues?.get(1)
                    val f = folders[name]
                    if (f == null) { line("$tag NO [NONEXISTENT] Unknown Mailbox: $name (Failure)"); return }
                    selected = f
                    line("* FLAGS (\\Answered \\Flagged \\Draft \\Deleted \\Seen \$NotPhishing \$Phishing)")
                    line("* OK [PERMANENTFLAGS ()] Flags permitted.")
                    line("* OK [UIDVALIDITY ${f.uidValidity}] UIDs valid.")
                    line("* ${f.messages.size} EXISTS")
                    line("* 0 RECENT")
                    if (!noUidNext) line("* OK [UIDNEXT ${f.uidNext}] Predicted next UID.")
                    line("$tag OK [READ-ONLY] $name selected. (Success)")
                }
                cmd.uppercase().startsWith("UID SEARCH UNSEEN") -> {
                    val f = selected ?: return line("$tag BAD no mailbox")
                    line("* SEARCH" + f.messages.filter { "\\Seen" !in it.flags }.joinToString("") { " ${it.uid}" })
                    line("$tag OK SEARCH completed (Success)")
                }
                cmd.uppercase().startsWith("UID FETCH ") -> {
                    val f = selected ?: return line("$tag BAD no mailbox")
                    val set = cmd.split(' ')[2]
                    val picked = uids(set, f)
                    val withHeader = "BODY.PEEK[HEADER.FIELDS (" in cmd.uppercase()
                    val fields = Regex("""HEADER\.FIELDS \(([^)]*)\)""").find(cmd.uppercase())?.groupValues?.get(1)?.split(' ')?.toSet().orEmpty()
                    for (m in picked) {
                        val seq = f.messages.indexOf(m) + 1
                        if (!withHeader) { line("* $seq FETCH (UID ${m.uid})"); continue }
                        val h = m.header.split("\r\n").filter { l -> l.isEmpty() || l.substringBefore(':').uppercase() in fields }.joinToString("\r\n").toByteArray(Charsets.UTF_8)
                        // Gmail's order: UID, FLAGS, then the header as a literal.
                        line("* $seq FETCH (UID ${m.uid} FLAGS (${m.flags.joinToString(" ")}) BODY[HEADER.FIELDS (${fields.joinToString(" ")})] {${h.size}}")
                        raw(h)
                        line(")")
                    }
                    line("$tag OK Success")
                }
                verb == "IDLE" -> {
                    idleTag = tag
                    line("+ idling")
                    while (idleEvents.isNotEmpty()) line(idleEvents.removeFirst())
                }
                verb == "NOOP" -> line("$tag OK")
                verb == "LOGOUT" -> { line("* BYE LOGOUT Requested"); line("$tag OK 73 GoodDay") }
                else -> line("$tag BAD Unknown command $verb")
            }
        }

        /** "5:*" (with "*" the last UID, and n:* giving the last one when n is past it), "4", "3,5". */
        private fun uids(set: String, f: Folder): List<Msg> {
            val sorted = f.messages.sortedBy { it.uid }
            if (sorted.isEmpty()) return emptyList()
            val last = sorted.last().uid
            val wanted = set.split(',').flatMap { part ->
                if (':' in part) {
                    val a = part.substringBefore(':').let { if (it == "*") last else it.toLong() }
                    val b = part.substringAfter(':').let { if (it == "*") last else it.toLong() }
                    sorted.filter { it.uid in minOf(a, b)..maxOf(a, b) }
                } else sorted.filter { it.uid == (if (part == "*") last else part.toLong()) }
            }
            return wanted.distinct()
        }

        override fun readLine(): ByteArray? {
            if (pos >= buf.size) {
                if (idleTag != null) {
                    if (idleEvents.isNotEmpty()) line(idleEvents.removeFirst()) else throw SocketTimeoutException("quiet")
                } else return null
            }
            val start = pos
            while (pos < buf.size - 1 && !(buf[pos] == '\r'.code.toByte() && buf[pos + 1] == '\n'.code.toByte())) pos++
            val l = buf.copyOfRange(start, pos)
            pos = minOf(buf.size, pos + 2)
            return l
        }

        override fun read(n: Int): ByteArray {
            val b = buf.copyOfRange(pos, pos + n)
            pos += n
            return b
        }

        override fun close() {}
    }
}
