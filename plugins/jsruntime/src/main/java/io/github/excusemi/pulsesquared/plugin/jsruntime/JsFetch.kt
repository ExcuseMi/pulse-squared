package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.plugin.api.Redact
import java.io.IOException
import java.net.CookieHandler
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One `fetch` (or `upload`) a JS plugin asked for, checked ([JsFetch.parse], [JsFetch.parseUpload]): https, a host it
 * may reach, sizes. [bytes]: an upload's multipart body (its Content-Type is in [headers]), sent in place of [body].
 */
data class FetchRequest(
    val url: String, val host: String, val method: String, val headers: Map<String, String>, val body: String?,
    val bytes: ByteArray? = null, val timeoutMs: Int = JsFetch.TIMEOUT_MS,
) {
    /** "GET api.example.com/…" for a log or run line: never the path, query or a header; an upload with its size. */
    fun describe(): String = "$method ${Redact.url(url).removePrefix("https://")}" + (bytes?.let { " (upload ${JsFetch.size(it.size)})" } ?: "")
}

data class FetchResponse(val status: Int, val headers: Map<String, String>, val body: String)

/** Sends a checked request; throws [IOException] when there is no network or the server does not answer. */
fun interface HttpsTransport {
    suspend fun send(request: FetchRequest): FetchResponse
}

/**
 * `fetch(url, {method, headers, body})` for JS plugins: HTTPS only, to a host listed in the manifest's
 * `permissions.fetch` and approved by the person (`fetch:<host>`), no redirects, no cookies, bounded sizes and time.
 */
object JsFetch {
    const val NAME = "fetch"
    const val PREFIX = "fetch:"
    const val MAX_REQUEST_BYTES = 64 * 1024
    const val MAX_RESPONSE_BYTES = 256 * 1024
    const val TIMEOUT_MS = 10_000
    const val MAX_HEADERS = 20
    const val MAX_URL = 2_000
    val METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")
    const val UPLOAD = "upload"
    val UPLOAD_METHODS = setOf("POST", "PUT")
    /** An upload's file: it passes through the plugin's context (base64) as a text, so it stays well under its memory. */
    const val MAX_UPLOAD_BYTES = 2 * 1024 * 1024
    const val UPLOAD_TIMEOUT_MS = 30_000
    private val MIME = Regex("^[A-Za-z0-9][A-Za-z0-9.+-]{0,63}/[A-Za-z0-9][A-Za-z0-9.+-]{0,63}$")

    /** A DNS name with a dot (no IP address, no localhost), lower case. */
    private val HOST = Regex("""^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$""")
    fun validHost(host: String): Boolean = HOST.matches(host)

    /** Headers the runtime sets or refuses: cookies are never sent, the rest is the connection's own. */
    private val REFUSED_HEADERS = setOf("cookie", "cookie2", "host", "content-length", "connection", "transfer-encoding", "proxy-authorization")
    private val HEADER_NAME = Regex("^[A-Za-z0-9-]{1,64}$")

    private val gson = Gson()

    /**
     * [r] with the plugin's own User-Agent when its code set none: "PulseSquared-plugin/<id> <version>". A service that
     * asks for its own form (Open Food Facts: "AppName/Version (contact)") gets the plugin's User-Agent header as set.
     */
    fun withAgent(r: FetchRequest, id: String, version: String): FetchRequest =
        if (r.headers.keys.any { it.equals("user-agent", true) }) r else r.copy(headers = LinkedHashMap(r.headers).apply { put("User-Agent", agent(id, version)) })

    fun agent(id: String, version: String): String = "PulseSquared-plugin/$id " + version.filter { it.isLetterOrDigit() || it in ".-+_" }.ifEmpty { "0" }

