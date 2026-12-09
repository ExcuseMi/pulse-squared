package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * One `signIn` a JS plugin asked for, checked ([JsSignIn.parse]): [url] the authorize page (with [state]) on [host],
 * a host the plugin may `fetch`; the answer comes to [redirectUri], the plugin's own address in the app.
 */
data class SignInRequest(val plugin: String, val url: String, val host: String, val state: String, val redirectUri: String) {
    /** "signIn www.example.com" for a run line: never the path, the query or the state. */
    fun describe(): String = "${JsSignIn.NAME} $host"
}

/**
 * `signIn({authorizeUrl, redirectUri})` for JS plugins (OAuth with the person's own app at a service): the browser
 * opens the authorize page, the service sends the browser back to `pulsesquared://plugin-signin/<plugin id>`
 * ([PluginSignInActivity]) and the plugin gets the query of that answer (code, state, error). The plugin exchanges
 * the code itself with `fetch`. Needs `permissions.signin: true` and the page's host under `permissions.fetch`, both
 * approved; one sign-in at a time in the app, while the app is in front.
 */
object JsSignIn {
    const val NAME = "signIn"
    const val PERMISSION = "signin"
    /** The service that gives `signIn.redirectUri`. */
    const val REDIRECT_URI = "signIn.redirectUri"
    const val SCHEME = "pulsesquared"
    const val HOST = "plugin-signin"
    const val TIMEOUT_MS = 5 * 60_000L
    const val PER_MINUTE = 3
    const val PER_HOUR = 10
    const val MAX_STATE = 200
    /** The answer's query: at most this many values, each cut at [MAX_VALUE]. */
    const val MAX_PARAMS = 20
    const val MAX_VALUE = 4_000

    /** The one sign-in of the app: the runtime starts it, [PluginSignInActivity] answers it. */
    val shared = SignIns()

    /** The address the answer for plugin [id] comes to. */
    fun redirectUri(id: String): String = "$SCHEME://$HOST/$id"

    private val gson = Gson()

    /**
     * [argsJson] from the prelude for plugin [plugin], as a request [allowed] lets through (the permission of the
     * page's host) and [refused] (the sign-in permission; null: allowed), else [JsRefused]. Without a state in the
     * page's address one of [newState] is added; the answer must carry it.
     */
    fun parse(argsJson: String, plugin: String, refused: () -> String?, allowed: (host: String) -> String?, newState: () -> String = ::randomState): SignInRequest {
        val a = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("$NAME: bad arguments")
        refused()?.let { throw JsRefused(it) }
        val url = a.get("authorizeUrl")?.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("$NAME({authorizeUrl}): the sign-in page's address")
        val (_, host) = JsFetch.checkUrl(url, NAME, allowed)
        val u = URI(url)
        if (u.rawFragment != null) throw JsRefused("$NAME: no # part in authorizeUrl")
        val own = redirectUri(plugin)
        a.get("redirectUri")?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it != own) throw JsRefused("$NAME: redirectUri is $own") }
        val query = query(u.rawQuery)
        query["redirect_uri"]?.let { if (it != own) throw JsRefused("$NAME: redirect_uri in authorizeUrl is $own") }
        val given = query["state"]
        if (given != null && (given.isEmpty() || given.length > MAX_STATE)) throw JsRefused("$NAME: state of 1 to $MAX_STATE characters")
        val state = given ?: newState()
        val full = if (given != null) url else url + (if (u.rawQuery.isNullOrEmpty()) (if (url.endsWith("?")) "" else "?") else "&") + "state=" + URLEncoder.encode(state, "UTF-8")
        return SignInRequest(plugin, full, host, state, own)
    }

    /** The decoded values of a query ("a=1&b=x%20y"); the first of a repeated name. */
    fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.isNotEmpty() }.mapNotNull { p ->
        val k = p.substringBefore('=')
        val v = if ('=' in p) p.substringAfter('=') else ""
        runCatching { URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }.getOrNull()
    }.distinctBy { it.first }.toMap(LinkedHashMap())

    /** 32 random letters and digits. */
    fun randomState(): String = Multipart.boundary().removePrefix("PulseSquared")

    /**
     * Opens [url] in the browser from [context] (a Custom Tab where the browser has them): null when opened, else why
     * not. Only while the app is [shown] (a button on the plugin's page).
     */
    fun openBrowser(context: android.content.Context?, shown: Boolean, url: String): String? {
        if (!shown) return "only while the app is open (a button on the plugin's page)"
        val ctx = context ?: return "not available"
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            // A Custom Tab without the support library: the session extra (a null binder) asks the browser for one.
            .putExtras(android.os.Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        return try { ctx.startActivity(intent); null } catch (e: android.content.ActivityNotFoundException) { "no browser" }
    }

    /** The answer's values as the prelude reads them. */
    fun payload(params: Map<String, String>): String = gson.toJson(params)
}

