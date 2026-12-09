package io.github.excusemi.pulsesquared.providers.builtin.email

import java.util.Base64

/**
 * A fake SMTP submission server behind an [SmtpWire]: TLS at once or after STARTTLS (a flag, no real TLS), AUTH PLAIN
 * and LOGIN for one user and app password, recipients it refuses, and the message it took. It answers in the shapes
 * Gmail and Outlook use. Every line the client sends is in [received].
 */
class FakeSmtpServer(
    var user: String = "ann@example.org",
    var password: String = "abcd efgh ijkl mnop",
    var mechanisms: String = "LOGIN PLAIN XOAUTH2",
    var offerStartTls: Boolean = true,
    /** Addresses answered "550 5.1.1 ... no such user". */
    val refused: MutableSet<String> = mutableSetOf(),
    /** The reply to the end of the data ("." line). */
    var endReply: String = "250 2.0.0 OK 1733220000 q1sm123 - gsmtp",
) : SmtpConnector {
    val received = mutableListOf<String>()
    val messages = mutableListOf<String>()
    var opened: SmtpServer? = null
    var refuseConnect: java.io.IOException? = null

    override fun open(server: SmtpServer): SmtpWire {
        refuseConnect?.let { throw it }
        opened = server
        return Wire(server.security == SmtpSecurity.TLS)
    }

    inner class Wire(override var secure: Boolean) : SmtpWire {
        private val out = ArrayDeque<String>()
        private var authed = false
        private var login = 0
        private var loginUser = ""
        private var inData = false
        private val data = StringBuilder()

        init { out += "220 smtp.example.org ESMTP ready" }

        private fun ehlo() {
            out += "250-smtp.example.org at your service"
            out += "250-SIZE 35882577"
            out += "250-8BITMIME"
            if (!secure && offerStartTls) out += "250-STARTTLS"
            if (secure) out += "250-AUTH $mechanisms"
            out += "250 SMTPUTF8"
        }

        private fun d(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

        override fun write(line: String) {
            received += line
            if (inData) {
                if (line == ".") { inData = false; messages += data.toString(); out += endReply } else data.append(line.removePrefix(".")).append("\r\n")
                return
            }
            if (login > 0) {
                if (login == 1) { loginUser = d(line); login = 2; out += "334 UGFzc3dvcmQ6" }
                else { login = 0; if (loginUser == user && d(line) == password) { authed = true; out += "235 2.7.0 Accepted" } else out += "535 5.7.8 Username and Password not accepted" }
                return
            }
            val u = line.uppercase()
            when {
                u.startsWith("EHLO") -> ehlo()
                u == "STARTTLS" -> if (offerStartTls) { out += "220 2.0.0 Ready to start TLS" } else out += "502 5.5.1 Unrecognized command"
                u.startsWith("AUTH PLAIN ") -> {
                    val p = d(line.substring(11)).split('\u0000')
                    if (p.size == 3 && p[1] == user && p[2] == password) { authed = true; out += "235 2.7.0 Accepted" } else out += "535 5.7.8 Username and Password not accepted"
                }
                u == "AUTH LOGIN" -> { login = 1; out += "334 VXNlcm5hbWU6" }
                u.startsWith("MAIL FROM:") -> out += if (authed) "250 2.1.0 OK" else "530 5.7.0 Authentication Required"
                u.startsWith("RCPT TO:") -> {
                    val a = line.substringAfter('<').substringBefore('>')
                    out += if (a in refused) "550 5.1.1 The email account that you tried to reach does not exist: <$a>" else "250 2.1.5 OK"
                }
                u == "DATA" -> { inData = true; data.clear(); out += "354 Go ahead" }
                u == "QUIT" -> out += "221 2.0.0 closing connection"
                else -> out += "502 5.5.1 Unrecognized command"
            }
        }

        override fun readLine(): String? = out.removeFirstOrNull()

        override fun startTls(host: String) { secure = true }

        override fun close() {}
    }
}
