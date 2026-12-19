package io.github.excusemi.pulsesquared.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.catalog.AppStates
import io.github.excusemi.pulsesquared.catalog.AutoSaver
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager

/** What the generic settings screen shows for one category. */
data class CategoryUi(
    val category: Category,
    val saver: SaverState = SaverState(),
    val capabilities: Set<String> = emptySet(),
    val connected: Boolean = false,
    val busy: Boolean = false,
    val loading: Boolean = false,
    /** Unused: the app has no Advanced fold. Still read by the Notifications page; remove with its fold there. */
    /** A read of this category has finished (with or without values). */
    val read: Boolean = false,
    /** The night window while now is inside it ([io.github.excusemi.pulsesquared.utils.NightGuard]): the heart rate row says so. */
    val night: List<io.github.excusemi.pulsesquared.utils.NightGuard.Span>? = null,
    /** When the values shown before this page's read were last read from the watch; null: none kept. */
    val cachedAt: Long? = null,
    /** This page's read gave values: what it shows is the watch's now, not the kept ones. */
    val fresh: Boolean = false,
    /** The last read gave none of the category's watch settings (the watch away or not answering). */
    val failed: Boolean = false,
    /** The settings shown from the kept values of an earlier read when the page opened. */
    val cachedIds: Set<String> = emptySet(),
    /** The settings the watch gave since the page opened (a read, or the read-back after a change). */
    val readIds: Set<String> = emptySet(),
    /** The settings a While routine that is on keeps on this watch (id to the routine): "Set by your routine <name>". */
    val setBy: Map<String, SetBy> = emptyMap(),
) {
    /**
     * The value shown for [id] is the kept one of an earlier read, not read back from the watch since this page opened
     * or since it was changed: shown in the stale ink. A change on its way shows its own mark instead.
     */
    fun stale(id: String): Boolean =
        id in cachedIds && id !in readIds && id !in saver.saving && id !in saver.waiting && id !in saver.checking

    /**
     * Reading, not connected or failed until one of the category's watch settings has a value. A category whose
     * settings all live on the phone, or of which the watch has none, has nothing to wait for.
     */
    val load: io.github.excusemi.pulsesquared.ui.design.Load
        get() {
            val fromWatch = category.settings.filter { it.source !is io.github.excusemi.pulsesquared.catalog.Source.Phone && io.github.excusemi.pulsesquared.catalog.available(it, capabilities) }
            val has = fromWatch.any { saver.shown[it.id] != null } || (fromWatch.isEmpty() && (read || category.settings.any { saver.shown[it.id] != null }))
            return io.github.excusemi.pulsesquared.ui.design.Load.of(has, loading || !read, connected)
        }

    /** No values shown, or the last read failed: the watch's return reads again ([io.github.excusemi.pulsesquared.ui.design.ShownReread]). */
    val needsRead: Boolean get() = load != io.github.excusemi.pulsesquared.ui.design.Load.Ready || failed

    /** What the conditions see: the values as shown, so a change shows its effect at once. */
    val context: CondContext
        get() = CondContext(saver.shown, capabilities, null, mapOf(AppStates.CONNECTED to connected, AppStates.TRANSFER to busy))
}

