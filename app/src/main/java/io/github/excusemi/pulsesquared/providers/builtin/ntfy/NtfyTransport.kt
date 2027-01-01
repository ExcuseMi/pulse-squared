package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/** How ntfy is reached; tests use fixtures. Blocking: call off the main thread. */
interface NtfyTransport {
    /** One GET with [headers]; the whole body. */
    fun get(url: String, headers: Map<String, String>): NtfyResponse

    /**
     * Opens [url] as a stream and calls [onLine] for each line while it stays open. Returns when the server closes it,
     * the connection drops, or [stop] is called (code -1). A non-200 reply returns at once with its body.
     */
    fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit): NtfyResponse
}

/** Stops a running [NtfyTransport.stream] from another thread. */
class NtfyStop {
    @Volatile var stopped: Boolean = false
        private set
    private var onStop: (() -> Unit)? = null

    @Synchronized fun onStop(action: () -> Unit) {
        if (stopped) action() else onStop = action
    }

    @Synchronized fun stop() {
        stopped = true
        onStop?.invoke()
        onStop = null
    }
}

/** [NtfyTransport] on OkHttp. The stream's read timeout outlasts ntfy's 45 s keepalive, so a dead link ends it. */
class OkHttpNtfyTransport(base: OkHttpClient = OkHttpClient()) : NtfyTransport {
    companion object {
        /** The most of a poll's answer that is read: 2 MB, far over any list of cached messages. */
        const val MAX_BODY = 2L * 1024 * 1024
    }

    private val poll = base.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val live = base.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(100, TimeUnit.SECONDS).build()

    private fun request(url: String, headers: Map<String, String>): Request =
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.header("User-Agent", "PulseSquared").build()

    override fun get(url: String, headers: Map<String, String>): NtfyResponse = try {
        poll.newCall(request(url, headers)).execute().use { r ->
            // At most [MAX_BODY] of the answer is read: a server's answer never fills the memory.
            NtfyResponse(r.code, r.peekBody(MAX_BODY).string(), truncated = r.header("X-Messages-Truncated") == "1")
        }
    } catch (e: IOException) {
        NtfyResponse(0, failure = e.javaClass.simpleName)
    }

    override fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit): NtfyResponse {
        val call: Call = live.newCall(request(url, headers))
        stop.onStop { call.cancel() }
        return try {
            call.execute().use { r ->
                if (r.code != 200) return NtfyResponse(r.code, r.body?.string().orEmpty())
                val source = r.body?.source() ?: return NtfyResponse(r.code)
                while (!stop.stopped) {
                    val line = source.readUtf8Line() ?: break
                    if (line.isNotBlank()) onLine(line)
                }
                if (stop.stopped) NtfyResponse(-1, failure = "stopped") else NtfyResponse(200, failure = "closed by the server")
            }
        } catch (e: IOException) {
            if (stop.stopped) NtfyResponse(-1, failure = "stopped") else NtfyResponse(0, failure = e.javaClass.simpleName)
        }
    }
}
