package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList

/** fetch: permission, limits, offline, bad input, secrets; the code after await runs as a call of its own. */
class FetchServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private class Recording(private val answer: (FetchRequest) -> FetchResponse) : HttpsTransport {
        val sent = CopyOnWriteArrayList<FetchRequest>()
        override suspend fun send(request: FetchRequest): FetchResponse { sent += request; return answer(request) }
    }

    private fun plugin(code: String, hosts: String = "api.example.com", extra: String = "") = StoredPlugin(
        "fetcher",
        PluginFiles(
            mapOf(
                Manifest.FILE to """
                    id: fetcher
                    name: Fetcher
                    version: 0.1.0
                    spi: ${PluginApi.VERSION}
                    permissions:
                      events: [WATCH_BUTTON_PRESSED]
                      actions: [watch.notify]
                      fetch: [$hosts]
                """.trimIndent() + extra,
                "index.js" to code,
            ),
        ),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.notify", "fetch:api.example.com"),
    )

    private fun runtime(transport: HttpsTransport, p: StoredPlugin): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.services = JsServices(transport) } to host
    }

    /** All lines of the plugin's runs, oldest first, once [until] holds (the answer arrives off the event's call). */
    private fun lines(rt: JsRuntimePlugin, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 5_000
        while (true) {
            val all = rt.views["fetcher"]?.runs.orEmpty().reversed().flatMap { r -> r.lines + listOfNotNull(r.error?.let { "error: $it" }) }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private val ok = Recording { FetchResponse(200, mapOf("content-type" to "application/json"), """{"temp": 21}""") }

    @Test fun theAnswerReachesTheCodeAfterAwaitAndItsActionIsAboutTheEventsWatch() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const r = await fetch('https://api.example.com/now?city=oakvale', { headers: { Accept: 'application/json' } });
              const j = await r.json();
              watch.notify('Weather', 'temp ' + j.temp + ' ' + r.status + ' ' + r.ok, { reason: 'fetched' });
            });
        """.trimIndent()
        val (rt, host) = runtime(ok, plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { host.writes.isNotEmpty() }
        assertEquals("temp 21 200 true", (host.writes.single().what as WatchNotification).text)
        assertEquals(w, host.writes.single().watch)
        assertEquals("e1", host.writes.single().context?.causedBy)
        assertEquals("application/json", ok.sent.single().headers["Accept"])
        // The run lines name the host, never the path or query.
        assertTrue(all.toString(), all.contains("fetch GET api.example.com/…: 200"))
        assertFalse(all.toString(), all.any { "oakvale" in it })
    }

    @Test fun aHostNotListedOrNotApprovedIsRefusedAndNothingIsSent() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              for (const u of ['https://evil.example.org/x', 'https://other.example.com/']) {
                try { await fetch(u); } catch (e) { log(e.message); }
              }
            });
        """.trimIndent()
        val (rt, host) = runtime(ok, plugin(code, hosts = "api.example.com, other.example.com"))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { it.count { l -> l.startsWith("log:") } >= 2 }
        assertTrue(all.toString(), all.contains("log: not in manifest.yaml: fetch:evil.example.org"))
        assertTrue(all.toString(), all.contains("log: not approved: fetch:other.example.com"))
        assertTrue(ok.sent.isEmpty())
    }

    @Test fun badInputIsRefusedWithItsReason() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const tries = [
                ['http://api.example.com/', {}],
                ['https://10.0.0.1/', {}],
                ['https://api.example.com:8443/', {}],
                ['https://user:pw@api.example.com/', {}],
                ['https://api.example.com/', { method: 'TRACE' }],
                ['https://api.example.com/', { headers: { Cookie: 'a=b' } }],
                ['https://api.example.com/', { headers: { 'X-A': 'one\r\nHost: x' } }],
                ['https://api.example.com/', { body: 'x' }],
                ['https://api.example.com/', { method: 'POST', body: 'x'.repeat(${JsFetch.MAX_REQUEST_BYTES + 1}) }],
                ['not a url', {}],
              ];
              for (const [u, i] of tries) { try { await fetch(u, i); log('sent'); } catch (e) { log(e.message); } }
            });
        """.trimIndent()
        val (rt, host) = runtime(ok, plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        val logs = lines(rt) { it.count { l -> l.startsWith("log:") } >= 10 }.filter { it.startsWith("log:") }.map { it.removePrefix("log: ") }
        assertEquals(
            listOf(
                "fetch: https only", "fetch: a host name (10.0.0.1 is not one)", "fetch: port 443 only", "fetch: no user name or password in the URL",
                "fetch: method one of GET, POST, PUT, PATCH, DELETE, HEAD", "fetch: header Cookie is not allowed", "fetch: header X-A: one line",
                "fetch: no body with GET", "fetch: a body of at most 64 KB", "fetch: not a URL",
            ),
            logs,
        )
        assertTrue(ok.sent.isEmpty())
    }

    @Test fun offlineRejectsAndThePluginGoesOn() = runBlocking {
        val offline = Recording { throw UnknownHostException("api.example.com") }
        val code = "on('WATCH_BUTTON_PRESSED', async () => { try { await fetch('https://api.example.com/'); } catch (e) { log('caught ' + e.message); } });"
        val (rt, host) = runtime(offline, plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { it.any { l -> l.startsWith("log: caught") } }
        assertTrue(all.toString(), all.contains("log: caught fetch: offline or unknown host"))
        assertEquals("Aan", rt.views["fetcher"]!!.status)
        // A failure the code does not catch is no error of the plugin either: it keeps running.
        val (rt2, host2) = runtime(offline, plugin("on('WATCH_BUTTON_PRESSED', () => { fetch('https://api.example.com/'); });"))
        rt2.activate(host2)
        rt2.onEvent(press)
        lines(rt2) { it.any { l -> "offline" in l } }
        assertTrue(rt2.views["fetcher"]!!.stored.on)
    }

    @Test fun limitsWaitingRateAndSizeAndNoRequestAtTheTopLevel() = runBlocking {
        // A server that never answers in time keeps every request waiting.
        val slow = Recording { Thread.sleep(400); FetchResponse(200, emptyMap(), "") }
        val code = """
            on('WATCH_BUTTON_PRESSED', () => {
              for (let i = 0; i < ${UserPluginRunner.MAX_WAITING + 1}; i++) fetch('https://api.example.com/' + i).catch((e) => log(e.message));
            });
        """.trimIndent()
        val (rt, host) = runtime(slow, plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { it.any { l -> "requests waiting" in l } }
        assertTrue(all.toString(), all.contains("log: more than ${UserPluginRunner.MAX_WAITING} requests waiting"))

        val limit = ActionLimit(2, 100, what = "requests")
        val r = UserPluginRunner(
            (ManifestParser.parse(plugin("").files.manifestText!!) as ManifestResult.Ok).manifest,
            "on('WATCH_BUTTON_PRESSED', () => { for (let i = 0; i < 3; i++) fetch('https://api.example.com/').catch((e) => log(e.message)); });",
            setOf("event:WATCH_BUTTON_PRESSED", "fetch:api.example.com"), QuickJsEngine(), requestLimit = limit,
        )
        assertEquals(null, r.start())
        val out = r.handle("WATCH_BUTTON_PRESSED", JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0))!!
        assertEquals(2, out.requests.size)
        assertEquals(listOf("rate limit: more than 2 requests a minute"), out.logs)
        r.close()

        assertEquals("fetch: response over 256 KB", JsFetch.failure(JsFetch.ResponseTooLarge()))
        assertEquals(null, readAtMost(ByteArray(JsFetch.MAX_RESPONSE_BYTES + 1).inputStream(), JsFetch.MAX_RESPONSE_BYTES))
    }

    @Test fun aRequestAtTheTopLevelIsRefused() = runBlocking {
        val m = (ManifestParser.parse(plugin("").files.manifestText!!) as ManifestResult.Ok).manifest
        val code = "let why = 'sent'; fetch('https://api.example.com/').catch((e) => { why = e.message; }); on('WATCH_BUTTON_PRESSED', () => log(why));"
        val r = UserPluginRunner(m, code, setOf("event:WATCH_BUTTON_PRESSED", "fetch:api.example.com"), QuickJsEngine())
        assertEquals(null, r.start())
        val out = r.handle("WATCH_BUTTON_PRESSED", JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0))!!
        assertEquals(listOf("fetch: only inside a handler, not at the top level"), out.logs)
        assertTrue(out.requests.isEmpty())
        r.close()
    }

    @Test fun aSecretSettingIsNeverInALogLineOrRunRecordAndIsKeptApart() = runBlocking {
        val token = "s3cr3t-token-value-1234567890"
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              log('token is ' + settings.token);
              const r = await fetch('https://api.example.com/', { headers: { Authorization: 'Bearer ' + settings.token } });
              log('after ' + settings.token);
              throw new Error('bad ' + settings.token);
            });
        """.trimIndent()
        val p = plugin(code, extra = "\nsettings:\n  - key: token\n    type: secret\n    label: Token")
        val (rt, host) = runtime(ok, p)
        rt.activate(host)
        rt.setSetting("fetcher", "token", token, pack = false)
        rt.onEvent(press)
        val all = lines(rt) { it.any { l -> l.startsWith("error:") } }
        assertEquals("Bearer $token", ok.sent.single().headers["Authorization"])
        assertTrue(all.toString(), all.contains("log: token is ${Secrets.MARK}") && all.contains("log: after ${Secrets.MARK}"))
        assertTrue(all.toString(), all.any { it.startsWith("error:") && Secrets.MARK in it })
        assertFalse(all.toString(), all.any { token in it })
        // Stored under a key named secret (never exported), not with the plain settings.
        val keys = host.storage().keys().filter { host.storage().get(it)?.contains(token) == true }
        assertEquals(listOf("fetcher.secret"), keys)
    }

    @Test fun theManifestListsHostsAsPermissionsAndRefusesBadOnes() {
        val m = (ManifestParser.parse(plugin("").files.manifestText!!) as ManifestResult.Ok).manifest
        assertEquals(listOf("api.example.com"), m.fetch)
        assertTrue("fetch:api.example.com" in m.permissions)
        for (bad in listOf("https://api.example.com", "api.example.com/x", "10.0.0.1", "localhost", "API.example.com", "api.example.com:443")) {
            val r = ManifestParser.parse(plugin("", hosts = "'$bad'").files.manifestText!!)
            assertTrue(bad, r is ManifestResult.Invalid && r.errors.single().field == "permissions.fetch")
        }
    }
}
