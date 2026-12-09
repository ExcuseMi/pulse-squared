package io.github.excusemi.pulsesquared.providers.builtin.email

import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.ByteBuffer
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A sender: [name] as shown ("Ann de Vries"), or null; [address] in lower case. */
data class MailAddress(val name: String?, val address: String) {
    /** What the watch shows: the name, else the address. */
    val shown: String get() = name?.takeIf { it.isNotBlank() } ?: address
    val domain: String get() = address.substringAfterLast('@', "")
}

/** The header fields of one message, decoded. */
data class MailHeader(val from: MailAddress?, val subject: String, val dateMs: Long?, val messageId: String?)

/** Pure parsing of the header fields IMAP gives (RFC 5322 with RFC 2047 encoded words). */
object MailHeaders {
    fun parse(bytes: ByteArray): MailHeader {
        val fields = fields(text(bytes))
        return MailHeader(
            from = fields["from"]?.let(::decodeWords)?.let(::address),
            subject = fields["subject"]?.let(::decodeWords)?.trim().orEmpty(),
            dateMs = fields["date"]?.let(::date),
            messageId = fields["message-id"]?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** UTF-8 when it is valid, else Latin-1 (old 8-bit headers). */
    fun text(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) { String(bytes, Charsets.ISO_8859_1) }

    /** Unfolded fields, names in lower case; the first of a name wins. */
    fun fields(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val unfolded = text.replace(Regex("\r?\n[ \t]+"), " ")
        for (line in unfolded.split(Regex("\r?\n"))) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            val name = line.substring(0, i).trim().lowercase()
            if (name !in out) out[name] = line.substring(i + 1).trim()
        }
        return out
    }

    private val WORD = Regex("""=\?([^?]+)\?([bBqQ])\?([^?]*)\?=""")

    /** RFC 2047: `=?UTF-8?B?...?=` and `=?ISO-8859-1?Q?...?=`; whitespace between two encoded words goes. */
    fun decodeWords(s: String): String {
        if ("=?" !in s) return s
        val joined = s.replace(Regex("""(\?=)\s+(=\?)"""), "$1$2")
        return WORD.replace(joined) { m ->
            val cs = runCatching { Charset.forName(m.groupValues[1].substringBefore('*')) }.getOrNull() ?: return@replace m.value
            val raw = m.groupValues[3]
            val bytes = if (m.groupValues[2].equals("B", true)) runCatching { java.util.Base64.getMimeDecoder().decode(raw) }.getOrNull() ?: return@replace m.value
                else qDecode(raw)
            String(bytes, cs)
        }
    }

    private fun qDecode(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '_' -> { out.write(' '.code); i++ }
                c == '=' && i + 2 < s.length -> {
                    val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) { out.write(hex); i += 3 } else { out.write(c.code); i++ }
                }
                else -> { out.write(c.code); i++ }
            }
        }
        return out.toByteArray()
    }

    /** `"Ann de Vries" <ann@example.org>`, `Ann <ann@x>`, `ann@x`, `ann@x (Ann)`; the first of a list. */
    fun address(s: String): MailAddress? {
        val v = s.trim()
        if (v.isEmpty()) return null
        Regex("""^(.*?)<([^>]+)>""").find(v)?.let { m ->
            val name = m.groupValues[1].trim().removeSurrounding("\"").replace("\\\"", "\"").trim().takeIf { it.isNotEmpty() }
            return MailAddress(name, m.groupValues[2].trim().lowercase())
        }
        Regex("""^([^\s(,]+@[^\s(,]+)\s*(?:\((.*)\))?""").find(v)?.let { m ->
            return MailAddress(m.groupValues[2].trim().takeIf { it.isNotEmpty() }, m.groupValues[1].lowercase())
        }
        return MailAddress(v.takeIf { it.isNotEmpty() }, "")
    }

    /** RFC 5322 date ("Tue, 2 Dec 2026 09:14:03 +0100 (CET)"); null when it cannot be read. */
    fun date(s: String): Long? {
        val clean = s.replace(Regex("""\s*\([^)]*\)\s*$"""), "").trim().replace(Regex("\\s+"), " ")
        return runCatching { ZonedDateTime.parse(clean, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(clean, DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", Locale.ENGLISH)).toInstant().toEpochMilli() }.getOrNull()
    }
}
