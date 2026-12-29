package io.github.excusemi.pulsesquared.messages

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One HTTP request a way to send makes. [body] null: none (GET). Its URL and headers may hold a secret: never logged. */
data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val contentType: String = "application/json; charset=utf-8",
    /** The most of the answer kept, in characters: a send's answer is short, a list (Talk's conversations) is long. */
    val maxReply: Int = 4000,
)

/** The answer: [code] 0 when there was none ([failure] says why, an exception's name). */
data class HttpReply(val code: Int, val body: String = "", val failure: String? = null, val contentType: String? = null) {
    val ok: Boolean get() = code in 200..299
}

/** How the ways to send reach the network; tests give a fake. Blocking: call off the main thread. */
fun interface HttpTransport {
    fun send(request: HttpRequest): HttpReply
}

/** At most [max] characters of [reader]: a large answer (a download) is never read whole into memory. */
internal fun readAtMost(reader: java.io.Reader, max: Int): String {
    val out = StringBuilder()
    val buf = CharArray(8192)
    while (out.length < max) {
        val n = reader.read(buf, 0, minOf(buf.size, max - out.length))
        if (n < 0) break
        out.append(buf, 0, n)
    }
    return out.toString()
}

/** [HttpTransport] on OkHttp with short timeouts, so a send never hangs the step. */
class OkHttpTransport(base: OkHttpClient = OkHttpClient()) : HttpTransport {
    private val client = base.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS).build()

    override fun send(request: HttpRequest): HttpReply = try {
        val body = request.body?.toRequestBody(request.contentType.toMediaType())
        val r = Request.Builder().url(request.url).method(request.method, body)
            .apply { request.headers.forEach { (k, v) -> header(k, v) } }.header("User-Agent", "PulseSquared").build()
        client.newCall(r).execute().use { HttpReply(it.code, it.body?.charStream()?.use { b -> readAtMost(b, request.maxReply) }.orEmpty(), contentType = it.header("Content-Type")) }
    } catch (e: IOException) {
        HttpReply(0, failure = e.javaClass.simpleName)
    } catch (e: IllegalArgumentException) {
        HttpReply(0, failure = "not a valid address")
    }
}

/** An HTTP answer as a [SendResult]: 2xx sent; 401/403 refused login; [addressCodes] refused recipient; else a server error. Pure. */
object HttpResults {
    fun of(r: HttpReply, addressCodes: Set<Int> = setOf(404), detail: (HttpReply) -> String = { "HTTP ${it.code}" }): SendResult = when {
        r.ok -> SendResult.Sent
        r.code == 0 -> if (r.failure == "not a valid address") SendResult.Failed(SendFailure.SETUP, "not a valid address")
            else SendResult.Failed(SendFailure.NO_NETWORK, r.failure ?: "no answer")
        r.code == 401 || r.code == 403 -> SendResult.Failed(SendFailure.AUTH, detail(r))
        r.code in addressCodes -> SendResult.Failed(SendFailure.ADDRESS, detail(r))
        else -> SendResult.Failed(SendFailure.SERVER, detail(r))
    }

    /** Several sends (one per recipient): the first failure, else one not known, else sent. */
    fun all(results: List<SendResult>): SendResult = results.firstOrNull { it is SendResult.Failed } ?: results.firstOrNull { !it.ok } ?: SendResult.Sent

    /** A text as a JSON string, quotes included. */
    fun json(text: String): String = com.google.gson.JsonPrimitive(text).toString()
}
