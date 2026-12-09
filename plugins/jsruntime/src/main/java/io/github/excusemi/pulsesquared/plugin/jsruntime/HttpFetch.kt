package io.github.excusemi.pulsesquared.plugin.jsruntime

import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads over https without a login (the signed watch definitions), at most the given bytes. */
object HttpFetch : Fetch {
    override fun get(url: String, maxBytes: Int): ByteArray? = runCatching {
        if (!url.startsWith("https://")) return null
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 15_000
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (c.responseCode != 200) return null
            c.inputStream.use { readAtMost(it, maxBytes) }
        } finally { c.disconnect() }
    }.onFailure { Timber.tag("jsruntime").w("fetch: ${it.javaClass.simpleName}") }.getOrNull()
}

/** All of [input], or null when it holds more than [maxBytes]. */
internal fun readAtMost(input: java.io.InputStream, maxBytes: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        if (out.size() > maxBytes) return null
    }
    return out.toByteArray()
}
