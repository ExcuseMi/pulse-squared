package io.github.excusemi.pulsesquared.setupimport

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * The import link: `pulsesquared://import?d=<data>`, the data the file's JSON deflated (zlib, as Python's
 * `zlib.compress`) and in URL-safe base64 without padding. Raw deflate and plain base64 JSON read too. Pure.
 */
object SetupLink {
    const val SCHEME = "pulsesquared"
    const val HOST = "import"
    const val PARAM = "d"
    const val PREFIX = "$SCHEME://$HOST?$PARAM="

    /** The link of [json]. */
    fun of(json: String): String {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        d.setInput(json.toByteArray(Charsets.UTF_8))
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** Whether [text] is an import link (any case of the scheme, spaces around it). */
    fun isLink(text: String): Boolean = text.trim().startsWith("$SCHEME://$HOST", ignoreCase = true)

    /** The JSON of a link; null when it is no import link or its data does not read. */
    fun decode(link: String): String? {
        val t = link.trim()
        if (!isLink(t)) return null
        val query = t.substringAfter('?', "")
        val raw = query.split('&').firstOrNull { it.startsWith("$PARAM=") }?.removePrefix("$PARAM=") ?: return null
        return data(runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null)
    }

    /** The JSON of the link's data: zlib, else raw deflate, else plain base64 text that is JSON. */
    fun data(b64: String): String? {
        val clean = b64.trim().replace('+', '-').replace('/', '_').trimEnd('=')
        val bytes = runCatching { Base64.getUrlDecoder().decode(clean) }.getOrNull() ?: return null
        inflate(bytes, false)?.let { return it }
        inflate(bytes, true)?.let { return it }
        return bytes.toString(Charsets.UTF_8).takeIf { it.trimStart().startsWith("{") }
    }

    private fun inflate(bytes: ByteArray, raw: Boolean): String? = runCatching {
        val inf = Inflater(raw)
        inf.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
                // A link never holds more than a file may: a bomb of zeros stops here.
                if (out.size() > SetupFormat.MAX_CHARS) return null
            }
            if (!inf.finished()) return null
        } finally {
            inf.end()
        }
        out.toString(Charsets.UTF_8.name())
    }.getOrNull()
}
