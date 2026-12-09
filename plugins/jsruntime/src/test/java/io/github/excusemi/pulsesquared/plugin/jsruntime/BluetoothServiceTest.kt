package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** A scanner that hears what the test says; it counts the scans open now. */
class FakeScanner : BleScanner {
    val opened = CopyOnWriteArrayList<BleKey?>()
    @Volatile var listener: ((BleSeen) -> Unit)? = null
    @Volatile var open = 0
    @Volatile var refuse: String? = null
    override fun open(only: BleKey?, onSeen: (BleSeen) -> Unit): AutoCloseable {
        refuse?.let { throw JsRefused(it) }
        opened += only; listener = onSeen; open++
        return AutoCloseable { open-- }
    }
    fun hear(address: String, name: String?, rssi: Int, maker: String? = null) = listener!!(BleSeen(address, name, rssi, maker))
}

/** bluetooth.*: the permission, a scan's devices (never the paired watch), a track's smoothed updates, its end, the smoothing itself. */
class BluetoothServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )
    private val buds = "11:22:33:44:55:66"

    private fun manifestText(bluetooth: Boolean) =
        "id: finder\nname: Finder\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  bluetooth: $bluetooth\n"

    private fun waitFor(until: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!until() && System.currentTimeMillis() < end) Thread.sleep(10) }

    private fun logs(rt: JsRuntimePlugin) = rt.views["finder"]?.runs.orEmpty().reversed().flatMap { it.lines }.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }

    @Volatile private var now = 0L

    private fun runtime(code: String, scanner: FakeScanner): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        host.contextNow = EventContext.of(listOf(PairedWatch(w, "CASIO GBX-H5600", emptySet(), connected = true, model = "GBX-H5600")), emptyMap(), emptyMap())
        UserPluginStore(host.storage()).save(
            StoredPlugin("finder", PluginFiles(mapOf(Manifest.FILE to manifestText(true), "index.js" to code)), on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "bluetooth")),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.bleScanner = scanner
        return rt to host
    }

    @Test fun withoutThePermissionNothingScans() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', () => {
              try { bluetooth.track('$buds;;Buds', () => {}); } catch (e) { log(e.message); }
              try { bluetooth.untrack(); } catch (e) { log(e.message); }
              bluetooth.nearby().catch((e) => log(e.message));
            });
        """.trimIndent()
        fun runner(bluetooth: Boolean, approved: Set<String>) =
            UserPluginRunner((ManifestParser.parse(manifestText(bluetooth)) as ManifestResult.Ok).manifest, code, approved, QuickJsEngine())
        val event = JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0)
        val undeclared = runner(false, setOf("event:WATCH_BUTTON_PRESSED")).also { assertNull(it.start()) }
        val out = undeclared.handle("WATCH_BUTTON_PRESSED", event)!!
        assertEquals(List(3) { "not in manifest.yaml: bluetooth" }, out.logs)
        assertTrue(out.requests.isEmpty() && out.track == null && !undeclared.tracking)
        val unapproved = runner(true, setOf("event:WATCH_BUTTON_PRESSED")).also { assertNull(it.start()) }
        val out2 = unapproved.handle("WATCH_BUTTON_PRESSED", event)!!
        assertEquals(List(3) { "not approved: bluetooth" }, out2.logs)
        assertTrue(out2.requests.isEmpty() && out2.track == null)
        // The permission is one line the person approves; at the top level nothing scans.
        assertEquals(listOf("event:WATCH_BUTTON_PRESSED", "bluetooth"), unapproved.manifest.permissions)
        val top = UserPluginRunner(unapproved.manifest, "bluetooth.track('$buds;;Buds', () => {});", setOf("bluetooth"), QuickJsEngine())
        assertEquals("bluetooth.track: only inside a handler, not at the top level", top.start()?.message)
    }

    @Test fun aTrackCountsAsAScanAndANewOneWaitsAfterATrackThatEndedByItself() = runBlocking {
        var at = 1_000_000L
        val code = "on('WATCH_BUTTON_PRESSED', () => { try { bluetooth.track('$buds;;Buds', () => {}); log('ok'); } catch (e) { log(e.message); } });"
        val runner = UserPluginRunner(
            (ManifestParser.parse(manifestText(true)) as ManifestResult.Ok).manifest, code, setOf("event:WATCH_BUTTON_PRESSED", "bluetooth"), QuickJsEngine(),
            bluetoothLimit = ActionLimit(JsBluetooth.PER_MINUTE, JsBluetooth.PER_HOUR, { at }, "bluetooth scans"), clock = { at },
        )
        assertNull(runner.start())
        val event = JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0)
        suspend fun press() = runner.handle("WATCH_BUTTON_PRESSED", event)!!
        // Each track starts a scan of the phone, and Android stops an app that starts more than 5 in 30 s: they count like nearby's.
        val calls = (1..JsBluetooth.PER_MINUTE + 1).map { press() }
        assertEquals(List(JsBluetooth.PER_MINUTE) { listOf("ok") } + listOf(listOf("rate limit: more than ${JsBluetooth.PER_MINUTE} bluetooth scans a minute")), calls.map { it.logs })
        assertTrue(calls.dropLast(1).all { it.track?.key != null })
        assertNull(calls.last().track)
        // A track the phone ended (its time was up, or it could not scan) is not started again at once.
        at += 61_000
        assertEquals(listOf("ok"), press().logs)
        runner.bluetooth(JsBluetooth.update(null, null, true), ended = true)
        at += JsBluetooth.RETRACK_MS - 1_000
        val early = press()
        assertEquals(listOf("bluetooth.track: the last track ended by itself, wait 1 s"), early.logs)
        assertNull(early.track)
        at += 1_000
        assertEquals(listOf("ok"), press().logs)
    }

    @Test fun aScanGivesTheDevicesStrongestFirstWithoutThePairedWatchThenATrackGivesUpdates() = runBlocking {
        val scanner = FakeScanner()
        val code = """
            let n = 0;
            on('WATCH_BUTTON_PRESSED', () => {
              bluetooth.nearby(2000).then((d) => {
                log(JSON.stringify(d));
                bluetooth.track(d[0].id, (u) => { log(JSON.stringify(u)); if (++n === 2) bluetooth.untrack(); });
              }).catch((e) => log(e.message));
            });
        """.trimIndent()
        val (rt, host) = runtime(code, scanner)
        val steps = Channel<Unit>()
        rt.scanWait = { ms ->
            if (ms == 2_000L) {
                scanner.hear("AA:BB:CC:DD:EE:FF", "CASIO GBX-H5600", -30)
                scanner.hear("77:88:99:AA:BB:CC", null, -70)
                scanner.hear(buds, "Buds", -50)
                scanner.hear(buds, null, -48)
            } else { steps.receive(); now += ms }
        }
        rt.activate(host)
        rt.onEvent(press)
        waitFor { scanner.opened.size == 2 }
        assertEquals("""[{"id":"$buds;;Buds","name":"Buds","rssi":-48,"mean":-49},{"id":"77:88:99:AA:BB:CC;;","rssi":-70,"mean":-70}]""", logs(rt).single())
        // The scan of the list is over, the track's own scan is filtered to its device.
        assertEquals(listOf(null, BleKey(buds, null, "Buds")), scanner.opened.toList())
        assertEquals(1, scanner.open)
        scanner.hear(buds, "Buds", -50); scanner.hear(buds, "Buds", -54); scanner.hear("77:88:99:AA:BB:CC", null, -20)
        steps.send(Unit)
        waitFor { logs(rt).size == 2 }
        assertEquals("""{"rssi":-52,"age":1000,"ended":false}""", logs(rt)[1])
        // A second without an advertisement: the value holds. The plugin then stops the track, and the scan with it.
        steps.send(Unit)
        waitFor { scanner.open == 0 }
        assertEquals("""{"rssi":-52,"age":2000,"ended":false}""", logs(rt)[2])
        assertEquals(0, scanner.open)
        assertTrue(rt.views["finder"]!!.runs.any { r -> r.lines.any { it.startsWith("bluetooth.nearby 2.0 s: found 2") } })
        rt.deactivate()
    }

    /** A watch paired again keeps its id (made from its first address) and advertises under its new one: still left out. */
    @Test fun aScanLeavesOutTheWatchUnderItsLiveAddressAfterARePair() = runBlocking {
        val scanner = FakeScanner()
        val code = "on('WATCH_BUTTON_PRESSED', () => { bluetooth.nearby(2000).then((d) => log(JSON.stringify(d.map((x) => x.id)))).catch((e) => log(e.message)); });"
        val (rt, host) = runtime(code, scanner)
        val live = "D1:22:33:44:55:66"
        rt.liveWatchAddresses = { setOf(live.lowercase()) }
        rt.scanWait = { ms ->
            if (ms == 2_000L) {
                scanner.hear(live, "CASIO GBX-H5600", -30)
                scanner.hear(buds, "Buds", -50)
            }
        }
        rt.activate(host)
        rt.onEvent(press)
        waitFor { logs(rt).isNotEmpty() }
        assertEquals("""["$buds;;Buds"]""", logs(rt).single())
        rt.deactivate()
    }

    @Test fun aTrackEndsByItselfAndSaysSoAndAScanThatCannotStartIsRefused() = runBlocking {
        val scanner = FakeScanner()
        val code = """
            on('WATCH_BUTTON_PRESSED', () => {
              bluetooth.nearby().then((d) => log('devices ' + d.length)).catch((e) => log(e.message));
              bluetooth.track('$buds;;Buds', (u) => log(JSON.stringify(u)));
            });
        """.trimIndent()
        val (rt, host) = runtime(code, scanner)
        rt.scanWait = { ms -> now += if (ms == JsBluetooth.UPDATE_MS) JsBluetooth.TRACK_MAX_MS else ms }
        rt.activate(host)
        rt.onEvent(press)
        waitFor { logs(rt).size == 3 }
        assertEquals(setOf("devices 0", """{"rssi":null,"age":null,"ended":false}""", """{"rssi":null,"age":null,"ended":true}"""), logs(rt).toSet())
        waitFor { scanner.open == 0 }
        assertEquals(0, scanner.open)
        // Bluetooth off: the scan rejects with the reason, a track ends at once (a new track waits after one that ended by itself).
        now += JsBluetooth.RETRACK_MS
        scanner.refuse = "bluetooth: Bluetooth is off"
        rt.onEvent(press)
        waitFor { logs(rt).count { it == "bluetooth: Bluetooth is off" } == 1 && logs(rt).count { it.contains("\"ended\":true") } == 2 }
        assertEquals(1, logs(rt).count { it == "bluetooth: Bluetooth is off" })
        assertEquals(2, logs(rt).count { it.contains("\"ended\":true") })
        rt.deactivate()
    }

    @Test fun theSmoothingAveragesASecondThenMovesPartOfTheWayAndForgetsALostDevice() {
        val s = RssiSmoother(lostMs = 6_000)
        assertNull(s.take(0))
        s.add(-60, 100); s.add(-70, 500)
        assertEquals(-65.0, s.take(1_000)!!, 0.001)
        // One strong advertisement moves it 40 % of the way, not all the way.
        s.add(-45, 1_500)
        assertEquals(-57.0, s.take(2_000)!!, 0.001)
        // Silence: the value holds until the device counts as lost, then a new one starts fresh.
        assertEquals(-57.0, s.take(7_000)!!, 0.001)
        assertNull(s.take(7_500))
        s.add(-80, 8_000)
        assertEquals(-80.0, s.take(8_100)!!, 0.001)
    }

    @Test fun aDeviceThatChangesItsAddressIsFollowedByItsNameOrMakerDataElseItIsLost() {
        val named = BleFollower(BleKey.parse("$buds;004c:0719;My;Buds")!!)
        assertEquals(BleKey(buds, "004c:0719", "My;Buds"), BleKey.parse("$buds;004c:0719;My;Buds"))
        named.seen(BleSeen(buds, "My;Buds", -50, "004c:0719"), 0)
        // Its own address is still heard: another device of the same name is not it.
        named.seen(BleSeen("22:22:22:22:22:22", "My;Buds", -20, "004c:0aaa"), 1_000)
        assertEquals(buds, named.address)
        named.seen(BleSeen("33:33:33:33:33:33", "Other", -20, "004c:0719"), 4_000)
        named.seen(BleSeen("22:22:22:22:22:22", "My;Buds", -60, "004c:0aaa"), 4_000)
        assertEquals("22:22:22:22:22:22", named.address)
        assertEquals(1, named.adopted)
        assertEquals(-55.0, named.smoother.take(4_500)!!, 0.001)
        // No name: the same manufacturer data is it, a short or another one is not.
        val tag = BleFollower(BleKey(buds, "0059:0102030405060708", null))
        tag.seen(BleSeen("44:44:44:44:44:44", null, -70, "0059:0102030405060709"), 5_000)
        assertEquals(buds, tag.address)
        tag.seen(BleSeen("44:44:44:44:44:44", null, -70, "0059:0102030405060708"), 5_000)
        assertEquals("44:44:44:44:44:44", tag.address)
        assertFalse(BleKey(buds, "004c:10", null).sameDevice(BleSeen("55:55:55:55:55:55", null, -40, "004c:10")))
        // Neither: it stays lost under a new address.
        val bare = BleFollower(BleKey(buds, null, null))
        bare.seen(BleSeen("66:66:66:66:66:66", null, -40), 9_000)
        assertNull(bare.smoother.take(9_500))
        assertNull(BleKey.parse("not an id"))
        assertEquals("AA:BB:CC:DD:EE:FF", JsBluetooth.addressOf("gshock-aabbccddeeff"))
    }
}
