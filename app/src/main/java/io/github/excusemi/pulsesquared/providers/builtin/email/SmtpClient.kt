package io.github.excusemi.pulsesquared.providers.builtin.email

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** How a sending server wants TLS: from the first byte (port 465) or after STARTTLS (587). Never without. */
enum class SmtpSecurity { TLS, STARTTLS }

data class SmtpServer(val host: String, val port: Int, val security: SmtpSecurity) {
    companion object {
        const val IMPLICIT_PORT = 465
        const val SUBMISSION_PORT = 587

        /** Port 465 is TLS at once; any other port starts plain and must offer STARTTLS. */
        fun of(host: String, port: Int) = SmtpServer(host, port, if (port == IMPLICIT_PORT) SmtpSecurity.TLS else SmtpSecurity.STARTTLS)
    }
}

/** The lines to and from an SMTP server: a socket in the app, a fake server in tests. */
interface SmtpWire : Closeable {
    /** Sends [line] and CRLF. */
    fun write(line: String)
    /** One line without its CRLF; null at the end of the stream. */
    fun readLine(): String?
    /** Turns the plain connection into TLS for [host] (after the server's "220" to STARTTLS). */
    fun startTls(host: String)
    /** Whether the connection is TLS now. */
    val secure: Boolean
}

fun interface SmtpConnector {
    fun open(server: SmtpServer): SmtpWire
}

/** A socket: TLS from the start or after STARTTLS, the platform's trust store, the host name checked. */
object SmtpSockets : SmtpConnector {
    override fun open(server: SmtpServer): SmtpWire {
        val raw = Socket()
        raw.connect(InetSocketAddress(server.host, server.port), TlsConnector.CONNECT_MS)
        raw.soTimeout = TlsConnector.READ_MS
        val w = SocketWire(raw, server.port)
        if (server.security == SmtpSecurity.TLS) w.startTls(server.host)
        return w
    }

    private class SocketWire(private var socket: Socket, private val port: Int) : SmtpWire {
        private var input = BufferedInputStream(socket.inputStream)
        private var output: OutputStream = socket.outputStream
        override var secure = false
            private set

        override fun write(line: String) {
            output.write((line + "\r\n").toByteArray(Charsets.UTF_8))
            output.flush()
        }

        override fun readLine(): String? = readCrlf(input)

        override fun startTls(host: String) {
            val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, host, port, true) as SSLSocket
            s.soTimeout = TlsConnector.READ_MS
            s.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.session)) {
                runCatching { s.close() }
                throw javax.net.ssl.SSLPeerUnverifiedException("certificate not for $host")
            }
            socket = s
            input = BufferedInputStream(s.inputStream)
            output = s.outputStream
            secure = true
        }

        override fun close() { runCatching { socket.close() } }
    }

    /** One line of [input] without its CRLF; null at the end. */
    fun readCrlf(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c == -1) return if (out.size() == 0) null else out.toString("UTF-8")
            if (c == '\n'.code) {
                val b = out.toByteArray()
                return String(if (b.isNotEmpty() && b.last() == '\r'.code.toByte()) b.copyOf(b.size - 1) else b, Charsets.UTF_8)
            }
            out.write(c)
            if (out.size() > MAX_LINE) throw IOException("line too long")
        }
    }

    const val MAX_LINE = 64_000
}

/** A reply: its code and its lines' text. */
data class SmtpReply(val code: Int, val lines: List<String>) {
    val text: String get() = lines.joinToString(" ").take(160)
    val positive: Boolean get() = code in 200..399
}

/** The server refused a step or the connection broke; [message] never holds a password or the text. */
class SmtpException(message: String, val kind: Kind = Kind.SERVER) : IOException(message) {
    enum class Kind { AUTH, ADDRESS, SERVER, NO_TLS }
}

/**
 * A small SMTP client for one message (RFC 5321, submission with AUTH): EHLO, STARTTLS where the server is not TLS
 * yet (refused without it: the password never goes in the clear), AUTH PLAIN or LOGIN, MAIL, RCPT per address, DATA.
 * The server's "250" after the data is a sent message.
 */
class SmtpClient(private val wire: SmtpWire) : Closeable {
    /** Every command sent, the sign-in hidden (tests check it). */
    val sent = mutableListOf<String>()
    var extensions: Set<String> = emptySet()
        private set

    fun greet() {
        val r = reply()
        if (r.code != 220) throw SmtpException("greeting ${r.code} ${r.text}")
    }

    fun ehlo(name: String = HELO_NAME) {
        val r = command("EHLO $name")
        if (r.code != 250) throw SmtpException("EHLO ${r.code} ${r.text}")
        // The first line is the server's name; the others its extensions ("AUTH PLAIN LOGIN", "STARTTLS").
        extensions = r.lines.drop(1).map { it.trim().uppercase(Locale.ROOT) }.toSet()
    }