    /** [argsJson] from the prelude as a request [allowed] lets through (its permission check), else [JsRefused]. */
    fun parse(argsJson: String, allowed: (host: String) -> String?): FetchRequest {
        val a = runCatching { gson.fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: throw JsRefused("fetch: bad arguments")
        val (url, host) = target(a, NAME, allowed)
        val method = a.get("method")?.takeIf { it.isJsonPrimitive }?.asString?.uppercase() ?: "GET"
        if (method !in METHODS) throw JsRefused("fetch: method one of ${METHODS.joinToString()}")
        val headers = headers(a, NAME)
        val body = a.get("body")?.takeIf { it.isJsonPrimitive }?.asString
        if (body != null && (method == "GET" || method == "HEAD")) throw JsRefused("fetch: no body with $method")
        if (body != null && body.toByteArray().size > MAX_REQUEST_BYTES) throw JsRefused("fetch: a body of at most ${MAX_REQUEST_BYTES / 1024} KB")
        return FetchRequest(url, host, method, headers, body)
    }

    /** The URL of [a] checked (https, port 443, a host name [allowed] lets through): the URL and its host. */
    fun target(a: JsonObject, name: String, allowed: (host: String) -> String?): Pair<String, String> {
        val url = a.get("url")?.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("$name: a URL")
        return checkUrl(url, name, allowed)
    }

    /** [url] checked as [target] does; the URL and its host. */
    fun checkUrl(url: String, name: String, allowed: (host: String) -> String?): Pair<String, String> {
        if (url.length > MAX_URL) throw JsRefused("$name: a URL of at most $MAX_URL characters")
        val u = runCatching { URI(url) }.getOrNull() ?: throw JsRefused("$name: not a URL")
        if (u.scheme?.lowercase() != "https") throw JsRefused("$name: https only")
        if (u.rawUserInfo != null) throw JsRefused("$name: no user name or password in the URL")
        if (u.port != -1 && u.port != 443) throw JsRefused("$name: port 443 only")
        val host = u.host?.lowercase() ?: throw JsRefused("$name: not a URL")
        if (!validHost(host)) throw JsRefused("$name: a host name ($host is not one)")
        allowed(host)?.let { throw JsRefused(it) }
        return url to host
    }

    private fun headers(a: JsonObject, name: String): LinkedHashMap<String, String> {
        val headers = linkedMapOf<String, String>()
        a.get("headers")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (k, v) ->
            if (!HEADER_NAME.matches(k)) throw JsRefused("$name: header name $k")
            if (k.lowercase() in REFUSED_HEADERS) throw JsRefused("$name: header $k is not allowed")
            val value = v.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("$name: header $k: a text")
            if (value.any { it == '\r' || it == '\n' }) throw JsRefused("$name: header $k: one line")
            headers[k] = value
        }
        if (headers.size > MAX_HEADERS) throw JsRefused("$name: at most $MAX_HEADERS headers")
        return headers
    }

    /**
     * `upload(url, {method, headers, fields, file})`: a multipart/form-data request ([Multipart]) to a host `fetch`
     * may reach, under the same permission and limits; [boundary] separates the parts (a test gives its own).
     */
    fun parseUpload(argsJson: String, boundary: String, allowed: (host: String) -> String?): FetchRequest {
        val a = runCatching { gson.fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: throw JsRefused("$UPLOAD: bad arguments")
        val (url, host) = target(a, UPLOAD, allowed)
        val method = a.get("method")?.takeIf { it.isJsonPrimitive }?.asString?.uppercase() ?: "POST"
        if (method !in UPLOAD_METHODS) throw JsRefused("$UPLOAD: method one of ${UPLOAD_METHODS.joinToString()}")
        val headers = headers(a, UPLOAD)
        if (headers.keys.any { it.equals("content-type", true) }) throw JsRefused("$UPLOAD: no Content-Type header, the app sets it")
        val fields = linkedMapOf<String, String>()
        a.get("fields")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (k, v) ->
            Multipart.checkName(k, "$UPLOAD: field name")
            fields[k] = v.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("$UPLOAD: field $k: a text")
        }
        if (fields.size > Multipart.MAX_FIELDS) throw JsRefused("$UPLOAD: at most ${Multipart.MAX_FIELDS} fields")
        if (fields.entries.sumOf { it.key.length + it.value.toByteArray().size } > MAX_REQUEST_BYTES) throw JsRefused("$UPLOAD: fields of at most ${MAX_REQUEST_BYTES / 1024} KB")
        val f = a.get("file")?.takeIf { it.isJsonObject }?.asJsonObject ?: throw JsRefused("$UPLOAD: a file ({name, type, base64})")
        fun text(k: String) = f.get(k)?.takeIf { it.isJsonPrimitive }?.asString
        val field = text("field") ?: "file"
        Multipart.checkName(field, "$UPLOAD: file field")
        val name = text("name") ?: throw JsRefused("$UPLOAD: file.name")
        Multipart.checkName(name, "$UPLOAD: file.name")
        val type = text("type") ?: "application/octet-stream"
        if (!MIME.matches(type)) throw JsRefused("$UPLOAD: file.type, a media type (application/octet-stream)")
        val b64 = text("base64") ?: throw JsRefused("$UPLOAD: file.base64")
        if (b64.length > (MAX_UPLOAD_BYTES / 3 + 1) * 4) throw JsRefused("$UPLOAD: a file of at most ${size(MAX_UPLOAD_BYTES)}")
        val bytes = runCatching { java.util.Base64.getDecoder().decode(b64) }.getOrNull() ?: throw JsRefused("$UPLOAD: file.base64 is not base64")
        if (bytes.size > MAX_UPLOAD_BYTES) throw JsRefused("$UPLOAD: a file of at most ${size(MAX_UPLOAD_BYTES)}")
        headers["Content-Type"] = "multipart/form-data; boundary=$boundary"
        return FetchRequest(url, host, method, headers, null, Multipart.encode(boundary, fields, Multipart.Part(field, name, type, bytes)), UPLOAD_TIMEOUT_MS)
    }