/**
 * The sign-in that waits for its answer: one at a time. [run] opens the page and waits at most [timeoutMs];
 * [redirect] hands it an answer that came to the app.
 */
class SignIns(private val timeoutMs: Long = JsSignIn.TIMEOUT_MS) {
    private class Pending(val request: SignInRequest, val answer: CompletableDeferred<Served>)

    private var pending: Pending? = null

    /** What became of an answer that came to the app ([redirect]). */
    enum class Redirect { DELIVERED, STATE_MISMATCH, NONE_WAITING, NOT_OURS }

    /** Whether a sign-in waits now. */
    val waiting: Boolean get() = synchronized(this) { pending != null }

    /** Opens [r]'s page with [open] (null: opened, else why not) and waits for its answer. */
    suspend fun run(r: SignInRequest, open: (url: String) -> String?): Served {
        val p = Pending(r, CompletableDeferred())
        synchronized(this) {
            if (pending != null) return Served(false, "${JsSignIn.NAME}: another sign-in is open, finish that one first", r.describe() + ": another one is open")
            pending = p
        }
        try {
            open(r.url)?.let { why -> return Served(false, "${JsSignIn.NAME}: $why", r.describe() + ": not opened, $why") }
            return withTimeoutOrNull(timeoutMs) { p.answer.await() }
                ?: Served(false, "${JsSignIn.NAME}: no answer in ${timeoutMs / 60_000} minutes", r.describe() + ": no answer in time")
        } finally {
            synchronized(this) { if (pending === p) pending = null }
        }
    }

    /**
     * An answer at [uri] (`pulsesquared://plugin-signin/<plugin id>?code=...&state=...`): the waiting sign-in of that
     * plugin gets its query when the state is its own, else it fails (a stray or forged answer never passes).
     */
    fun redirect(uri: String): Redirect {
        val u = runCatching { URI(uri) }.getOrNull() ?: return Redirect.NOT_OURS
        if (u.scheme != JsSignIn.SCHEME || u.host != JsSignIn.HOST) return Redirect.NOT_OURS
        val plugin = u.path.orEmpty().trim('/')
        val p = synchronized(this) { pending?.takeIf { it.request.plugin == plugin } } ?: return Redirect.NONE_WAITING
        val params = JsSignIn.query(u.rawQuery).entries.take(JsSignIn.MAX_PARAMS).associate { it.key.take(100) to it.value.take(JsSignIn.MAX_VALUE) }
        if (params["state"] != p.request.state) {
            p.answer.complete(Served(false, "${JsSignIn.NAME}: the answer's state does not match, sign in again", p.request.describe() + ": state does not match"))
            return Redirect.STATE_MISMATCH
        }
        val what = params["error"]?.let { "error ${it.take(60)}" } ?: if ("code" in params) "code received" else "answered"
        p.answer.complete(Served(true, JsSignIn.payload(params), p.request.describe() + ": $what"))
        return Redirect.DELIVERED
    }
}
