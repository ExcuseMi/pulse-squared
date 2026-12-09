package io.github.excusemi.pulsesquared.providers.builtin.email

import java.io.ByteArrayOutputStream

/** One IMAP value: an atom (also numbers, flags, `BODY[...]` names), a string (quoted or literal), NIL or a list. */
sealed interface ImapValue {
    data class Atom(val text: String) : ImapValue
    /** A quoted string or a literal, as bytes (headers may be 8-bit). */
    class Str(val bytes: ByteArray) : ImapValue {
        val text: String get() = String(bytes, Charsets.UTF_8)
        override fun toString() = "Str($text)"
    }
    data object Nil : ImapValue
    data class Items(val items: List<ImapValue>) : ImapValue
}

/** The text of an atom or a string; null for NIL and lists. */
val ImapValue.text: String? get() = when (this) {
    is ImapValue.Atom -> text
    is ImapValue.Str -> text
    else -> null
}

/**
 * One whole response from the server, literals included: `* ...` (untagged), `A1 OK ...` (tagged) or `+ ...`
 * (continuation). [raw] is the response's bytes as they came (a literal's `{n}` CRLF and its n bytes inline).
 */
class ImapResponse(val raw: ByteArray) {
    /** The first line, for status codes and the log (never a literal's content). */
    val line: String = String(raw, 0, raw.indexOfCrlf().takeIf { it >= 0 } ?: raw.size, Charsets.ISO_8859_1)
    val untagged get() = line.startsWith("* ")
    val continuation get() = line.startsWith("+")
    val tag: String? get() = if (untagged || continuation) null else line.substringBefore(' ')
    /** OK, NO or BAD of a tagged response; for untagged the word after "*" (or after the number). */
    val status: String get() = line.split(' ').getOrNull(1)?.uppercase().orEmpty()
    val ok get() = status == "OK"

