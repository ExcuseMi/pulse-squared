package io.github.excusemi.pulsesquared.providers.builtin.email

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** The bytes to and from an IMAP server: a TLS socket in the app, a fake server in tests. */
interface ImapWire : Closeable {
    /** Sends [line] and CRLF. */
    fun write(line: String)
    /** One line without its CRLF; null at the end of the stream. */
    fun readLine(): ByteArray?
    /** Exactly [n] bytes (a literal). */
    fun read(n: Int): ByteArray
    /** How long a read may wait, in ms. */
    fun timeout(ms: Int) {}
}

/** Opens a wire to [host]:[port]. */
fun interface ImapConnector {
    fun open(host: String, port: Int): ImapWire
}

/** IMAP over TLS from the first byte (port 993): the platform's trust store, the host name checked. */
object TlsConnector : ImapConnector {
    const val CONNECT_MS = 15_000
    const val READ_MS = 30_000

    override fun open(host: String, port: Int): ImapWire {
        val raw = Socket()
        raw.connect(InetSocketAddress(host, port), CONNECT_MS)
        val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
        s.soTimeout = READ_MS
        s.startHandshake()
        // The certificate must be for this host (an SSLSocket alone does not check the name).
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.session)) {
            runCatching { s.close() }
            throw javax.net.ssl.SSLPeerUnverifiedException("certificate not for $host")
        }
        return StreamWire(s.inputStream, s.outputStream, s)
    }
}

/** A wire over streams; [socket] is closed with it and takes the read timeout. */
class StreamWire(input: InputStream, private val output: OutputStream, private val socket: Socket? = null) : ImapWire {
    private val input = BufferedInputStream(input)

    override fun write(line: String) {
        output.write((line + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    override fun readLine(): ByteArray? {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c == -1) return if (out.size() == 0) null else out.toByteArray()
            if (c == '\n'.code) {
                val b = out.toByteArray()
                return if (b.isNotEmpty() && b.last() == '\r'.code.toByte()) b.copyOf(b.size - 1) else b
            }
            out.write(c)
            if (out.size() > MAX_LINE) throw IOException("line too long")
        }
    }

    override fun read(n: Int): ByteArray {
        val b = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(b, got, n - got)
            if (r < 0) throw IOException("closed in a literal")
            got += r
        }
        return b
    }

    override fun timeout(ms: Int) { socket?.soTimeout = ms }

    override fun close() { runCatching { socket?.close() }; runCatching { input.close() }; runCatching { output.close() } }

    companion object {
        const val MAX_LINE = 1_000_000
    }
}

/** The server said NO or BAD, or the connection broke; [message] never holds a password. */
class ImapException(message: String, val kind: Kind = Kind.PROTOCOL) : IOException(message) {
    enum class Kind { PROTOCOL, AUTH, NO_FOLDER, READ_ONLY }
}

/**
 * A small IMAP4rev1 client, read-only by construction: it only knows the commands in [ALLOWED] (no STORE, COPY, MOVE,
 * EXPUNGE, APPEND, DELETE or SELECT: a folder is opened with EXAMINE), and a FETCH only ever asks `BODY.PEEK[...]`,
 * never `BODY[...]` or `RFC822`, so it never sets \Seen. [send] refuses anything else before it reaches the wire.
 */
class ImapClient(private val wire: ImapWire) : Closeable {
    private var n = 0
    /** Every command sent, without the password (tests check the read-only guarantee on it). */
    val sent = mutableListOf<String>()
    var capabilities: Set<String> = emptySet()
        private set

    /** Reads the greeting. */
    fun greet() {
        val r = response() ?: throw ImapException("no greeting")
        if (r.status == "BYE") throw ImapException("server closed: ${r.line.take(120)}")
        capabilities = ImapRead.capabilities(listOf(r))
    }

    fun capability(): Set<String> {
        capabilities = ImapRead.capabilities(command("CAPABILITY").first)
        return capabilities
    }

    /** LOGIN; a refusal is an [ImapException] of kind AUTH. The password goes as a literal when quoting cannot carry it. */
    fun login(user: String, password: String) {
        if ("LOGINDISABLED" in capabilities) throw ImapException("the server does not take a password sign-in", ImapException.Kind.AUTH)
        val (lines, done) = command("LOGIN ${astring(user)} ${astring(password)}", logged = "LOGIN *** ***", failKind = ImapException.Kind.AUTH)
        ImapRead.capabilities(lines + done).takeIf { it.isNotEmpty() }?.let { capabilities = it }
    }

    fun list(): List<ImapFolder> = command("LIST \"\" \"*\"").first.mapNotNull(ImapRead::folder)

    /** Opens [folder] read-only. A missing folder is an [ImapException] of kind NO_FOLDER. */
    fun examine(folder: String): ImapExamine = ImapRead.examine(command("EXAMINE ${astring(folder)}", failKind = ImapException.Kind.NO_FOLDER).first)

    /** UIDs of the unread messages of the open folder. */
    fun unseen(): List<Long> = ImapRead.search(command("UID SEARCH UNSEEN").first)

    /** UID, flags and the header fields [HEADERS] of the UIDs in [set] ("101:*", "5,7,9"); never sets \Seen. */
    fun fetchHeaders(set: String, fields: String = HEADERS): List<ImapFetched> =
        command("UID FETCH $set (UID FLAGS BODY.PEEK[HEADER.FIELDS ($fields)])").first.mapNotNull(ImapRead::fetched)

