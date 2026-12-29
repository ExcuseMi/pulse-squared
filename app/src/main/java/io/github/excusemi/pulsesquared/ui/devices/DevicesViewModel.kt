package io.github.excusemi.pulsesquared.ui.devices

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.GShockApplication
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.pairing.CompanionChooser
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator
import io.github.excusemi.pulsesquared.pairing.SystemCompanionChooser
import io.github.excusemi.pulsesquared.pairing.WatchAssociation
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.RePairHold
import io.github.excusemi.pulsesquared.plugins.awaitsRestored
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchList
import io.github.excusemi.pulsesquared.session.WatchModelOverride
import io.github.excusemi.pulsesquared.session.WatchPairing
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore
import io.github.excusemi.pulsesquared.ui.today.FirstRun
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.utils.Utils
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watch.WatchNames
import java.time.LocalDate
import java.time.OffsetDateTime
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltViewModel
/** The Devices page: the known watches, their stored summaries, the options, pairing and the nearby scan. */
class DevicesViewModel
@Inject
constructor(
    private val api: GShockRepository,
    private val sessionManager: SessionManager,
    @param:ApplicationContext private val appContext: Context,
    private val pluginHub: PluginHub,
) : ViewModel() {

    // Constants for internal state keys and strings
    private companion object {
        const val KEY_LAST_DEVICE_NAME = "LastDeviceName"
        const val KEY_LAST_DEVICE_ADDRESS = "LastDeviceAddress"
        const val KEY_ALIAS = WatchNames.KEY_ALIAS
    }

    private val noWatchString = appContext.getString(R.string.no_watch)
    private val _watchName = MutableStateFlow(noWatchString)
    val watchName: StateFlow<String> = _watchName

    @Inject lateinit var companionDeviceCoordinator: CompanionDeviceCoordinator

    private val _pairedDevices = MutableStateFlow<List<DeviceItem>>(emptyList())
    val pairedDevices: StateFlow<List<DeviceItem>> = _pairedDevices

    private val _showPreparing = MutableStateFlow(false)
    val showPreparing: StateFlow<Boolean> = _showPreparing

    /**
     * Follows the watch of the current connection. Only changes after this ViewModel was created are
     * handled; the last known name and address are loaded from storage in [init].
     */
    private fun observeConnectedWatch() {
        viewModelScope.launch {
            sessionManager.sessionState
                .map { it.watch.name }
                .distinctUntilChanged()
                .drop(1)
                .collect { name ->
                    if (name.isNotBlank()) _watchName.value = name
                }
        }
        viewModelScope.launch {
            sessionManager.sessionState
                .map { it.watch.address }
                .distinctUntilChanged()
                .drop(1)
                .collect { address ->
                    if (address.isNotBlank()) {
                        LocalDataStorage.put(appContext, KEY_LAST_DEVICE_ADDRESS, address)
                        loadPairedDevices()
                    }
                }
        }
    }

    val waitingAddress: StateFlow<String?> = OpenOnConnect.waiting

    /** Each watch's own session state, for its card; null until it is read. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val cardSessions: StateFlow<Map<String, SessionState>?> =
        sessionManager.sessions
            .flatMapLatest { map ->
                when {
                    map.isEmpty() -> kotlinx.coroutines.flow.flowOf(emptyMap())
                    else -> kotlinx.coroutines.flow.combine(map.map { (a, s) -> s.state.map { a to it } }) { it.toMap() }
                }
            }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)

    /** The session, for the live status on each watch card. */
    val sessionState: StateFlow<SessionState> = sessionManager.sessionState

    /** The watches with "Keep connected in background". */
    val kept: StateFlow<Set<String>> = KeepConnected.kept

    /** Turns it on or off for [address]; the other watches keep theirs. */
    fun setKeepConnected(address: String, on: Boolean) {
        viewModelScope.launch {
            KeepConnected.set(appContext, Utils.sanitizeMacAddress(address), on)
            loadPairedDevices()
        }
    }

    private val _summaries = MutableStateFlow<Map<String, WatchSummary>>(emptyMap())

    /** Per address (upper case): battery, last sync and today's steps, from storage. */
    val summaries: StateFlow<Map<String, WatchSummary>> = _summaries

    /** The watches whose card is being read now ([CardRead]). */
    val reading: StateFlow<Set<String>> = CardRead.reading

    private fun loadSummaries(devices: List<DeviceItem>) {
        viewModelScope.launch(Dispatchers.IO) {
            _summaries.value = devices.associate { d -> d.address.uppercase() to summaryOf(d.address) }
        }
    }

    private fun summaryOf(address: String): WatchSummary = runCatching {
        val key = WatchIds.of(address)
        val snapshot = HomeSnapshotStore(
            AppStores.LocalKeyValueStore(appContext)
        ).load(address.uppercase())
        val lastSync = AppStores.watchStore(appContext)
            .get(key, AppStores.KEY_LAST_SYNC)?.value
            ?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
        // A sync watch's last visit (its own key), next to the connection's last sync.
        val visit = AppStores.watchStore(appContext).get(key, io.github.excusemi.pulsesquared.sync.SyncVisitRunner.KEY_LAST_SYNC)?.value?.toLongOrNull()
        // Steps only for a watch that counts them (its own model's capabilities), from its own history.
        val name = runCatching { LocalDataStorage.getDeviceName(appContext, address.uppercase()) ?: LocalDataStorage.getDeviceName(appContext, address) }.getOrNull().orEmpty()
        val steps = DevicesModel.countsSteps(name, io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(AppStores.watchStore(appContext), key))
        val today = if (!steps) null else HistoryDb.forWatch(appContext, key).dao().day(LocalDate.now().toString())
        WatchSummary(
            // The newest reading (every read is kept, [WatchBattery]); the stored first frame's before there is one.
            battery = io.github.excusemi.pulsesquared.battery.WatchBattery.readings(appContext, key).lastOrNull()?.percent
                ?: snapshot?.batteryLevel?.takeIf { it in 1..100 },
            lastSyncMs = listOfNotNull(lastSync, visit, snapshot?.savedAtMs?.takeIf { it > 0 }).maxOrNull(),
            stepsToday = today?.steps,
            countsSteps = steps,
            lastSeen = LastSeenAndroid.store(appContext).last(key),
        )
    }.getOrElse { Timber.w(it, "Devices: reading the stored summary failed"); WatchSummary() }

    /** The name the card shows; blank goes back to the watch's own name. */
    fun rename(address: String, name: String) {
        viewModelScope.launch {
            val key = KEY_ALIAS + address.uppercase()
            if (name.isBlank()) LocalDataStorage.deleteAsync(appContext, key) else LocalDataStorage.putAndWait(appContext, key, name.trim())
            loadPairedDevices()
        }
    }

    /**
     * A card was tapped: its screens open on its stored data. Opening a watch only focuses it: it is never dialed or
     * waited for (a sync watch connects when it asks, an always-connected one by its own reconnects) and nothing is
     * let go.
     */
    fun open(device: DeviceItem) {
        // Another model's screens never open ([OpenedWatch] guards it too); its card opens its options.
        if (!device.supported) return
        val address = Utils.sanitizeMacAddress(device.address)
        setDevice(address, device.modelName, opened = true)
        WatchList.hide()
        OpenedWatch.open(address, byPerson = true)
    }

    private val _rePair = MutableStateFlow<RePairAsk?>(null)

    /** After a pairing: the watches of the same model it may be and the new address, asked once ([DevicesModel.rePairCandidates]). */
    val rePair: StateFlow<RePairAsk?> = _rePair

    /** "Same watch as X?" for the watch paired at [newAddress]: [candidates], cards and removed watches of its model. */
    data class RePairAsk(val newAddress: String, val candidates: List<RePairCandidate>)

    private val _refused = MutableStateFlow<String?>(null)

    /** The model of the last watch a pairing refused (not supported); null when none was refused. */
    val refused: StateFlow<String?> = _refused

    private val _already = MutableStateFlow<String?>(null)

    /** The name of the watch the last "Add a watch" picked although the app has it already; null otherwise. */
    val already: StateFlow<String?> = _already

    /**
     * Whether a pairing of the watch named [name] at [address] may go on. Another model is refused: the line on the
     * page says so, and the association the chooser made is undone (not for a watch that was paired before: its card
     * keeps it). A name that says no model goes on; its link refuses it once it says its name.
     */
    fun admitsPairing(context: Context, address: String, name: String?): Boolean {
        if (io.github.excusemi.pulsesquared.watch.WatchSupport.allows(name)) {
            _refused.value = null
            return true
        }
        val a = Utils.sanitizeMacAddress(address)
        _refused.value = DevicesModel.base(name.orEmpty())
        WatchList.pairingEnded()
        AppLog.log(LogSource.App, "Watch pairing refused: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a, name)} is not supported")
        val before = LocalDataStorage.getDeviceAddresses(appContext).any { it.equals(a, ignoreCase = true) }
        if (!before) viewModelScope.launch(Dispatchers.IO) {
            runCatching { api.disassociate(context, a) }.onFailure { Timber.w(it, "Undoing the association of ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a, name)} failed") }
        }
        return false
    }

    /**
     * The watches paired in this page that the app knew nothing of at their pairing ([WatchIdentity.unknown]), upper
     * case: only theirs is deleted when the bond is not made.
     */
    private val unknownAtPairing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The new watches whose bond was not made (upper case): a "same watch" answer for one of them never joins it. */
    private val notBonded: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * A new watch's bond was not made ([why]: cancelled, refused, timed out): its card, association and waiting go, as
     * a removal does, and so does its "Same watch as X?" question. A watch the app knew nothing of at its pairing
     * ([unknownAtPairing]) leaves no data either, so it is never listed under Removed watches; one known before (a
     * removed watch with its data kept, paired again at its address) keeps its id and history.
     */
    @SuppressLint("MissingPermission")
    fun bondNotMade(context: Context, address: String, why: String) {
        val a = Utils.sanitizeMacAddress(address)
        // Bonded after all (a late broadcast): nothing goes.
        val bonded = runCatching {
            (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.getRemoteDevice(a)?.bondState == BluetoothDevice.BOND_BONDED
        }.getOrDefault(false)
        if (bonded) return
        notBonded += a.uppercase()
        val asked = _rePair.value?.newAddress?.equals(a, ignoreCase = true) == true
        _rePair.update { RePairGuard.afterGone(it, a) }
        RePairHold.release(a)
        decidedHere -= a.uppercase()
        val fresh = unknownAtPairing.remove(a.uppercase())
        AppLog.log(LogSource.App, "Watch pairing: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a)} not bonded ($why); its new card is removed, its data ${if (fresh) "deleted (new to this phone)" else "kept (known before)"}${if (asked) ", its same-watch question closed" else ""}")
        disassociate(context, a, deleteData = RePairGuard.deletesData(fresh))
    }

    /** A new pairing starts: the line of the last one goes. */
    fun clearRefused() {
        _refused.value = null
        _already.value = null
        pairingReports.newPairing()
    }

    private val pairingReports = io.github.excusemi.pulsesquared.pairing.PairingReports()

    /** The pairing started on the page ended without its watch (cancelled, failed, timed out, the page left). */
    fun pairingEnded() = pairingReports.ended()

    /**
     * The bond of a watch paired on the page, followed until it ends. This view model is the activity's
     * (AppNavigationHost), so it stays when the pairing opens the watch's screens and the page goes.
     */
    val bond = io.github.excusemi.pulsesquared.pairing.PairingBond(
        appContext, viewModelScope,
        onBonded = { device -> if (bondCounts()) paired(device, fromBond = true) },
        onEnded = { pairingEnded(); WatchList.pairingEnded() },
        onNotMade = { address, why -> bondNotMade(appContext, address, why) },
    )

    /** The chooser's answer or the bond broadcast ([fromBond]) reports [device]. */
    @SuppressLint("MissingPermission")
    fun paired(device: BluetoothDevice, fromBond: Boolean) {
        if (!fromBond) bond.cancelTimeout()
        Timber.i("Pairing success detected: ${io.github.excusemi.pulsesquared.pairing.CompanionDeviceHelper.createDeviceLog(device)}")
        onPaired(device.address, device.name ?: "", fromBond)
    }

    /** Whether a bond broadcast is this page's pairing ([io.github.excusemi.pulsesquared.pairing.PairingReports.bondCounts]). */
    fun bondCounts(): Boolean = pairingReports.bondCounts()

    /**
     * A pairing succeeded: the watch connects at once and its screens open ([WatchPairing]). The chooser's answer and
     * the bond broadcast both report it; only the first goes on ([io.github.excusemi.pulsesquared.pairing.PairingReports]).
     */
    fun onPaired(address: String, name: String, fromBond: Boolean = false) {
        // A bond made outside "Add a watch" (earbuds from the quick settings, a watch bonding again) is no pairing here.
        if (fromBond && !pairingReports.bondCounts()) {
            Timber.i("A bond while no pairing runs: not a watch pairing")
            return
        }
        pairingReports.ended()
        if (!pairingReports.first(Utils.sanitizeMacAddress(address))) {
            Timber.i("Pairing of ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, name)} reported again; already handled")
            return
        }
        if (!admitsPairing(appContext, address, name)) return
        val a = Utils.sanitizeMacAddress(address)
        notBonded -= a.uppercase()
        // Before anything is decided for it (settle, setDevice): whether the app knew this watch.
        if (io.github.excusemi.pulsesquared.watch.WatchIds.identity?.unknown(a) == true) unknownAtPairing += a.uppercase() else unknownAtPairing -= a.uppercase()
        val before = _pairedDevices.value
        val same = if (_rePair.value == null) sameWatch(a, name, before) else null
        val candidates = same?.candidates.orEmpty()
        // Asked first: until the answer no plugin hears of the watch (a second Home Assistant device otherwise).
        if (candidates.isNotEmpty()) { decidedHere += a.uppercase(); RePairHold.hold(a) }
        else viewModelScope.launch(Dispatchers.IO) { runCatching { pluginHub.settle(a, name) } }
        WatchPairing.paired(a, viewModelScope)
        // Its first link ends by the watch; until it comes back by itself once, a long drop shows how to connect from the watch.
        io.github.excusemi.pulsesquared.session.ConnectFromWatch.paired(appContext, a)
        setDevice(a, name)
        // With a "same watch?" question, after its answer: the old watch's pick may come back with it.
        if (same == null || candidates.isEmpty()) askModel(a, name) else joinOrAsk(a, name, same)
    }

    /** The addresses of the watches whose link is up now. */
    private fun connectedOf(sessions: Map<String, SessionState>): Set<String> = sessions.filterValues {
        it.phase is io.github.excusemi.pulsesquared.session.SessionPhase.Ready && it.link == io.github.excusemi.pulsesquared.session.LinkState.UP
    }.keys

    /**
     * The old watches the new one at [a] may be. One connected right now is not among them: it is another watch.
     * [restored]: the only one known is a watch a restore brought; it joins without a question
     * ([DevicesModel.restoredMatch], with a connected watch of the model beside it the person is asked).
     */
    private class SameWatch(val candidates: List<RePairCandidate>, val restored: RePairCandidate?)

    private fun sameWatch(a: String, name: String, devices: List<DeviceItem>): SameWatch {
        val all = DevicesModel.rePairCandidates(a, name, devices, pluginHub.removedWatches(), pluginHub::keptAlias)
        val left = DevicesModel.notConnected(all, connectedOf(sessionManager.sessions.value.mapValues { it.value.state.value }))
        val others = (all - left.toSet()).joinToString { io.github.excusemi.pulsesquared.session.WatchLabel.of(it.address, it.name) ?: "?" }
        if (left.size < all.size) AppLog.log(LogSource.App, "Watch paired: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a, name)} is not one of these, connected now: $others")
        return SameWatch(left, DevicesModel.restoredMatch(all, associated()) {
            io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(AppStores.LocalKeyValueStore(appContext), it)
        }?.takeIf { it in left })
    }

    /** While the question is open: a watch that connects is another one, so it is no longer offered. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun followConnectedWhileAsked() {
        viewModelScope.launch {
            _rePair.flatMapLatest { ask ->
                if (ask == null) kotlinx.coroutines.flow.emptyFlow() else sessionManager.sessions.flatMapLatest { map ->
                    if (map.isEmpty()) kotlinx.coroutines.flow.flowOf(emptySet())
                    else kotlinx.coroutines.flow.combine(map.map { (a, s) -> s.state.map { a to it } }) { connectedOf(it.toMap()) }
                }
            }.collect { connected ->
                val ask = _rePair.value ?: return@collect
                val left = RePairGuard.withoutConnected(ask, connected)
                if (left == null) keepBoth() else if (left !== ask) _rePair.update { RePairGuard.withoutConnected(it, connected) }
            }
        }
    }

    /** The new watches this page joins or asks about, or did (upper case): [decideUndecided] leaves them alone. */
    private val decidedHere: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * A watch paired here whose join or question the app's end cut short, while a restored watch of its model waits
     * ([awaitsRestored]): joined or asked about now, as its pairing would have.
     */
    private fun decideUndecided() {
        // Another question is open or a pairing runs: after it.
        if (_restored.value.isEmpty() || _rePair.value != null || pairingReports.bondCounts()) return
        val linked = associated().map { it.uppercase() }.toSet()
        val devices = _pairedDevices.value
        for (d in devices) {
            val a = d.address.uppercase()
            if (a !in linked || !pluginHub.awaitsRestored(a, d.modelName) || !decidedHere.add(a)) continue
            val same = sameWatch(a, d.modelName, devices)
            // The cards changed meanwhile: their next load decides it.
            if (same.candidates.isEmpty()) { decidedHere -= a; continue }
            RePairHold.hold(a)
            AppLog.log(LogSource.App, "Watch ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a, d.modelName)} was paired, but the app ended before it was known which watch it is")
            joinOrAsk(a, d.modelName, same)
            if (_rePair.value != null) return
        }
    }

    /** The new watch at [a] may be one of [same]'s candidates (not empty): the restored one joins at once, else the person is asked. */
    private fun joinOrAsk(a: String, name: String, same: SameWatch) {
        val candidates = same.candidates
        // A watch a restore brought, never linked on this phone: this pairing is that watch, nothing to ask.
        val restored = same.restored
        if (restored != null) {
            AppLog.log(LogSource.App, "Watch paired: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a, name)} joins the watch restored from a backup, ${io.github.excusemi.pulsesquared.session.WatchLabel.of(restored.address)} (not linked on this phone); not asked")
            // Its name from the pairing: the store's copy is written by setDevice in a coroutine that may not have run yet.
            join(context = appContext, newAddress = a, old = restored, newName = name)
            return
        }
        _rePair.value = RePairAsk(a, candidates)
        AppLog.log(LogSource.App, "Watch paired: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a, name)} may be " + candidates.joinToString(" or ") { (io.github.excusemi.pulsesquared.session.WatchLabel.of(it.address, it.name) ?: "?") + if (it.removed) " (removed)" else "" } + "; asked")
        loadRePairDetails(a, candidates)
    }

    /** The prompt's details of each candidate (history, last seen, battery, restored), read from storage once asked. */
    private fun loadRePairDetails(newAddress: String, candidates: List<RePairCandidate>) {
        viewModelScope.launch(Dispatchers.IO) {
            val filled = candidates.map { c -> c.copy(details = rePairDetailsOf(c)) }
            _rePair.update { cur -> if (cur != null && cur.newAddress == newAddress) cur.copy(candidates = filled) else cur }
            filled.forEach { c ->
                val d = c.details ?: return@forEach
                AppLog.log(LogSource.App, "Watch paired: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(c.address, c.name)} has ${d.days} days, ${d.nights} nights, ${d.workouts} workouts" +
                    (d.firstDate?.let { " from $it to ${d.lastDate}" } ?: "") + (if (d.restored) ", from a backup" else ""))
            }
        }
    }

    private fun rePairDetailsOf(c: RePairCandidate): RePairDetails = runCatching {
        val id = WatchIds.of(c.address)
        val dao = HistoryDb.forWatch(appContext, id).dao()
        val zone = java.time.ZoneId.systemDefault()
        val summary = summaryOf(c.address)
        DevicesModel.rePairDetails(
            dayDates = dao.allDays().map { it.date },
            nightDates = dao.allNights().map { it.date },
            workoutDates = dao.allWorkouts().map { java.time.Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate().toString() },
            seenMs = listOf(summary.lastSyncMs, summary.lastSeen?.atMs),
            battery = summary.battery,
            restored = io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(AppStores.LocalKeyValueStore(appContext), c.address),
        )
    }.getOrElse { Timber.w(it, "Devices: reading the details of ${io.github.excusemi.pulsesquared.session.WatchLabel.of(c.address, c.name)} failed"); RePairDetails() }

    /** Asks for the model of [address] when its family has variants and nothing was answered yet ([ModelAsk]). */
    private fun askModel(address: String, name: String) {
        val key = WatchIds.of(address)
        if (WatchModelAndroid.of(appContext, key, name).needsPick) ModelAsk.ask(key, name)
    }

    /**
     * "Same watch" as [old]: the new address takes its id (every store and outside id stays); an old card goes, a
     * removed watch is gone already.
     */
    fun replaceOld(context: Context, old: RePairCandidate) {
        val ask = _rePair.value ?: return
        _rePair.value = null
        AppLog.log(LogSource.App, "Watch paired: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(ask.newAddress)} is the same watch as ${io.github.excusemi.pulsesquared.session.WatchLabel.of(old.address, old.name)}" + if (old.removed) " (removed)" else "")
        join(context, ask.newAddress, old, byPerson = true)
    }

    /** The new watches whose same-watch answer waits for their bond now (upper case); their plugin hold goes with the page. */
    private val joining: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    override fun onCleared() {
        bond.stop()
        // The page went: no answer comes for its question, a waiting answer is dropped; the plugins may hear of the watch.
        // Not of one that may be a restored watch: the next page asks again ([decideUndecided]).
        (joining + listOfNotNull(_rePair.value?.newAddress)).filterNot { pluginHub.awaitsRestored(it, "") }.forEach { RePairHold.release(it) }
        joining.clear()
        super.onCleared()
    }

    /**
     * The watch at [newAddress] is [old]: it takes its id, so its history and values; an old card goes (a restored one
     * has no link on this phone to undo, only its card and its address values go), a removed watch is gone already.
     * Only a new watch that is bonded and still associated joins ([RePairGuard]); the answer waits for Android's
     * pairing to end. A bond not made or a watch that went refuses it: [old] keeps its id, card and link.
     */
    @SuppressLint("MissingPermission")
    private fun join(context: Context, newAddress: String, old: RePairCandidate, newName: String? = null, byPerson: Boolean = false) {
        val oldAddress = Utils.sanitizeMacAddress(old.address)
        val name = newName ?: LocalDataStorage.getDeviceName(appContext, newAddress).orEmpty()
        joining += newAddress.uppercase()
        viewModelScope.launch(Dispatchers.IO) {
            val verdict = try { RePairGuard.await(RePairGuard.BOND_WAIT_MS) {
                RePairGuard.verdict(
                    bonded = isBonded(newAddress),
                    associated = associated().any { it.equals(newAddress, ignoreCase = true) },
                    bondFailed = newAddress.uppercase() in notBonded,
                )
            } } finally { joining -= newAddress.uppercase() }
            if (verdict != RePairGuard.Verdict.JOIN) {
                val newLabel = io.github.excusemi.pulsesquared.session.WatchLabel.of(newAddress, name)
                val oldLabel = io.github.excusemi.pulsesquared.session.WatchLabel.of(oldAddress, old.name)
                AppLog.log(LogSource.App, "Watch paired: $newLabel not joined to $oldLabel, no bond or association; $oldLabel stays as it was")
                // While it may still be a restored watch it stays held, and is decided at its next connection or start.
                if (!pluginHub.awaitsRestored(newAddress, name)) RePairHold.release(newAddress)
                decidedHere -= newAddress.uppercase()
                // The person tapped Replace: a short line says it did not happen.
                if (byPerson) kotlinx.coroutines.withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(appContext, R.string.device_replace_failed, android.widget.Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            // Once its history joined, the cards show it and a removed watch it was is no longer listed.
            pluginHub.sameWatchAnswered(newAddress, oldAddress) { loadPairedDevices() }
            if (!old.removed) disassociate(context, oldAddress)
            // Its other old addresses a restore brought are the same watch: their cards go too.
            val kv = AppStores.LocalKeyValueStore(appContext)
            val id = WatchIds.of(newAddress)
            LocalDataStorage.getDeviceAddresses(appContext)
                .filter { a -> !a.equals(newAddress, ignoreCase = true) && !a.equals(oldAddress, ignoreCase = true) && WatchIds.of(a) == id && io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(kv, a) }
                .forEach { disassociate(context, it) }
            askModel(newAddress, name)
        }
    }

    fun keepBoth() {
        val ask = _rePair.value ?: return
        _rePair.value = null
        AppLog.log(LogSource.App, "Watch paired: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(ask.newAddress)} is a watch of its own")
        viewModelScope.launch(Dispatchers.IO) {
            pluginHub.sameWatchAnswered(ask.newAddress, null)
            // Another watch may wait for its own question ([decideUndecided]).
            if (_restored.value.isNotEmpty()) loadPairedDevices()
            askModel(ask.newAddress, LocalDataStorage.getDeviceName(appContext, ask.newAddress).orEmpty())
        }
    }

    fun cancelWaiting() = OpenOnConnect.cancelWaiting()

    fun hidePreparing() {
        _showPreparing.value = false
    }

    private fun showPreparingUi() {
        _showPreparing.value = true
    }

    private fun hidePreparingUi() {
        _showPreparing.value = false
    }

    /** "Add a watch": Android's companion device chooser through [chooser]; the answer comes back to the screen. */
    @Volatile private var associatedAtStart: Map<Int, String> = emptyMap()

    /**
     * The chooser's watch [address] was associated with the app before this "Add a watch" (it was paired and
     * advertising): the second association it made is removed and the pairing ends; its card stays as it was. True then.
     */
    fun associatedAlready(address: String): Boolean {
        val extra = io.github.excusemi.pulsesquared.pairing.AssociatedTwice.extraIds(
            address, associatedAtStart, io.github.excusemi.pulsesquared.pairing.PairedState.associationIds(appContext),
        )
        if (extra.isEmpty()) return false
        val removed = io.github.excusemi.pulsesquared.pairing.PairedState.removeIds(appContext, extra)
        val watch = io.github.excusemi.pulsesquared.session.WatchLabel.of(address)
        AppLog.log(LogSource.App, "Watch pairing: $watch is already paired with the app; the chooser's second association removed ($removed of ${extra.size}), nothing else changes")
        _already.value = _pairedDevices.value.firstOrNull { it.address.equals(address, ignoreCase = true) }?.name ?: watch
        pairingReports.ended()
        return true
    }

    fun associateWithUi(
        context: Context,
        onChooser: (IntentSender) -> Unit,
        onError: (String) -> Unit,
        chooser: CompanionChooser = SystemCompanionChooser(context),
    ) {
        if (context is Activity && context.isFinishing) {
            onError(appContext.getString(R.string.pairing_activity_finishing))
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) showPreparingUi()
        // The associations before the chooser: a watch it offers that was associated already gets no second one.
        associatedAtStart = io.github.excusemi.pulsesquared.pairing.PairedState.associationIds(appContext)
        // Android's and the chooser's own error texts are English: they go to the App log, the screen gets its own words.
        val failed = { why: String ->
            hidePreparingUi()
            AppLog.log(LogSource.App, "Watch pairing failed: $why")
            onError(appContext.getString(R.string.pairing_failed_generic, appContext.getString(R.string.pairing_unknown_error)))
        }
        try {
            WatchAssociation.start(chooser, onChooser = { hidePreparingUi(); onChooser(it) }, onError = { failed(it) })
        } catch (e: Exception) {
            failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun loadPairedDevices() {
        val associations = api.getAssociationsWithNames(appContext)
        val lastAddress = LocalDataStorage.get(appContext, KEY_LAST_DEVICE_ADDRESS, "")

        val associationsByAddress = associations.associateBy { it.address.uppercase() }
        val allAddresses = (associations.map { it.address } + LocalDataStorage.getDeviceAddresses(appContext))
            .distinctBy { it.uppercase() }

        val items = allAddresses.map { address ->
            val association = associationsByAddress[address.uppercase()]
            val isLastUsed = address.equals(lastAddress, ignoreCase = true)
            val known = association?.name?.takeIf { it.isNotBlank() } ?: LocalDataStorage.getDeviceName(appContext, address)
            val name = known ?: noWatchString
            val isAlwaysConnected = WatchModelOverride.isAlwaysConnected(name)
            val key = WatchIds.of(address)
            val model = WatchModelAndroid.of(appContext, key, name).name
            DeviceItem(model, address, isLastUsed, isAlwaysConnected, KeepConnected.holds(address), modelName = name, model = model, watchKey = key,
                supported = io.github.excusemi.pulsesquared.watch.WatchSupport.allows(known))
        }

        val numbered = WatchNames.numbered(items.map { it.name })
        val shown = items.mapIndexed { i, item -> item.copy(name = WatchNames.alias(appContext, item.address) ?: numbered[i]) }
        val before = _pairedDevices.value
        _pairedDevices.value = shown
        // The home screen widget names the watch, and counts them: another name, or a watch more or less.
        if (before.isNotEmpty() && before.map { it.address to it.name } != shown.map { it.address to it.name }) {
            io.github.excusemi.pulsesquared.widget.HomeWidget.poke(appContext)
        }
        val linked = associations.map { it.address.uppercase() }.toSet()
        val kv = AppStores.LocalKeyValueStore(appContext)
        _restored.value = shown.map { it.address.uppercase() }
            .filter { it !in linked && io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(kv, it) }.toSet()
        loadSummaries(shown)
        loadRemoved()
        decideUndecided()
    }

    private val _restored = MutableStateFlow<Set<String>>(emptySet())

    /** The cards a restore brought that are not linked on this phone yet (addresses, upper case). */
    val restored: StateFlow<Set<String>> = _restored

    private val _removed = MutableStateFlow<List<io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry>>(emptyList())

    /** The watches not paired now that still have data here (Removed watches). */
    val removed: StateFlow<List<io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry>> = _removed

    private val _deleting = MutableStateFlow<Set<String>>(emptySet())

    /** The removed watches whose data is being deleted now (ids). */
    val deleting: StateFlow<Set<String>> = _deleting

    /** Home Assistant is on: deleting a watch's data names its device there too. */
    fun homeAssistantOn(): Boolean = runCatching { pluginHub.isOn("home_assistant_mqtt") }.getOrDefault(false)

    /** Whether Android has a bond with [address]. */
    @SuppressLint("MissingPermission")
    private fun isBonded(address: String): Boolean = runCatching {
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.getRemoteDevice(Utils.sanitizeMacAddress(address))?.bondState == BluetoothDevice.BOND_BONDED
    }.getOrDefault(false)

    /** Android's associations: paired watches too, whatever the app's own list says. */
    private fun associated(): List<String> = runCatching { api.getAssociationsWithNames(appContext).map { it.address } }
        // Android's companion service may fail once (busy, restarting): asked again before the answer counts as none.
        .recoverCatching { api.getAssociationsWithNames(appContext).map { it.address } }.getOrDefault(emptyList())

    private fun loadRemoved() {
        // The list first, then what each keeps (its history files are read): the rows show at once, their counts after.
        viewModelScope.launch(Dispatchers.IO) {
            val paired = associated()
            val list = pluginHub.removedWithData(paired)
            _removed.value = list
            if (list.isEmpty()) return@launch
            val counted = list.map { e -> e.copy(kept = pluginHub.removedKept(e.id, paired)) }
            // Only when nothing listed it again meanwhile (a deletion).
            if (_removed.value === list) _removed.value = counted
        }
    }

    /** "Delete data" of removed watch [id], after the person's yes. */
    fun deleteData(id: String) {
        viewModelScope.launch {
            _deleting.value += id
            val deleted = try { pluginHub.forgetWatch(id, associated()) } finally { _deleting.value -= id }
            if (deleted) return@launch loadRemoved()
            // It was paired meanwhile: nothing deleted, said, and the page shows the watch as it is now.
            android.widget.Toast.makeText(appContext, R.string.device_delete_paired, android.widget.Toast.LENGTH_LONG).show()
            loadPairedDevices()
        }
    }

    /** [opened]: its card was tapped, it was not paired now. */
    fun setDevice(address: String, name: String, opened: Boolean = false) {
        viewModelScope.launch {
            try {
                val logDetails: Map<String, String> = mapOf(
                    "address" to io.github.excusemi.pulsesquared.session.WatchLabel.unnamed(address),
                    "name" to name,
                    "action" to "setting_device"
                )
                Timber.i("Updating local storage: $logDetails")

                // The first watch on this phone: Today shows the three steps of the start once.
                FirstRun.watchAdded(appContext, hadWatches = LocalDataStorage.getDeviceAddresses(appContext).isNotEmpty())
                LocalDataStorage.putAndWait(appContext, KEY_LAST_DEVICE_ADDRESS, address)
                LocalDataStorage.addDeviceAddress(appContext, address)
                LocalDataStorage.putAndWait(appContext, KEY_LAST_DEVICE_NAME, name)
                LocalDataStorage.setDeviceName(appContext, address, name)
                // A new watch gets its model's Keep connected default (on for the H5600 family), stored once.
                if (opened) KeepConnected.opened(appContext, address, name) else KeepConnected.added(appContext, address, name)

                _watchName.value = name

                // Re-sync all associations so CDM presence observers and the BLE
                // fallback scan are rebuilt for the full, current device list.
                companionDeviceCoordinator.syncAssociations()

                loadPairedDevices()

            } catch (e: Exception) {
                Timber.e(e, "Failed to set device")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun disassociate(context: Context, address: String, deleteData: Boolean = false) {
        // Its id before the removal ([PluginHub.watchRemoved] keeps it with the address).
        val id = WatchIds.of(address)
        // A "Same watch as X?" asked about this watch goes with it: it never joins a watch that is gone.
        _rePair.update { RePairGuard.afterGone(it, address) }
        viewModelScope.launch {
            // For the App log line: its name and whether it was connected, before they are forgotten.
            val removedName = runCatching { LocalDataStorage.getDeviceName(context, address) }.getOrNull()?.takeIf { it.isNotBlank() }
            // Its link up now, not its session: a session is kept (and active) while its link is down and redials.
            val wasConnected = io.github.excusemi.pulsesquared.watch.PerWatch.linkUpNow(address)
            try {
                // 1. Remove software association via API (clears CDM association)
                api.disassociate(context, address)
                // Only once its association is gone (the removal can fail quietly): its waiting redial and any running
                // attempt window end, so a retry never connects a watch that is gone.
                val left = io.github.excusemi.pulsesquared.session.WatchPaired.of(address)
                if (left == io.github.excusemi.pulsesquared.session.WatchPaired.State.NOT_ASSOCIATED || left == io.github.excusemi.pulsesquared.session.WatchPaired.State.UNKNOWN) {
                    companionDeviceCoordinator.forget(address, "removed")
                } else {
                    AppLog.log(LogSource.App, "Watch removal: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, removedName)} is still associated after the removal; its retries are not stopped")
                }
                LocalDataStorage.removeDeviceAddress(context, address)
                // Removed, or joined by its pairing: no restored watch waits at this address any more.
                kotlinx.coroutines.withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.watch.RestoredWatches.clear(AppStores.LocalKeyValueStore(appContext), address) }

                // 2. Handle hardware bond safely (no reflection, version-aware)
                val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val adapter = bluetoothManager.adapter
                val device: BluetoothDevice? = adapter?.getRemoteDevice(address)
                device?.let { btDevice ->
                    if (btDevice.bondState != BluetoothDevice.BOND_NONE) {
                        Timber.i("Device ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, removedName)} bonded (state: ${btDevice.bondState}). CDM disassociate initiated unbond process.")
                        // CDM disassociate often triggers bond removal automatically via broadcast
                        // Monitor existing ACTION_BOND_STATE_CHANGED receiver for completion
                    }
                }

                KeepConnected.forget(context, address)
                io.github.excusemi.pulsesquared.session.LinkKeeper.onRemoved(address)
                io.github.excusemi.pulsesquared.services.ConnectFromWatchNotice.linkUp(context, address, automatic = true)
                io.github.excusemi.pulsesquared.session.WatchRoles.forget(context, address)
                LocalDataStorage.deleteAsync(context, KEY_ALIAS + address.uppercase())
                // Several watches: a removed watch that is still connected is let go, the screens move to another.
                sessionManager.removed(address)
                OpenedWatch.removed(address)

                // 3. Clear last device if matching
                val lastAddress = LocalDataStorage.get(context, KEY_LAST_DEVICE_ADDRESS, "")
                if (address.equals(lastAddress, ignoreCase = true)) {
                    LocalDataStorage.put(context, KEY_LAST_DEVICE_ADDRESS, "")
                    LocalDataStorage.put(context, KEY_LAST_DEVICE_NAME, noWatchString)
                    _watchName.value = noWatchString
                }

                // Re-sync all associations so the BLE fallback scan and CDM presence
                // observers are rebuilt without the removed device.
                companionDeviceCoordinator.syncAssociations()

                // Refresh UI and log
                loadPairedDevices()
                val label = io.github.excusemi.pulsesquared.session.WatchLabel.of(address, removedName)
                Timber.i("Device $label removed from app. Bond cleanup via CDM (user may need to forget in Settings if persists).")
                val a = address.uppercase()
                AppLog.log(LogSource.App, "Watch removed: $label; its role and Keep connected forgotten, its data ${if (deleteData) "deleted next" else "kept"}" + (if (wasConnected) "; it was connected" else ""))
                if (deleteData) {
                    // Its link is let go first: nothing of it is written after its data went.
                    kotlinx.coroutines.withTimeoutOrNull(5_000) {
                        while (a in io.github.excusemi.pulsesquared.watch.PerWatch.live() || a in io.github.excusemi.pulsesquared.watch.PerWatch.visitingFlow.value) delay(200)
                    }
                    pluginHub.forgetWatch(id, associated())
                    loadRemoved()
                }

            } catch (e: Exception) {
                Timber.e(e, "Failed to disassociate device: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, removedName)}")
                io.github.excusemi.pulsesquared.log.AppLog.failure(io.github.excusemi.pulsesquared.log.LogSource.App, "Watch removal of ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} failed", e)
            }
        }
    }


    init {
        viewModelScope.launch {
            val savedName = LocalDataStorage.get(appContext, KEY_LAST_DEVICE_NAME, noWatchString) ?: noWatchString
            _watchName.value = savedName
            loadPairedDevices()
        }
        observeConnectedWatch()
        followConnectedWhileAsked()
        // A card read that ended stored new values: the cards show them.
        viewModelScope.launch { CardRead.finished.drop(1).collect { loadSummaries(_pairedDevices.value) } }
        // A picked model renames the cards.
        viewModelScope.launch { WatchModelAndroid.changes.drop(1).collect { loadPairedDevices() } }
    }
}