/** One catalog category: reads its settings, saves each change by itself ([AutoSaver]). */
@HiltViewModel
class CategoryViewModel @Inject constructor(
    @param:dagger.hilt.android.qualifiers.ApplicationContext private val app: android.content.Context,
    private val store: CatalogStore,
    private val features: IWatchFeatureManager,
    private val sessions: SessionManager,
) : ViewModel(), io.github.excusemi.pulsesquared.ui.device.SheetWrites {
    // A watch setting changed while the watch is away (or busy) waits for it ([io.github.excusemi.pulsesquared.catalog.SettingQueue]).
    private val saver: AutoSaver = AutoSaver(viewModelScope, { id, v ->
        SettingsCatalog.find(id)?.let { store.queue.change(it, v, saver.state.value.confirmed[id]) }
            ?: io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.UNKNOWN_SETTING)
    })
    private val local = MutableStateFlow(CategoryUi(SettingsCatalog.WATCH))

    /** Every minute: the night window starts and ends while the page is open. */
    private val minutes = kotlinx.coroutines.flow.flow { while (true) { emit(Unit); kotlinx.coroutines.delay(60_000L) } }

    /** No change in its debounce or on its way to the watch ([io.github.excusemi.pulsesquared.ui.device.SheetHolds]). */
    override suspend fun settled() { saver.state.first { it.saving.isEmpty() } }

    val ui: StateFlow<CategoryUi> = combine(local, saver.state, sessions.sessionState, minutes) { l, s, session, _ ->
        val night = if (l.category.settings.any { it.id == io.github.excusemi.pulsesquared.utils.NightGuard.SETTING }) io.github.excusemi.pulsesquared.utils.NightGuard.insideNow(s.shown) else null
        l.copy(saver = s, connected = ready(session), busy = store.busy, night = night)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, local.value)

    private var opened: String? = null

    /**
     * The watch's return reads the category again only while one of its pages is on screen ([io.github.excusemi.pulsesquared.ui.design.WhileShown])
     * and only when it shows no values or its last read failed: the link's short gap after each transfer reads
     * nothing, and a page in the back stack or behind Home never reads (the quiet night). A return the page missed
     * while hidden reads once when it shows again: a value changed on the watch meanwhile comes in.
     */
    val reread = io.github.excusemi.pulsesquared.ui.design.ShownReread(
        // The watch counts as back once its setup of the link is done: the reread never goes in front of the setup.
        viewModelScope, sessions.sessionState.map { it.readsReady }, ui.map { opened != null && it.needsRead }, ui.map { it.loading },
    ) { if (opened != null) refresh() }

    init {
        // The changes that wait for the watch: shown with their mark; one written or dropped meanwhile is read again.
        viewModelScope.launch {
            store.queue.waiting.collect {
                val before = saver.state.value.waiting
                val now = store.queue.of().mapValues { it.value.value }
                saver.waiting(now)
                // Only while a page of it shows (else when one does): no read behind Home or in the back stack.
                if ((before - now.keys).isNotEmpty() && opened != null && ready(sessions.sessionState.value)) reread.ask()
            }
        }
        // The read-back after a write: its mark while it waits, and a value the watch did not keep goes back.
        viewModelScope.launch {
            store.readBack.checking.collect { keys ->
                val before = saver.state.value.checking
                val now = keys.mapNotNull { SettingsCatalog.idOfCoded(it) }.toSet()
                saver.checking(now)
                // A read-back that ended: the watch's value is shown now (a value it did not keep comes back as a mismatch).
                if ((before - now).isNotEmpty()) local.update { it.copy(readIds = it.readIds + (before - now)) }
            }
        }
        viewModelScope.launch {
            store.readBack.mismatches.collect { m ->
                // Only the shown watch's: another watch's value never lands on this page.
                if (m.watch.isNotBlank() && sessions.connectedAddress()?.equals(m.watch, ignoreCase = true) == false) return@collect
                SettingsCatalog.idOfCoded(m.key)?.let { saver.rejected(it, m.onWatch, m.reason) }
            }
        }
    }

    fun open(categoryId: String) = open(SettingsCatalog.category(categoryId) ?: SettingsCatalog.WATCH, categoryId)

    /** Opens settings of several categories as one (Watch controls): read and changed as a category's are. */
    fun open(category: Category, key: String = category.id) {
        if (opened == key) return
        opened = key
        // The values as last read, at once: the page never stands empty while it reads or while the watch is away.
        val (cached, at) = store.cached(category.settings)
        if (cached.isNotEmpty()) saver.loaded(cached)
        local.update { it.copy(category = category, cachedAt = at.takeIf { cached.isNotEmpty() }, fresh = false,
            cachedIds = cached.keys, readIds = emptySet()) }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val caps = capabilities()
            val setBy = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { routinesSetting() }
            local.update { it.copy(capabilities = caps, loading = true, setBy = setBy) }
            // The watch on its way back (a reconnect, the setup of its link): the read waits for the setup to end, so it
            // never goes out in front of it. Gone or not connected: read as before (the kept values stay). No page of it
            // on screen any more (or the wait ran out): no read now, behind Home or at night; the gate reads once a page
            // shows with the watch there.
            // Given up visibly (emu479b: "Reading from the watch" for minutes): not read, with Try again; the gate
            // still reads once a page shows with the watch ready.
            if (!awaitSetUp()) {
                local.update { it.copy(loading = false, read = true, failed = true) }
                reread.ask()
                return@launch
            }
            val wanted = local.value.category.settings.filter { io.github.excusemi.pulsesquared.catalog.available(it, caps) }
            // A value not read (the watch away) keeps the one shown: never blanked by a read that gave nothing.
            val read = runCatching { store.read(wanted) }.getOrDefault(emptyMap()).filterValues { it != null }
            saver.loaded(read)
            val failed = readFailed(wanted, read.keys)
            local.update { it.copy(loading = false, read = true, fresh = it.fresh || read.isNotEmpty(), readIds = it.readIds + read.keys, failed = failed) }
        }
    }

    fun change(id: String, value: Any) {
        val s = SettingsCatalog.find(id) ?: return
        saver.change(id, value, AutoSaver.immediate(s.control))
        // A number for a value the watch can measure marks it set by hand on the watch (the same write): the row
        // stops saying Automatic at once, not only at the next read.
        SettingsCatalog.MEASURED_BY_WATCH[id]?.let { saver.loaded(mapOf(it to true)) }
    }

    /** Sends the changes whose write failed again. */
    fun retrySave() = saver.retry()

    /** Values a page wrote itself (the watch's sound modes, written with the per-event alerts): shown as the watch has them now. */
    fun loaded(values: Map<String, Any?>) = saver.loaded(values)

    internal companion object {
        /** A read that gave none of the [wanted] settings the watch keeps (phone settings answer by themselves). */
        fun readFailed(wanted: List<io.github.excusemi.pulsesquared.catalog.CatalogSetting>, got: Set<String>): Boolean {
            val fromWatch = wanted.filter { it.source !is io.github.excusemi.pulsesquared.catalog.Source.Phone }.map { it.id }
            return fromWatch.isNotEmpty() && fromWatch.none { it in got }
        }
    }

    private fun ready(session: io.github.excusemi.pulsesquared.session.SessionState) = session.link == LinkState.UP && session.phase is SessionPhase.Ready

    /**
     * Waits while the watch is on its way back or sets up its link ([io.github.excusemi.pulsesquared.ui.watchhealth.LinkWait]),
     * as Tide does; false when it gave up: no page of it on screen, or the watch did not come in time.
     */
    private suspend fun awaitSetUp(): Boolean {
        val wait = io.github.excusemi.pulsesquared.ui.watchhealth.TideViewModel
        val now = io.github.excusemi.pulsesquared.ui.watchhealth.LinkWait.of(sessions.sessionState.value)
        if (!wait.waits(now)) return true
        return wait.awaitLink(sessions.sessionState.map(io.github.excusemi.pulsesquared.ui.watchhealth.LinkWait::of), reread.onScreen)
    }

    private fun capabilities(): Set<String> = watchCapabilities(features)

    /** The settings the While routines that are on keep on the watch shown (one routine per setting), by name. */
    private fun routinesSetting(): Map<String, SetBy> = runCatching {
        io.github.excusemi.pulsesquared.routines.WhileRules.owners(
            io.github.excusemi.pulsesquared.routines.WhileRunner.store(app).all(io.github.excusemi.pulsesquared.session.ScreenWatch.key())
        ).mapValues { SetBy(io.github.excusemi.pulsesquared.routines.RoutineNames.shown(it.value, app.resources), it.value.id) }.let { m ->
            // The heart rate sensor's row is the measurement's: it says who sets it.
            m[io.github.excusemi.pulsesquared.hrsensor.HrSensor.KEY]?.let { m + (io.github.excusemi.pulsesquared.hrsensor.HrSensor.SETTING_ID to it) } ?: m
        }
    }.getOrDefault(emptyMap())
}

/**
 * The catalog capabilities of the watch the app shows now ([Capabilities.of]); inside one watch's work
 * ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]) that watch's, never the one opened on screen.
 */
fun watchCapabilities(features: IWatchFeatureManager): Set<String> =
    Capabilities.of(actingName() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.name()) { features.isFeatureSupported(it) }

/** The model name of the watch whose work runs now ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]); null outside one. */
private fun actingName(): String? = io.github.excusemi.pulsesquared.watch.PerWatch.acting()?.let { a ->
    runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.of(a)?.info?.name }.getOrNull()?.takeIf { it.isNotBlank() }
}