    /** A response code: `[UIDVALIDITY 123]` gives "123" for "UIDVALIDITY". */
    fun code(name: String): String? = Regex("""\[$name ([^\]]*)]""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)

    /** The values after `*`: `* 3 FETCH (...)` gives [3, FETCH, (...)]. */
    fun values(): List<ImapValue> = ImapParser(raw, if (untagged) 2 else 0).all()

    override fun toString() = line
}

private fun ByteArray.indexOfCrlf(from: Int = 0): Int {
    for (i in from until size - 1) if (this[i] == '\r'.code.toByte() && this[i + 1] == '\n'.code.toByte()) return i
    return -1
}

/** Parses IMAP values from [b] starting at [pos], literals inline (`{n}` CRLF then n bytes). Pure. */
class ImapParser(private val b: ByteArray, private var pos: Int = 0) {
    private fun peek(): Int = if (pos < b.size) b[pos].toInt() and 0xff else -1

    fun all(): List<ImapValue> {
        val out = mutableListOf<ImapValue>()
        while (true) {
            skipSpace()
            if (peek() == -1 || peek() == '\r'.code) break
            out += value() ?: break
        }
        return out
    }

    private fun skipSpace() { while (peek() == ' '.code) pos++ }

    private fun value(): ImapValue? = when (peek()) {
        -1 -> null
        '('.code -> list()
        ')'.code -> null
        '"'.code -> quoted()
        '{'.code -> literal()
        else -> atom()
    }

    private fun list(): ImapValue {
        pos++
        val items = mutableListOf<ImapValue>()
        while (true) {
            skipSpace()
            when (peek()) {
                -1 -> break
                ')'.code -> { pos++; break }
                else -> items += value() ?: break
            }
        }
        return ImapValue.Items(items)
    }

    private fun quoted(): ImapValue {
        pos++
        val out = ByteArrayOutputStream()
        while (pos < b.size) {
            val c = peek()
            pos++
            when (c) {
                '\\'.code -> if (pos < b.size) { out.write(b[pos].toInt()); pos++ }
                '"'.code -> break
                else -> out.write(c)
            }
        }
        return ImapValue.Str(out.toByteArray())
    }

    private fun literal(): ImapValue {
        val close = (pos until b.size).firstOrNull { b[it] == '}'.code.toByte() } ?: return atom()
        val n = String(b, pos + 1, close - pos - 1, Charsets.ISO_8859_1).trimEnd('+').toIntOrNull() ?: return atom()
        var start = close + 1
        if (start + 1 < b.size && b[start] == '\r'.code.toByte() && b[start + 1] == '\n'.code.toByte()) start += 2
        val end = minOf(b.size, start + n)
        pos = end
        return ImapValue.Str(b.copyOfRange(start, end))
    }

    /** An atom; `[` ... `]` (a section such as `BODY[HEADER.FIELDS (FROM)]`) is part of it, spaces and all. */
    private fun atom(): ImapValue {
        val start = pos
        var depth = 0
        while (pos < b.size) {
            val c = peek()
            if (c == '['.code) depth++
            if (c == ']'.code) depth--
            if (depth <= 0 && (c == ' '.code || c == '('.code || c == ')'.code || c == '\r'.code || c == '\n'.code)) break
            pos++
        }
        if (pos == start) { pos++; return ImapValue.Atom(String(b, start, 1, Charsets.ISO_8859_1)) }
        val text = String(b, start, pos - start, Charsets.ISO_8859_1)
        return if (text.equals("NIL", ignoreCase = true)) ImapValue.Nil else ImapValue.Atom(text)
    }
}

/** A folder as LIST gives it: [raw] is the name to send back, [name] decoded for people. */
data class ImapFolder(val raw: String, val flags: Set<String>, val delimiter: String?) {
    val name: String get() = ModifiedUtf7.decode(raw)
    /** \Noselect or \NonExistent: cannot be opened. */
    val selectable: Boolean get() = flags.none { it.equals("\\Noselect", true) || it.equals("\\NonExistent", true) }
}

/** What EXAMINE says of a folder. */
data class ImapExamine(val exists: Int, val uidValidity: Long?, val uidNext: Long?)

/** A message's UID, flags and header bytes (FROM, SUBJECT, DATE, MESSAGE-ID), as UID FETCH gives them. */
class ImapFetched(val uid: Long, val flags: Set<String>, val header: ByteArray) {
    val seen: Boolean get() = flags.any { it.equals("\\Seen", true) }
}

/** Pure readers of the responses the client asks for. */
object ImapRead {
    /** `* LIST (\HasNoChildren) "/" "INBOX"` (also with a literal name). */
    fun folder(r: ImapResponse): ImapFolder? {
        val v = r.values()
        if (v.firstOrNull()?.text?.equals("LIST", true) != true) return null
        val flags = (v.getOrNull(1) as? ImapValue.Items)?.items?.mapNotNull { it.text }?.toSet().orEmpty()
        val delimiter = v.getOrNull(2)?.text
        val name = v.getOrNull(3)?.text ?: return null
        return ImapFolder(name, flags, delimiter)
    }

    /** EXAMINE's untagged lines: `* 172 EXISTS`, `* OK [UIDVALIDITY 3857529045]`, `* OK [UIDNEXT 4392]`. */
    fun examine(lines: List<ImapResponse>): ImapExamine {
        var exists = 0
        var validity: Long? = null
        var next: Long? = null
        for (r in lines) {
            val p = r.line.split(' ')
            if (p.size >= 3 && p[2].equals("EXISTS", true)) p[1].toIntOrNull()?.let { exists = it }
            r.code("UIDVALIDITY")?.trim()?.toLongOrNull()?.let { validity = it }
            r.code("UIDNEXT")?.trim()?.toLongOrNull()?.let { next = it }
        }
        return ImapExamine(exists, validity, next)
    }

    /** `* SEARCH 2 84 882` (also `* SEARCH` with none). */
    fun search(lines: List<ImapResponse>): List<Long> = lines.filter { it.line.startsWith("* SEARCH", true) }
        .flatMap { it.line.substring(8).trim().split(' ').mapNotNull(String::toLongOrNull) }

    /** `* 12 FETCH (UID 101 FLAGS (\Seen) BODY[HEADER.FIELDS (...)] {n}...)`; a FETCH without UID is skipped. */
    fun fetched(r: ImapResponse): ImapFetched? {
        val v = r.values()
        if (v.getOrNull(1)?.text?.equals("FETCH", true) != true) return null
        val items = (v.getOrNull(2) as? ImapValue.Items)?.items ?: return null
        var uid: Long? = null
        var flags = emptySet<String>()
        var header = ByteArray(0)
        var i = 0
        while (i + 1 < items.size) {
            val name = items[i].text?.uppercase().orEmpty()
            val value = items[i + 1]
            when {
                name == "UID" -> uid = value.text?.toLongOrNull()
                name == "FLAGS" -> flags = (value as? ImapValue.Items)?.items?.mapNotNull { it.text }?.toSet().orEmpty()
                name.startsWith("BODY[") -> header = (value as? ImapValue.Str)?.bytes ?: ByteArray(0)
            }
            i += 2
        }
        return uid?.let { ImapFetched(it, flags, header) }
    }

    /** CAPABILITY's words, from `* CAPABILITY ...` or a `[CAPABILITY ...]` code; upper case. */
    fun capabilities(lines: List<ImapResponse>): Set<String> = lines.flatMap { r ->
        val text = r.code("CAPABILITY") ?: r.line.takeIf { it.startsWith("* CAPABILITY ", true) }?.substring(13)
        text?.split(' ')?.filter { it.isNotBlank() }?.map { it.uppercase() }.orEmpty()
    }.toSet()
}

/**
 * IMAP's modified UTF-7 for folder names (RFC 3501 5.1.3): printable ASCII as is, "&-" for "&", anything else as
 * "&<base64 of UTF-16BE, ',' for '/'>-".
 */
object ModifiedUtf7 {
    fun decode(s: String): String {
        if ('&' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '&') { out.append(c); i++; continue }
            val end = s.indexOf('-', i + 1).takeIf { it > 0 } ?: return out.append(s.substring(i)).toString()
            if (end == i + 1) out.append('&')
            else {
                val b64 = s.substring(i + 1, end).replace(',', '/')
                val padded = b64 + "=".repeat((4 - b64.length % 4) % 4)
                val bytes = runCatching { java.util.Base64.getDecoder().decode(padded) }.getOrNull()
                if (bytes == null) out.append(s, i, end + 1) else out.append(String(bytes, Charsets.UTF_16BE))
            }
            i = end + 1
        }
        return out.toString()
    }

    fun encode(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '&' -> { out.append("&-"); i++ }
                c.code in 0x20..0x7e -> { out.append(c); i++ }
                else -> {
                    var j = i
                    while (j < s.length && s[j].code !in 0x20..0x7e) j++
                    val b64 = java.util.Base64.getEncoder().withoutPadding().encodeToString(s.substring(i, j).toByteArray(Charsets.UTF_16BE)).replace('/', ',')
                    out.append('&').append(b64).append('-')
                    i = j
                }
            }
        }
        return out.toString()
    }
}