    /** "12 KB", "1.5 MB". */
    fun size(bytes: Int): String = if (bytes < 1024 * 1024) "${(bytes + 1023) / 1024} KB" else "%.1f MB".format(java.util.Locale.ROOT, bytes / 1048576.0).replace(".0 ", " ")

    /** The answer as the prelude reads it (`status`, `headers`, `body`). */
    fun payload(r: FetchResponse): String = gson.toJson(mapOf("status" to r.status, "headers" to r.headers, "body" to r.body))

    /** Why [e] failed, for the plugin (an Error) and its page: never the URL. */
    fun failure(e: Throwable, timeoutMs: Int = TIMEOUT_MS): String = when (e) {
        is java.net.SocketTimeoutException -> "fetch: no answer in ${timeoutMs / 1000} s"
        is java.net.UnknownHostException -> "fetch: offline or unknown host"
        is ResponseTooLarge -> "fetch: response over ${MAX_RESPONSE_BYTES / 1024} KB"
        is CookiesOn -> "fetch: refused, the app keeps cookies"
        is IOException -> "fetch: offline (${e.javaClass.simpleName})"
        else -> "fetch: failed (${e.javaClass.simpleName})"
    }

    class ResponseTooLarge : IOException()
    class CookiesOn : IOException()
}

/** [HttpsTransport] over HttpURLConnection: no redirects, no caches, no cookies, the time and size limits. */
object UrlTransport : HttpsTransport {
    override suspend fun send(request: FetchRequest): FetchResponse = withContext(Dispatchers.IO) {
        // HttpURLConnection sends the cookies of a default CookieHandler: with one set, a plugin could read them.
        if (CookieHandler.getDefault() != null) throw JsFetch.CookiesOn()
        val c = URL(request.url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = request.timeoutMs; c.readTimeout = request.timeoutMs
            c.requestMethod = request.method
            request.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val out = request.bytes ?: request.body?.toByteArray()
            out?.let { b -> c.doOutput = true; c.setFixedLengthStreamingMode(b.size); c.outputStream.use { it.write(b) } }
            val status = c.responseCode
            val headers = c.headerFields.filterKeys { it != null && !it.equals("set-cookie", true) && !it.equals("set-cookie2", true) }
                .mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(", ") }
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val bytes = stream?.use { readAtMost(it, JsFetch.MAX_RESPONSE_BYTES) ?: throw JsFetch.ResponseTooLarge() } ?: ByteArray(0)
            FetchResponse(status, headers, bytes.toString(Charsets.UTF_8))
        } finally { c.disconnect() }
    }
}

/** multipart/form-data (RFC 7578) for `upload`: text fields, then one file. Pure; the bytes are exact. */
object Multipart {
    const val MAX_FIELDS = 20
    const val MAX_NAME = 200

    data class Part(val field: String, val fileName: String, val type: String, val bytes: ByteArray)

    /** A field or file name goes in quotes on a header line: no quote, backslash or line break, 1 to [MAX_NAME] characters. */
    fun checkName(name: String, what: String) {
        if (name.isEmpty() || name.length > MAX_NAME || name.any { it == '"' || it == '\\' || it == '\r' || it == '\n' || it.code < 0x20 })
            throw JsRefused("$what: 1 to $MAX_NAME characters, no quote, backslash or line break: $name")
    }

    /** A boundary of 32 random letters and digits after "PulseSquared". */
    fun boundary(random: java.util.Random = java.security.SecureRandom()): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return "PulseSquared" + (1..32).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    fun encode(boundary: String, fields: Map<String, String>, file: Part): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun line(s: String) = out.write((s + "\r\n").toByteArray(Charsets.UTF_8))
        fields.forEach { (k, v) ->
            line("--$boundary")
            line("Content-Disposition: form-data; name=\"$k\"")
            line("")
            line(v)
        }
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"${file.field}\"; filename=\"${file.fileName}\"")
        line("Content-Type: ${file.type}")
        line("")
        out.write(file.bytes)
        line("")
        line("--$boundary--")
        return out.toByteArray()
    }
}
