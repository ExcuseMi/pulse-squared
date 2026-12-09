package io.github.excusemi.pulsesquared.plugin.jsruntime

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The signing the app's signed files use (the watch definitions): an `index.json` and `index.json.sig` (ECDSA P-256
 * with SHA-256 over the index's bytes, base64) next to it, checked against [OFFICIAL_KEY]. Plugins no longer come
 * this way: [OFFICIAL_ID] only names the source of plugins installed from the old official channel.
 */
object Channels {
    /** The source id plugins of the old official channel were stored with ([PluginSource.channelUrl]). */
    const val OFFICIAL_ID = "official"

    /** The official public key (the private one signs on the publishing machine). */
    const val OFFICIAL_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAECUfuaElp6aAgpoBbgcpXBfmPe57aRSYePWmcvzZaP2PIIOJBRn/FjmJH2EN/QA8ZN1fUQAOuaUEdmdQYOqbytQ=="

    const val MAX_ZIP = ZipTree.MAX_TOTAL

    fun verify(data: ByteArray, signatureBase64: String, keyBase64: String): Boolean = runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(keyBase64.trim())))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(data)
            verify(Base64.getDecoder().decode(signatureBase64.trim()))
        }
    }.getOrDefault(false)

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** [url] against the index's URL (a file next to it, or a full https URL). */
    fun resolve(indexUrl: String, url: String): String = if (url.startsWith("https://")) url else indexUrl.substringBeforeLast('/') + "/" + url
}

/** Downloads [url], at most [maxBytes]; null when it fails. Blocking (the caller runs it on the IO dispatcher). */
fun interface Fetch {
    fun get(url: String, maxBytes: Int): ByteArray?
}

/** One check or install: what it did ([lines]), what went wrong ([errors]) and when. */
data class SyncReport(
    val at: Long, val lines: List<String> = emptyList(), val errors: List<String> = emptyList(),
    /** Errors already in the App log (with their own line): not written there again. */
    val logged: Set<String> = emptySet(),
) {
    operator fun plus(o: SyncReport) = SyncReport(maxOf(at, o.at), lines + o.lines, errors + o.errors, logged + o.logged)
}