    /** STARTTLS and EHLO again; a server without it is refused. */
    fun startTls(host: String) {
        if (extensions.none { it == "STARTTLS" }) throw SmtpException("the server offers no STARTTLS", SmtpException.Kind.NO_TLS)
        val r = command("STARTTLS")
        if (r.code != 220) throw SmtpException("STARTTLS ${r.code} ${r.text}", SmtpException.Kind.NO_TLS)
        wire.startTls(host)
        ehlo()
    }

    /** AUTH PLAIN where offered, else AUTH LOGIN; a refusal is an [SmtpException] of kind AUTH. */
    fun login(user: String, password: String) {
        if (!wire.secure) throw SmtpException("not signing in without TLS", SmtpException.Kind.NO_TLS)
        val mechs = extensions.firstOrNull { it.startsWith("AUTH ") || it.startsWith("AUTH=") }?.substring(5)?.split(' ').orEmpty().toSet()
        val r = if ("PLAIN" in mechs || "LOGIN" !in mechs) {
            command("AUTH PLAIN " + b64("\u0000$user\u0000$password"), logged = "AUTH PLAIN ***")
        } else {
            val a = command("AUTH LOGIN")
            if (a.code != 334) throw SmtpException("AUTH ${a.code} ${a.text}", SmtpException.Kind.AUTH)
            val u = command(b64(user), logged = "***")
            if (u.code != 334) throw SmtpException("AUTH ${u.code} ${u.text}", SmtpException.Kind.AUTH)
            command(b64(password), logged = "***")
        }
        if (r.code != 235) throw SmtpException("AUTH ${r.code} ${r.text}", if (r.code in 500..599 || r.code == 454) SmtpException.Kind.AUTH else SmtpException.Kind.SERVER)
    }

    fun mailFrom(address: String) {
        val r = command("MAIL FROM:<${clean(address)}>")
        if (r.code != 250) throw SmtpException("MAIL ${r.code} ${r.text}", if (r.code in 550..553) SmtpException.Kind.ADDRESS else SmtpException.Kind.SERVER)
    }

    fun rcptTo(address: String) {
        val r = command("RCPT TO:<${clean(address)}>")
        if (r.code != 250 && r.code != 251) throw SmtpException("RCPT ${r.code} ${r.text}", if (r.code in 500..599) SmtpException.Kind.ADDRESS else SmtpException.Kind.SERVER)
    }

    /** DATA, the message (dot-stuffed), the end; the server's "250" is a sent message. */
    fun data(message: String) {
        val r = command("DATA")
        if (r.code != 354) throw SmtpException("DATA ${r.code} ${r.text}")
        message.replace("\r\n", "\n").split('\n').forEach { line -> wire.write(if (line.startsWith(".")) ".$line" else line) }
        sent += "(message)"
        val end = command(".")
        if (end.code != 250) throw SmtpException("message ${end.code} ${end.text}", if (end.code in 550..553) SmtpException.Kind.ADDRESS else SmtpException.Kind.SERVER)
    }

    fun quit() { runCatching { command("QUIT") } }

    override fun close() { runCatching { wire.close() } }

    private fun command(cmd: String, logged: String = cmd): SmtpReply {
        wire.write(cmd)
        sent += logged
        return reply()
    }

    /** A whole reply: "250-..." lines, then "250 ...". */
    private fun reply(): SmtpReply {
        val lines = mutableListOf<String>()
        while (true) {
            val l = wire.readLine() ?: throw SmtpException("the server closed the connection")
            val code = l.take(3).toIntOrNull() ?: throw SmtpException("not a reply: ${l.take(40)}")
            lines += l.drop(4)
            if (l.getOrNull(3) != '-') return SmtpReply(code, lines)
            if (lines.size > 200) throw SmtpException("reply too long")
        }
    }

    companion object {
        const val HELO_NAME = "localhost"

        fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

        /** No line breaks or angle brackets in an address on the wire. */
        fun clean(s: String) = s.replace(Regex("[\\r\\n<>]"), "").trim()
    }
}

/** The message as it goes after DATA: plain text in UTF-8 (base64), the subject encoded where it is not ASCII. Pure. */
object MailText {
    fun build(from: String, to: List<String>, subject: String, text: String, date: ZonedDateTime, messageId: String): String {
        val body = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(text.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray(Charsets.UTF_8))
        return listOf(
            "From: ${SmtpClient.clean(from)}",
            "To: ${to.joinToString(", ") { SmtpClient.clean(it) }}",
            "Subject: ${header(subject)}",
            "Date: ${date.format(DateTimeFormatter.RFC_1123_DATE_TIME)}",
            "Message-ID: <$messageId>",
            "MIME-Version: 1.0",
            "Content-Type: text/plain; charset=UTF-8",
            "Content-Transfer-Encoding: base64",
            "",
            body,
        ).joinToString("\r\n")
    }

    /** A header value: as is when it is printable ASCII, else an encoded word; never a line break. */
    fun header(s: String): String {
        val t = s.replace(Regex("[\\r\\n]+"), " ").trim()
        return if (t.all { it.code in 32..126 }) t else "=?UTF-8?B?" + Base64.getEncoder().encodeToString(t.toByteArray(Charsets.UTF_8)) + "?="
    }
}
