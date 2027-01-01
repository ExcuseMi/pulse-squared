package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** upload (multipart), workoutFile and signIn: permissions, limits, exact bytes, the sign-in's answer and its state. */
class UploadServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private class Recording(private val answer: (FetchRequest) -> FetchResponse = { FetchResponse(201, emptyMap(), """{"id": 7}""") }) : HttpsTransport {
        val sent = CopyOnWriteArrayList<FetchRequest>()
        override suspend fun send(request: FetchRequest): FetchResponse { sent += request; return answer(request) }
    }

    private val all = setOf("event:WATCH_BUTTON_PRESSED", "fetch:www.strava.com", "history:workouts", "files:workouts", "signin")

    private fun plugin(code: String, perms: String = "fetch: [www.strava.com]\n  history: [workouts]\n  files: [workouts]\n  signin: true", approved: Set<String> = all) = StoredPlugin(
        "strava_up",
        PluginFiles(
            mapOf(
                Manifest.FILE to "id: strava_up\nname: Strava up\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  $perms\n",
                "index.js" to code,
            ),
        ),
        on = true, approved = approved,
    )

    private fun manifest(perms: String = "fetch: [www.strava.com]\n  history: [workouts]\n  files: [workouts]\n  signin: true") =
        (ManifestParser.parse(plugin("", perms).files.manifestText!!) as ManifestResult.Ok).manifest

    private val fit = ByteArray(300) { (it * 7).toByte() }

    private fun runtime(p: StoredPlugin, transport: HttpsTransport = Recording(), files: WorkoutFileSource? = WorkoutFileSource { _, id, f ->
        if (id == "1764400000000-1") PluginResult.Ok(WorkoutFile("pulse-squared-running-2025-11-29-0706.$f", "application/vnd.ant.fit", fit)) else PluginResult.Failed(FailReason.INVALID, "no stored workout $id")
    }): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.services = JsServices(transport).apply { workoutFiles = files } } to host
    }

    private fun lines(rt: JsRuntimePlugin, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 5_000
        while (true) {
            val all = rt.views["strava_up"]?.runs.orEmpty().reversed().flatMap { r -> r.lines + listOfNotNull(r.error?.let { "error: $it" }) }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private fun logs(rt: JsRuntimePlugin, n: Int) = lines(rt) { it.count { l -> l.startsWith("log:") } >= n }.filter { it.startsWith("log:") }.map { it.removePrefix("log: ") }

    /** Waits at most 5 s for [ok]; a test never hangs on it. */
    private fun waitFor(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) { if (System.currentTimeMillis() > end) throw AssertionError("not in 5 s"); Thread.sleep(5) }
    }

    // Multipart

    @Test fun multipartIsByteExact() {
        val body = Multipart.encode("B0und", linkedMapOf("data_type" to "fit", "name" to "Run é"), Multipart.Part("file", "a.fit", "application/vnd.ant.fit", byteArrayOf(0, 13, 10, -1)))
        val expected = "--B0und\r\nContent-Disposition: form-data; name=\"data_type\"\r\n\r\nfit\r\n" +
            "--B0und\r\nContent-Disposition: form-data; name=\"name\"\r\n\r\nRun é\r\n" +
            "--B0und\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.fit\"\r\nContent-Type: application/vnd.ant.fit\r\n\r\n"
        assertArrayEquals(expected.toByteArray(Charsets.UTF_8) + byteArrayOf(0, 13, 10, -1) + "\r\n--B0und--\r\n".toByteArray(), body)
    }

    @Test fun anUploadIsCheckedAndGetsItsContentType() {
        val ok: (String) -> String? = { null }
        val b64 = Base64.getEncoder().encodeToString(fit)
        val r = JsFetch.parseUpload("""{"url":"https://www.strava.com/api/v3/uploads","headers":{"Authorization":"Bearer x"},"fields":{"data_type":"fit"},"file":{"name":"a.fit","base64":"$b64"}}""", "BB", ok)
        assertEquals("POST", r.method)
        assertEquals("multipart/form-data; boundary=BB", r.headers["Content-Type"])
        assertArrayEquals(Multipart.encode("BB", mapOf("data_type" to "fit"), Multipart.Part("file", "a.fit", "application/octet-stream", fit)), r.bytes)
        assertEquals(JsFetch.UPLOAD_TIMEOUT_MS, r.timeoutMs)
        assertEquals("POST www.strava.com/… (upload 1 KB)", r.describe())
        fun why(args: String) = runCatching { JsFetch.parseUpload(args, "BB", ok) }.exceptionOrNull()?.message
        val u = "\"url\":\"https://www.strava.com/x\""
        assertEquals("upload: a file ({name, type, base64})", why("{$u}"))
        assertEquals("upload: file.base64 is not base64", why("{$u,\"file\":{\"name\":\"a\",\"base64\":\"!!\"}}"))
        assertEquals("upload: method one of POST, PUT", why("{$u,\"method\":\"GET\",\"file\":{\"name\":\"a\",\"base64\":\"\"}}"))
        assertEquals("upload: no Content-Type header, the app sets it", why("{$u,\"headers\":{\"content-type\":\"x\"},\"file\":{\"name\":\"a\",\"base64\":\"\"}}"))
        assertTrue(why("{$u,\"file\":{\"name\":\"a\\\"b\",\"base64\":\"\"}}")!!.startsWith("upload: file.name"))
        assertTrue(why("{$u,\"fields\":{\"x\\r\\n\":\"1\"},\"file\":{\"name\":\"a\",\"base64\":\"\"}}")!!.startsWith("upload: field name"))
        assertEquals("upload: https only", why("{\"url\":\"http://www.strava.com/\",\"file\":{\"name\":\"a\",\"base64\":\"\"}}"))
        val big = Base64.getEncoder().encodeToString(ByteArray(JsFetch.MAX_UPLOAD_BYTES + 1))
        assertEquals("upload: a file of at most 2 MB", why("{$u,\"file\":{\"name\":\"a\",\"base64\":\"$big\"}}"))
        assertEquals("not approved", runCatching { JsFetch.parseUpload("{$u,\"file\":{\"name\":\"a\",\"base64\":\"\"}}", "BB") { "not approved" } }.exceptionOrNull()?.message)
    }

    // workoutFile and upload in the runtime

    @Test fun aWorkoutFileGoesUpAsTheSameBytes() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const f = await workoutFile('1764400000000-1', 'fit');
              log(f.name + ' ' + f.type + ' ' + f.size);
              const r = await upload('https://www.strava.com/api/v3/uploads', { headers: { Authorization: 'Bearer t' }, fields: { data_type: 'fit', external_id: f.name },
                file: { name: f.name, type: f.type, base64: f.base64 } });
              log('status ' + r.status + ' ' + (await r.json()).id);
            });
        """.trimIndent()
        val t = Recording()
        val (rt, host) = runtime(plugin(code), t)
        rt.activate(host)
        rt.onEvent(press)
        val l = lines(rt) { it.any { x -> x.startsWith("log: status") } }
        assertTrue(l.toString(), l.contains("log: pulse-squared-running-2025-11-29-0706.fit application/vnd.ant.fit 300"))
        assertTrue(l.toString(), l.contains("log: status 201 7"))
        assertTrue(l.toString(), l.contains("workoutFile fit 1764400000000-1: 1 KB"))
        val sent = t.sent.single()
        val boundary = sent.headers.getValue("Content-Type").substringAfter("boundary=")
        assertArrayEquals(
            Multipart.encode(boundary, linkedMapOf("data_type" to "fit", "external_id" to "pulse-squared-running-2025-11-29-0706.fit"), Multipart.Part("file", "pulse-squared-running-2025-11-29-0706.fit", "application/vnd.ant.fit", fit)),
            sent.bytes,
        )
        assertEquals("Bearer t", sent.headers["Authorization"])
    }

    @Test fun workoutFileIsRefusedWithoutItsPermissions() = runBlocking {
        val code = "on('WATCH_BUTTON_PRESSED', async () => { try { await workoutFile('1764400000000-1'); log('read'); } catch (e) { log(e.message); } });"
        suspend fun refusal(p: StoredPlugin): String {
            val (rt, host) = runtime(p)
            rt.activate(host)
            rt.onEvent(press)
            return logs(rt, 1).single()
        }
        assertEquals("not in manifest.yaml: files:workouts", refusal(plugin(code, perms = "history: [workouts]")))
        assertEquals("not approved: files:workouts", refusal(plugin(code, approved = all - "files:workouts")))
        assertEquals("not approved: history:workouts", refusal(plugin(code, approved = all - "history:workouts")))
        assertEquals("read", refusal(plugin(code)))
        // files without history in the manifest is an error of the manifest.
        val bad = ManifestParser.parse(plugin("", perms = "files: [workouts]").files.manifestText!!)
        assertTrue(bad.toString(), bad is ManifestResult.Invalid && bad.errors.single().field == "permissions.files")
        assertTrue("files:workouts" in manifest().permissions && "signin" in manifest().permissions)
    }

    @Test fun workoutFileChecksItsInputAndTheHostsAnswer() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              for (const [id, f] of [['x', 'fit'], ['1764400000000-1', 'csv'], ['1764400000000-2', 'tcx']]) {
                try { await workoutFile(id, f); log('read'); } catch (e) { log(e.message); }
              }
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        assertEquals(
            listOf("workoutFile(id, format): id of a workout of history(\"workouts\")", "workoutFile(id, format): format one of fit, gpx, tcx", "workoutFile: no stored workout 1764400000000-2"),
            logs(rt, 3),
        )
    }

    @Test fun workoutFileAndUploadLimits() = runBlocking {
        val m = manifest()
        val code = """
            on('WATCH_BUTTON_PRESSED', () => {
              for (let i = 0; i < 3; i++) workoutFile('1764400000000-1').catch((e) => log(e.message));
              const file = { name: 'a.fit', base64: 'AAAA' };
              for (let i = 0; i < 2; i++) fetch('https://www.strava.com/').catch((e) => log(e.message));
              for (let i = 0; i < 2; i++) upload('https://www.strava.com/', { file }).catch((e) => log(e.message));
            });
        """.trimIndent()
        val r = UserPluginRunner(m, code, all, QuickJsEngine())
        assertEquals(null, r.start())
        val out = r.handle("WATCH_BUTTON_PRESSED", JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0))!!
        // workoutFile: its own waiting count; an upload counts as a fetch.
        assertEquals(listOf("more than ${JsWorkoutFile.MAX_WAITING} workout files waiting", "more than ${UserPluginRunner.MAX_WAITING} requests waiting"), out.logs)
        assertEquals(listOf("workoutFile", "workoutFile", "fetch", "fetch", "fetch"), out.requests.map { it.name })
        r.close()

        val limited = UserPluginRunner(m, "on('WATCH_BUTTON_PRESSED', () => { for (let i = 0; i < 2; i++) workoutFile('1764400000000-1').catch((e) => log(e.message)); });",
            all, QuickJsEngine(), workoutFileLimit = ActionLimit(1, 100, what = "workout files"))
        assertEquals(null, limited.start())
        assertEquals(listOf("rate limit: more than 1 workout files a minute"), limited.handle("WATCH_BUTTON_PRESSED", JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0))!!.logs)
        limited.close()
    }

    @Test fun aFileAtTheCapPassesThroughTheContext() = runBlocking {
        val big = ByteArray(JsWorkoutFile.MAX_BYTES) { (it % 251).toByte() }
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const f = await workoutFile('1764400000000-1', 'gpx');
              const r = await upload('https://www.strava.com/api/v3/uploads', { fields: { data_type: 'gpx' }, file: { name: f.name, base64: f.base64 } });
              log('status ' + r.status);
            });
        """.trimIndent()
        val t = Recording()
        val (rt, host) = runtime(plugin(code), t, WorkoutFileSource { _, _, _ -> PluginResult.Ok(WorkoutFile("w.gpx", "application/gpx+xml", big)) })
        rt.activate(host)
        rt.onEvent(press)
        val l = lines(rt) { it.any { x -> x.startsWith("log: status") || x.startsWith("error:") } }
        assertTrue(l.toString(), l.contains("log: status 201"))
        assertTrue(t.sent.single().bytes!!.size > big.size)
    }

    @Test fun aDryRunUploadsNothing() = runBlocking {
        val code = "on('WATCH_BUTTON_PRESSED', () => { upload('https://www.strava.com/api/v3/uploads', { file: { name: 'a.fit', base64: 'AAAA' } }); });"
        val t = Recording()
        val (rt, host) = runtime(plugin(code), t)
        rt.activate(host)
        rt.dryRun("strava_up")
        val dry = rt.views["strava_up"]!!.runs.first()
        assertTrue(dry.lines.toString(), dry.dry && dry.lines.contains("would fetch POST www.strava.com/… (upload 1 KB)"))
        Thread.sleep(200)
        assertTrue(t.sent.isEmpty())
    }

    // signIn

    private val authorize = "https://www.strava.com/oauth/mobile/authorize?client_id=1&response_type=code&scope=activity:write"

    @Test fun signInParsesAddsAStateAndRefuses() {
        val ok: () -> String? = { null }
        val allowed: (String) -> String? = { h -> if (h == "www.strava.com") null else "not in manifest.yaml: fetch:$h" }
        val r = JsSignIn.parse("""{"authorizeUrl":"$authorize&redirect_uri=pulsesquared%3A%2F%2Fplugin-signin%2Fstrava_up"}""", "strava_up", ok, allowed) { "S1" }
        assertEquals("$authorize&redirect_uri=pulsesquared%3A%2F%2Fplugin-signin%2Fstrava_up&state=S1", r.url)
        assertEquals("S1", r.state)
        assertEquals("pulsesquared://plugin-signin/strava_up", r.redirectUri)
        assertEquals("signIn www.strava.com", r.describe())
        assertEquals("own", JsSignIn.parse("""{"authorizeUrl":"$authorize&state=own"}""", "strava_up", ok, allowed).state)
        fun why(args: String, refused: () -> String? = ok) = runCatching { JsSignIn.parse(args, "strava_up", refused, allowed) }.exceptionOrNull()?.message
        assertEquals("not approved: signin", why("""{"authorizeUrl":"$authorize"}""") { "not approved: signin" })
        assertEquals("not in manifest.yaml: fetch:evil.example.com", why("""{"authorizeUrl":"https://evil.example.com/a"}"""))
        assertEquals("signIn: https only", why("""{"authorizeUrl":"http://www.strava.com/a"}"""))
        assertEquals("signIn: redirectUri is pulsesquared://plugin-signin/strava_up", why("""{"authorizeUrl":"$authorize","redirectUri":"pulsesquared://plugin-signin/other"}"""))
        assertEquals("signIn: redirect_uri in authorizeUrl is pulsesquared://plugin-signin/strava_up", why("""{"authorizeUrl":"$authorize&redirect_uri=https%3A%2F%2Fx.example.com"}"""))
        assertEquals("signIn({authorizeUrl}): the sign-in page's address", why("{}"))
        // signin needs a fetch host in the manifest.
        val bad = ManifestParser.parse(plugin("", perms = "signin: true").files.manifestText!!)
        assertTrue(bad.toString(), bad is ManifestResult.Invalid && bad.errors.single().field == "permissions.signin")
    }

    private fun request(state: String = "S1") = SignInRequest("strava_up", "$authorize&state=$state", "www.strava.com", state, JsSignIn.redirectUri("strava_up"))

    @Test fun theRedirectReachesTheWaitingSignInOfItsPlugin() = runBlocking {
        val s = SignIns(timeoutMs = 5_000)
        val opened = CopyOnWriteArrayList<String>()
        assertEquals(SignIns.Redirect.NONE_WAITING, s.redirect("pulsesquared://plugin-signin/strava_up?code=c&state=S1"))
        val answer = async(Dispatchers.Default) { s.run(request()) { opened += it; null } }
        waitFor { s.waiting }
        assertEquals(SignIns.Redirect.NOT_OURS, s.redirect("https://www.strava.com/?code=c&state=S1"))
        assertEquals(SignIns.Redirect.NOT_OURS, s.redirect("pulsesquared://other/strava_up?code=c&state=S1"))
        assertEquals(SignIns.Redirect.NONE_WAITING, s.redirect("pulsesquared://plugin-signin/someone_else?code=c&state=S1"))
        // A second sign-in while one waits is refused.
        assertEquals("signIn: another sign-in is open, finish that one first", s.run(request()) { null }.payload)
        assertEquals(SignIns.Redirect.DELIVERED, s.redirect("pulsesquared://plugin-signin/strava_up?state=S1&code=abc%2Fd&scope=read,activity:write"))
        val served = withTimeout(5_000) { answer.await() }
        assertTrue(served.ok)
        assertEquals("""{"state":"S1","code":"abc/d","scope":"read,activity:write"}""", served.payload)
        assertEquals("signIn www.strava.com: code received", served.line)
        assertFalse(served.line.contains("abc"))
        assertEquals(listOf(request().url), opened)
        assertFalse(s.waiting)
    }

    /** An answer with another state is left aside: the sign-in waits on for its own. */
    @Test fun anAnswerWithAnotherStateIsLeftAsideAndTheSignInWaitsOn() = runBlocking {
        val s = SignIns(timeoutMs = 5_000)
        val answer = async(Dispatchers.Default) { s.run(request()) { null } }
        waitFor { s.waiting }
        assertEquals(SignIns.Redirect.STATE_MISMATCH, s.redirect("pulsesquared://plugin-signin/strava_up?code=c&state=forged"))
        assertTrue(s.waiting)
        assertEquals(SignIns.Redirect.DELIVERED, s.redirect("pulsesquared://plugin-signin/strava_up?code=c&state=S1"))
        val served = withTimeout(5_000) { answer.await() }
        assertTrue(served.ok)
    }

    @Test fun aSignInWithoutAnswerTimesOutAndOneNotOpenedFails() = runBlocking {
        val s = SignIns(timeoutMs = 100)
        val served = s.run(request()) { null }
        assertFalse(served.ok)
        assertEquals("signIn www.strava.com: no answer in time", served.line)
        assertFalse(s.waiting)
        assertEquals("signIn: only while the app is open (a button on the plugin's page)", s.run(request()) { "only while the app is open (a button on the plugin's page)" }.payload)
        assertFalse(s.waiting)
    }

    @Test fun aPluginSignsInThroughTheRuntime() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              log('redirect ' + signIn.redirectUri);
              try {
                const a = await signIn({ authorizeUrl: '$authorize&redirect_uri=' + encodeURIComponent(signIn.redirectUri) });
                log('code ' + a.code);
              } catch (e) { log(e.message); }
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        val s = SignIns(timeoutMs = 5_000)
        val opened = CopyOnWriteArrayList<String>()
        rt.signIns = s
        rt.openSignIn = { opened += it; null }
        rt.activate(host)
        rt.onEvent(press)
        waitFor { opened.isNotEmpty() }
        val state = JsSignIn.query(java.net.URI(opened.single()).rawQuery).getValue("state")
        assertEquals(SignIns.Redirect.DELIVERED, s.redirect("pulsesquared://plugin-signin/strava_up?code=the-code&state=$state"))
        val l = logs(rt, 2)
        assertEquals(listOf("redirect pulsesquared://plugin-signin/strava_up", "code the-code"), l)
        assertTrue(lines(rt) { true }.contains("signIn www.strava.com: code received"))

        // Without its permission: refused before anything opens.
        val (rt2, host2) = runtime(plugin(code, approved = all - "signin"))
        rt2.openSignIn = { opened += it; null }
        rt2.activate(host2)
        rt2.onEvent(press)
        assertEquals("not approved: signin", logs(rt2, 2)[1])
        assertEquals(1, opened.size)
    }
}