    /** The UID of the newest message (EXAMINE gave no UIDNEXT); null in an empty folder. */
    fun lastUid(): Long? = command("UID FETCH * (UID)").first.mapNotNull(ImapRead::fetched).maxOfOrNull { it.uid }

    /**
     * IDLE until the folder changes ([wake]: EXISTS, EXPUNGE or FETCH), [maxMs] passes or [stop] says so; then DONE.
     * Returns whether something changed.
     */
    fun idle(maxMs: Long, stop: () -> Boolean, wake: (ImapResponse) -> Boolean = ::changes): Boolean {
        val tag = send("IDLE")
        val cont = response() ?: throw ImapException("closed")
        if (!cont.continuation) { drain(tag, cont); throw ImapException("IDLE refused") }
        val end = System.currentTimeMillis() + maxMs
        var changed = false
        wire.timeout(IDLE_POLL_MS)
        try {
            while (!stop() && System.currentTimeMillis() < end && !changed) {
                val r = try { response() } catch (_: java.net.SocketTimeoutException) { continue } ?: throw ImapException("closed")
                if (r.untagged && wake(r)) changed = true
            }
        } finally { wire.timeout(TlsConnector.READ_MS) }
        wire.write("DONE")
        sent += "DONE"
        while (true) {
            val r = response() ?: throw ImapException("closed")
            if (r.tag == tag) break
        }
        return changed
    }

    fun logout() { runCatching { command("LOGOUT") } }

    override fun close() { runCatching { wire.close() } }

    /** Sends a command and reads to its tagged reply: the untagged lines and the reply. NO or BAD throws. */
    private fun command(cmd: String, logged: String = cmd, failKind: ImapException.Kind = ImapException.Kind.PROTOCOL): Pair<List<ImapResponse>, ImapResponse> {
        val tag = send(cmd, logged)
        val lines = mutableListOf<ImapResponse>()
        while (true) {
            val r = response() ?: throw ImapException("closed during ${logged.substringBefore(' ')}")
            if (r.tag == tag) {
                if (!r.ok) throw ImapException("${logged.substringBefore(' ')}: ${r.line.substringAfter(' ').take(160)}", failKind)
                return lines to r
            }
            if (r.untagged) lines += r
        }
    }

    private fun drain(tag: String, first: ImapResponse) {
        var r: ImapResponse? = first
        while (r != null && r.tag != tag) r = response()
    }

    private fun send(cmd: String, logged: String = cmd): String {
        check(cmd)
        val tag = "P" + (++n)
        wire.write("$tag $cmd")
        sent += logged
        return tag
    }

    /** One whole response, literals read in. */
    private fun response(): ImapResponse? {
        val out = ByteArrayOutputStream()
        var line = wire.readLine() ?: return null
        while (true) {
            out.write(line)
            val m = LITERAL.find(String(line, Charsets.ISO_8859_1)) ?: break
            val size = m.groupValues[1].toInt()
            if (size > MAX_LITERAL) throw ImapException("literal too large")
            out.write("\r\n".toByteArray())
            out.write(wire.read(size))
            line = wire.readLine() ?: break
        }
        return ImapResponse(out.toByteArray())
    }

    companion object {
        const val HEADERS = "FROM SUBJECT DATE MESSAGE-ID"
        const val IDLE_POLL_MS = 1_000
        const val MAX_LITERAL = 1_000_000
        private val LITERAL = Regex("""\{(\d+)\+?\}$""")

        /** The only commands this client sends. Nothing that changes a mailbox or a flag. */
        val ALLOWED = listOf("CAPABILITY", "LOGIN", "LIST", "EXAMINE", "UID SEARCH", "UID FETCH", "IDLE", "NOOP", "LOGOUT")
        /** Never: changes the mailbox, opens it for writing, or marks a message read. */
        val FORBIDDEN = listOf("STORE", "UID STORE", "COPY", "UID COPY", "MOVE", "UID MOVE", "EXPUNGE", "UID EXPUNGE", "APPEND", "DELETE", "CREATE",
            "RENAME", "SELECT", "SUBSCRIBE", "UNSUBSCRIBE", "SETACL", "SETQUOTA")

        /** Throws unless [cmd] is read-only: an allowed verb, and a FETCH only with BODY.PEEK. */
        fun check(cmd: String) {
            val upper = cmd.uppercase()
            if (ALLOWED.none { upper == it || upper.startsWith("$it ") }) throw ImapException("not a read-only command: ${upper.substringBefore(' ')}", ImapException.Kind.READ_ONLY)
            if (upper.startsWith("UID FETCH") && (Regex("""(?<!\.PEEK)\bBODY\[""").containsMatchIn(upper) || "RFC822" in upper.replace("RFC822.SIZE", "")))
                throw ImapException("a FETCH that would mark messages read", ImapException.Kind.READ_ONLY)
        }

        /** A quoted string (CR and LF dropped; app passwords and addresses are plain ASCII, UTF-8 goes as is). */
        fun astring(s: String): String = "\"" + s.replace("\r", "").replace("\n", "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        /** A change of the open folder while idling. */
        fun changes(r: ImapResponse): Boolean {
            val w = r.line.split(' ').getOrNull(2)?.uppercase()
            return w == "EXISTS" || w == "EXPUNGE" || w == "FETCH"
        }
    }
}
