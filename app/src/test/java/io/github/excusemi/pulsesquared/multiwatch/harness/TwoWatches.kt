package io.github.excusemi.pulsesquared.multiwatch.harness

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.sync.SyncVisits
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.MockWatches
import org.avmedia.gshockapi.link.WatchLink
import timber.log.Timber

/**
 * Several fake watches at once, each on its own keyed link of [MockWatches] with a [HarnessGatt], under the app's real
 * [SessionManager], [GShockRepository], [PerWatch] and [WatchRoles]. Everything a watch's work does
 * is recorded with the watch it reached ([Recorder]): each frame on its link, each App log line that names it, each
 * plugin event and action the session work starts (a recording [PluginHub] and [ActionContainer]), each let-go and
 * dial. A line or event that names no watch is recorded with none, so a test sees it.
 *
 * Watches: [H1], [H2] (GBX-H5600, always connected, kept), [G1], [G2] (GMW-B5000, they connect when they ask).
 *
 * The session's link up and down is mirrored into [PerWatch.live] the way MainEventHandler.watchFeatures does for an
 * always-connected watch (that class needs the Android application; the Robolectric tests use it for real).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TwoWatches(vararg specs: Spec, val stored: Stored = Stored()) : AutoCloseable {
    /** What outlives the app's process: each watch's last visit (the app keeps it in its store). */
    class Stored : SyncVisits.Kept {
        val syncs = ConcurrentHashMap<String, Long>()
        val visits = ConcurrentHashMap<String, Long>()
        override fun load(address: String): Long? = syncs[address.uppercase()]
        override fun save(address: String, ms: Long) { syncs[address.uppercase()] = ms }
        override fun loadVisit(address: String): Long? = visits[address.uppercase()]
        override fun saveVisit(address: String, ms: Long) { visits[address.uppercase()] = ms }
    }

    data class Spec(val label: String, val address: String, val name: String, val sync: Boolean) {
        val key: String get() = WatchIds.of(address)
    }

    companion object {
        val H1 = Spec("H1", "AA:00:00:00:00:01", "CASIO GBX-H5600", sync = false)
        val H2 = Spec("H2", "AA:00:00:00:00:02", "CASIO GBX-H5600", sync = false)
        val G1 = Spec("G1", "BB:00:00:00:00:01", "CASIO GMW-B5000", sync = true)
        val G2 = Spec("G2", "BB:00:00:00:00:02", "CASIO GMW-B5000", sync = true)
    }

    init {
        // Before the session manager: its state flows run on the main dispatcher.
        kotlinx.coroutines.Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    val specs: List<Spec> = specs.toList()
    val clock = FakeClock()
    val presence = FakePresence(this)
    val recorder = Recorder(this)

    /** The links' own work (their job queues and the fake watches' answers). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val mock = MockWatches(scope)
    private val gatts = ConcurrentHashMap<String, HarnessGatt>()
    private val links = ConcurrentHashMap<String, WatchLink>()

    /** The watches whose link is open (up, or dropped and waiting for its watch): until the app lets them go. */
    private val keyed = ConcurrentHashMap.newKeySet<String>()
    private val up = ConcurrentHashMap.newKeySet<String>()
    private val devices = ConcurrentHashMap<String, BluetoothDevice>()

    /** The library: each watch's own link by [GShockAPI.watch] while it is up; the single-watch calls go to the one up. */
    val api: GShockAPI = mockk(relaxed = true)
    val access: WatchSettingsAccess = mockk(relaxed = true)
    val repository = GShockRepository(api, access)
    val sessions = SessionManager(repository)
    val hub: PluginHub = mockk(relaxed = true)
    val actions: ActionContainer = mockk(relaxed = true)

    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (priority >= android.util.Log.INFO) recorder.log(tag.orEmpty(), message)
        }
    }

    init {
        OpenedWatch.close()
        PerWatch.resetForTest()
        PerWatch.onWatch = { a, block -> repository.onWatch(a) { block() } }
        WatchRoles.resetForTest()
        WatchRoles.nameOf = { a -> spec(a)?.name }
        WatchRoles.addresses = { specs.map { it.address } }
        WatchRoles.canKeep = { name -> "H5600" in name }
        KeepConnected.resetForTest(*this.specs.filter { !it.sync }.map { it.address }.toTypedArray())
        LinkKeeper.resetForTest()
        SyncVisits.resetForTest()
        SyncVisits.kept = stored
        clock.install()
        // A fresh app holds no repeats of the App log yet: lines folded in an earlier test (its plugins' start lines)
        // would be counted on this one's first line.
        io.github.excusemi.pulsesquared.log.AppLog.resetRepeats()
        // The app's view of the library's links (its start does Watches.install(api)).
        Watches.links = { a -> watchApi(a) }
        Watches.open = { keyed.toList() }
        Watches.connected = { a -> isConnectedTo(a) }
        Timber.plant(tree)

        every { api.watch(any()) } answers { watchApi(firstArg()) }
        every { api.connectedWatches() } answers { up.toList() }
        every { api.links } returns mock.links
        every { api.isConnectedTo(any()) } answers { isConnectedTo(firstArg()) }
        every { api.isConnected() } answers { up.isNotEmpty() }
        every { api.disconnect(any<String>()) } answers { letGoByApp(firstArg()) }
        every { api.disconnect() } answers { (one() ?: "").let { if (it.isBlank()) recorder.add(null, Kind.LET_GO, "disconnect (no watch)") else letGoByApp(it) } }
        coEvery { api.waitForConnection(any()) } answers { recorder.add(firstArg<String?>(), Kind.DIAL, "dial") }
        // The single-watch calls (one watch at a time): the one connected watch's link.
        coEvery { api.getBatteryLevel() } coAnswers { single().getBatteryLevel() }
        coEvery { api.setTime(any(), any(), any()) } coAnswers { single().setTime(firstArg(), secondArg(), thirdArg()) }
        coEvery { api.getWatchName() } coAnswers { single().getWatchName() }
        coEvery { api.sendAppNotificationAndWait(any()) } coAnswers { single().sendAppNotificationAndWait(firstArg()) }
        coEvery { api.getTimer() } coAnswers { single().getTimer() }
        coEvery { api.getAlarms() } coAnswers { single().getAlarms() }
        coEvery { api.getHomeTime() } coAnswers { single().getHomeTime() }
        coEvery { api.getWorldCities(any()) } coAnswers { single().getWorldCities(firstArg()) }
        coEvery { api.getStepCount(any()) } coAnswers { single().getStepCount(firstArg()) }

        every { hub.onSessionReady(any(), any(), any()) } answers { recorder.add(firstArg<String>(), Kind.PLUGIN, "Connected") }
        every { hub.onSessionClosed(any()) } answers { recorder.add(firstArg<String>(), Kind.PLUGIN, "Disconnected") }
        every { hub.onSync(any()) } answers { recorder.add(firstArg<String>(), Kind.PLUGIN, "values") }
        every { hub.buttonPressed(any<String>()) } answers { recorder.add(firstArg<String?>(), Kind.PLUGIN, "ButtonPressed") }
        every { actions.runActionForConnection(any(), any()) } answers { recorder.add(secondArg<String>(), Kind.ACTION, "connection") }
        every { actions.runActionForAlwaysConnected(any(), any()) } answers { recorder.add(secondArg<String>(), Kind.ACTION, "always connected") }
        every { actions.runActionsForActionButton(any(), any(), any(), any()) } answers { recorder.add(secondArg<String>(), Kind.ACTION, "action button"); thirdArg<() -> Unit>().invoke() }
        every { actions.runActionsForAutoTimeSetting(any(), any()) } answers { recorder.add(secondArg<String>(), Kind.ACTION, "auto time") }
        every { actions.runActionFindPhone(any(), any(), any(), any()) } answers { recorder.add(secondArg<String>(), Kind.ACTION, "find phone") }
        every { actions.runForVisit(any(), any(), any(), any(), any()) } answers {
            recorder.add(secondArg<String>(), Kind.ACTION, if (thirdArg<Boolean>()) "visit find phone" else "visit actions")
            arg<() -> Unit>(3).invoke()
        }

        // Each watch's session once: what MainEventHandler.watchFeatures does for an always-connected watch's live mark.
        scope.launch(Dispatchers.Main) {
            val seen = HashSet<String>()
            sessions.sessions.collect { map -> map.forEach { (a, s) -> if (seen.add(s.id)) launch { followLive(a, s) } } }
        }
    }

    /** The app's session work (ActionRunner): each session's actions, plugin values and card read, recorded per watch. */
    fun withActionRunner(): TwoWatches = apply {
        // The Android application (a Robolectric test): the card read keeps the battery in the app's own stores.
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        io.github.excusemi.pulsesquared.ui.actions.ActionRunner(
            context, sessions, actions, hub, mockk(relaxed = true), repository, mockk(relaxed = true),
        ).setupActionSubscriptions()
    }

    private suspend fun followLive(address: String, session: Session) {
        val state = session.state.first { it.phase !is SessionPhase.Connecting }
        if (state.phase !is SessionPhase.Ready || WatchRoles.isSync(address)) return
        try {
            session.state.takeWhile { it.phase !is SessionPhase.Closed }.map { it.link == LinkState.UP }.distinctUntilChanged().collect { live ->
                if (live) PerWatch.linkUp(address) else PerWatch.linkDown(address)
            }
        } finally {
            PerWatch.linkDown(address)
        }
    }

    fun spec(address: String?): Spec? = specs.firstOrNull { it.address.equals(address, ignoreCase = true) || it.key == address }

    /** "H1" for a watch's address or key; the text itself for another one; null for none. */
    fun label(address: String?): String? = address?.takeIf { it.isNotBlank() }?.let { spec(it)?.label ?: it }

    fun address(label: String): String = specs.first { it.label == label }.address

    fun gatt(address: String): HarnessGatt = gatts.getValue(address.uppercase())

    /** The link of [address] (its own, or the single-watch one), once it connected. */
    fun link(address: String): WatchLink = links.getValue(address.uppercase())

    fun isConnectedTo(address: String): Boolean = address.uppercase() in up

    /**
     * The link of a watch while it is open (up, or dropped and waiting for its watch); null before its first
     * connection and after a let-go: the library's [GShockAPI.watch]. Every watch has a link of its own, one watch at a
     * time too.
     */
    fun watchApi(address: String): org.avmedia.gshockapi.WatchApi? =
        address.uppercase().takeIf { it in keyed }?.let { links[it]?.api }

    /** One watch at a time: the watch with a link (the library's calls that name none never reach another). */
    private fun one(): String? = Watches.only()

    private fun single(): org.avmedia.gshockapi.WatchApi = one()?.let { watchApi(it) } ?: throw IllegalStateException("no watch connected")

    fun device(address: String): BluetoothDevice = devices.getOrPut(address.uppercase()) {
        mockk { every { this@mockk.address } returns address.uppercase() }
    }

    /**
     * The watch [address] connects: its link comes up (its setup), then the library's events, in the library's order.
     * [button]: what its button info (0x10) says started the connection; null: none read.
     */
    fun connect(address: String, button: org.avmedia.gshockapi.io.IO.WatchButton? = null): Session {
        val a = address.uppercase()
        val spec = spec(a)
        val gatt = gatts.getOrPut(a) { HarnessGatt(a, scope, if (org.avmedia.gshockapi.WatchInfo.isH5600(spec?.name.orEmpty())) HarnessGatt.H5600_ANSWERS else HarnessGatt.ANSWERS).also { g -> g.onWrite = { recorder.add(a, Kind.WRITE, it) }; g.onDropped = { why -> drop(a, why) } } }
        gatt.down = false
        // As the library: every watch on a link of its own, one watch at a time too.
        val link = links.getOrPut(a) {
            mock.links.open(a, gatt).also { l ->
                gatt.link = l
                l.watchInfo.setNameAndModel(spec?.name ?: "CASIO GW-5600")
                l.watchInfo.setAddress(a)
            }
        }
        keyed += a
        up += a
        link.onGattReady()
        // An H5600's 47 01: its texts wait for it (the harness runs no setup of its own).
        if (org.avmedia.gshockapi.WatchInfo.isH5600(spec?.name.orEmpty())) link.connection.setup.onWatchSetupDone()
        button?.let { b ->
            val code = when (b) {
                org.avmedia.gshockapi.io.IO.WatchButton.LOWER_LEFT -> "01"
                org.avmedia.gshockapi.io.IO.WatchButton.FIND_PHONE -> "02"
                org.avmedia.gshockapi.io.IO.WatchButton.NO_BUTTON -> "03"
                org.avmedia.gshockapi.io.IO.WatchButton.LOWER_RIGHT -> "04"
                else -> "0A"
            }
            link.button.onReceived("1017620738 85CD7F$code 030FFFFFFFFF24000000".replace(" ", ""))
            // The link's init reads it (the answer that just came, shared).
            kotlinx.coroutines.runBlocking { link.button.request() }
        }
        recorder.add(a, Kind.LINK, "up")
        val dev = device(a)
        sessions.onConnecting(dev, a)
        spec?.name?.let { sessions.onDeviceName(it, a) }
        sessions.onDeviceAddress(a, a)
        sessions.onSetupComplete(dev, a)
        return sessions.onConnected(address = a)
    }

    /**
     * The link of [address] drops ([reason] for the record): its GATT goes, its link ends, and the library's
     * "Disconnect" of that watch reaches the sessions. [blankAddress]: the event comes without its watch.
     */
    fun drop(address: String, reason: String = "drop", blankAddress: Boolean = false) {
        val a = address.uppercase()
        if (!up.remove(a)) return
        gatts[a]?.down = true
        links[a]?.onGattLost()
        recorder.add(a, Kind.LINK, "down ($reason)")
        if (blankAddress) sessions.onDisconnected(null, "Watch Disconnected", address = "")
        else sessions.onDisconnected(device(a), "Watch Disconnected", address = a)
    }

    /** The app let [address] go (a visit's end, inactivity, a second watch with the switch off): recorded, then its link ends. */
    private fun letGoByApp(address: String) {
        recorder.add(address, Kind.LET_GO, "disconnect")
        drop(address, "let go")
        // Released: its link is forgotten ([GShockAPI.watch] gives none), a later connection opens a new one.
        val a = address.uppercase()
        if (keyed.remove(a)) mock.links.close(a)
        links.remove(a)
    }

    /** The library's "Error" of [address] (its initialization failed). */
    fun error(address: String, reason: String = "init failed") = sessions.onError(reason, address = address.uppercase())

    /** Every link forgets what it read (a read asked again goes to its watch again). */
    fun forgetCaches() = links.values.forEach { it.cache.clear() }

    /** The person opens [address]'s screens (null: back to the Devices page). */
    fun focus(address: String?) = if (address == null) OpenedWatch.close() else OpenedWatch.open(address)

    /**
     * The app's process ends and starts again: every link and session is gone, what is stored stays (the roles, Keep
     * connected, the last visits). A fresh [TwoWatches] is the new process; this one is closed.
     */
    fun restartApp(): TwoWatches {
        close()
        return TwoWatches(*specs.toTypedArray(), stored = stored)
    }

    override fun close() {
        Timber.uproot(tree)
        // No watch is reached after the test: work the app left running (its delayed connection work) finds no link.
        up.clear()
        keyed.clear()
        links.clear()
        scope.cancel()
        mock.links.all().forEach { runCatching { mock.links.close(it.key) } }
        OpenedWatch.listener = null
        OpenedWatch.close()
        PerWatch.resetForTest()
        WatchRoles.resetForTest()
        KeepConnected.resetForTest()
        LinkKeeper.resetForTest()
        SyncVisits.resetForTest()
        SyncVisits.kept = null
        io.github.excusemi.pulsesquared.sync.HeldVisits.resetForTest()
        Watches.reset()
        clock.uninstall()
        kotlinx.coroutines.Dispatchers.resetMain()
    }

    enum class Kind { WRITE, LOG, PLUGIN, ACTION, LET_GO, DIAL, LINK, STORE }

    data class Effect(val watch: String?, val kind: Kind, val what: String) {
        override fun toString() = "${watch ?: "-"} $kind $what"
    }

    /** Every effect of the watches' work, each with the watch it reached ("H1"), in order. */
    class Recorder(private val w: TwoWatches) {
        val all = CopyOnWriteArrayList<Effect>()

        fun add(address: String?, kind: Kind, what: String) { all += Effect(w.label(address), kind, what) }

        /** An App log line: with the first watch it names (address, key or its log name), none when it names none. */
        fun log(tag: String, text: String) {
            val watch = (w.specs.firstOrNull { s -> s.address in text.uppercase() || s.key in text }
                ?: w.specs.mapNotNull { s -> named(text, s)?.let { s to it } }.minByOrNull { it.second }?.first)?.label
            all += Effect(watch, Kind.LOG, "$tag: $text")
        }

        /** Where [text] first names [s] as the log names a watch ([WatchLabel]), its name not followed by a twin's tail; null when it does not. */
        private fun named(text: String, s: Spec): Int? {
            val label = io.github.excusemi.pulsesquared.session.WatchLabel.of(s.address) ?: return null
            return Regex(Regex.escape(label) + "(?! \\.\\.)").find(text)?.range?.first
        }

        fun of(kind: Kind): List<Effect> = all.filter { it.kind == kind }

        /** The effects since [mark] ([mark] = all.size taken before). */
        fun since(mark: Int): List<Effect> = all.toList().drop(mark)

        fun mark(): Int = all.size

        fun clear() = all.clear()

        /** Effects of these kinds only (no LINK and no LOG by default: what the watches' work did). */
        fun work(from: Int = 0, kinds: Set<Kind> = setOf(Kind.WRITE, Kind.PLUGIN, Kind.ACTION, Kind.LET_GO, Kind.DIAL, Kind.STORE)): List<Effect> =
            since(from).filter { it.kind in kinds }
    }
}
