package io.github.excusemi.pulsesquared.providers.builtin.content

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.catalog.WatchBusyGate
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.core.ContentOwners
import io.github.excusemi.pulsesquared.providers.core.ContentRequest
import io.github.excusemi.pulsesquared.providers.core.ContentResult
import io.github.excusemi.pulsesquared.providers.core.ContentSlot
import io.github.excusemi.pulsesquared.providers.core.ContentStore
import io.github.excusemi.pulsesquared.providers.core.ContentWriter
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.FactUse
import io.github.excusemi.pulsesquared.providers.core.FamilySlots
import io.github.excusemi.pulsesquared.providers.core.LastWrite
import io.github.excusemi.pulsesquared.providers.core.Owner
import io.github.excusemi.pulsesquared.providers.core.OwnerWhy
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.plugin.PluginProviders
import io.github.excusemi.pulsesquared.routine.live.RoutineWork
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchface.FacePin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One slot as the On the watch page shows it: its owner (and name), who can fill it, and its last write. */
data class SlotRow(
    val slot: ContentSlot,
    val owner: Owner,
    val ownerName: String?,
    /** Provider id to name, built-ins first. */
    val candidates: List<Pair<String, String>>,
    val last: LastWrite? = null,
) {
    /** A choice only when an alternative to the built-in is installed (exclusive role). */
    val hasChoice: Boolean get() = candidates.size > 1
}

/**
 * The app's side of watch content: the built-in content providers ([BuiltinContent]), the one
 * [ContentWriter] (owners in the watch store, FacePin, WatchBusyGate, the App log), the gate of the plugins' direct
 * writes of content keys, the slots of a watch for the pages, the tide facts and Remote help's part `content`.
 */
object LiveContent {
    @Volatile private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val store: ContentStore by lazy { ContentStore(AppStores.watchStore(requireNotNull(app))) }

    val owners: ContentOwners by lazy { ContentOwners(store, { ProviderRegistry.app.all.value }, ::active) }

    val writer: ContentWriter by lazy {
        ContentWriter(
            owners, store,
            pinned = { FacePin.holds(FacePin.until.value, System.currentTimeMillis()) },
            busy = { w -> w.isNotBlank() && WatchBusyGate.shared.holds(w) },
            log = { AppLog.log(LogSource.App, it) },
        )
    }

    /** [r] through [writer]; before [install] (a test of a feature alone) straight to [sink]. */
    suspend fun write(r: ContentRequest, sink: suspend () -> WriteOutcome): ContentResult {
        if (app == null) return when (val out = sink()) {
            WriteOutcome.Done -> ContentResult.Written
            WriteOutcome.Waiting -> ContentResult.Waiting(ContentWriter.AWAY)
            is WriteOutcome.Failed -> ContentResult.Failed(out.reason)
        }
        return writer.write(r, sink)
    }

    fun install(context: Context) {
        val c = context.applicationContext
        app = c
        ProviderRegistry.app.register(BuiltinContent { app?.let { io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(it) } })
        FactUse.listen { scope.launch { followTide(it) } }
        scope.launch { followTide(c) }
    }

    private var tide: Job? = null

    /** The tide facts are worked out again and again only while a rule or routine uses one. Reads the whole store: not on the main thread. */
    @Synchronized
    private fun followTide(c: Context) {
        if (!FactUse.usesProvider(c, BuiltinContent.TIDE)) { tide?.cancel(); tide = null; return }
        if (tide?.isActive == true) return
        tide = RoutineWork.track("tide facts", scope.launch {
            while (isActive) {
                runCatching { tideFacts(c) }.onFailure { timber.log.Timber.w(it, "Tide facts not worked out") }
                delay(TIDE_TICK_MS)
            }
        })
    }

    /** Tests: nothing runs any more. */
    internal fun resetForTest() { scope.coroutineContext.cancelChildren(); tide = null; app = null }

    /** Whether built-in [provider] fills [slot] on [watch] now (it is the default owner while it does). */
    fun active(provider: ProviderId, watch: String, slot: ContentSlot): Boolean {
        val c = app ?: return false
        return when (provider) {
            BuiltinContent.AUTOFACE -> io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.isOn(c, watch)
            // Automatic tide mode fills the ports by itself; fixed ports are the person's own picks.
            BuiltinContent.TIDE -> runCatching {
                io.github.excusemi.pulsesquared.tide.FixedPortsStore(AppStores.watchStore(c)).mode(watch) == io.github.excusemi.pulsesquared.tide.TideMode.AUTOMATIC
            }.getOrDefault(false)
            // The cities the person picks on the World time page.
            BuiltinContent.WORLDTIME -> true
            // The alarm the wake-up alarms use as a quiet backup (claimed when first needed).
            BuiltinContent.WAKEUP -> runCatching {
                io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.alarms(c).isNotEmpty() &&
                    io.github.excusemi.pulsesquared.smartalarm.SmartAlarmStore(AppStores.watchStore(c)).load(watch).slot == slot.n - 1
            }.getOrDefault(false)
            else -> false
        }
    }

    /** The slots of the watch model named [name]. */
    fun family(name: String): FamilySlots {
        if (name.isBlank()) return FamilySlots()
        val caps = io.github.excusemi.pulsesquared.TabCaps.of(name)
        return FamilySlots(
            faces = caps.health,
            tidePorts = if (caps.tide) io.github.excusemi.pulsesquared.tide.FixedPorts.SLOTS else 0,
            worldCities = io.github.excusemi.pulsesquared.worldtime.WorldTime.slots(name),
            alarms = caps.alarmCount,
        )
    }

    /**
     * The slots of [watch] (model [name]) the page lists: those some provider can fill; an alarm only where its owner
     * fills it or a choice exists (the others are the person's own alarms).
     */
    fun rows(watch: String, name: String): List<SlotRow> = family(name).slots().mapNotNull { slot ->
        val cands = owners.candidates(slot)
        if (cands.isEmpty()) return@mapNotNull null
        val owner = owners.owner(watch, slot)
        val row = SlotRow(slot, owner, owners.name(owner.provider), cands.map { it.id.value to it.name }, runCatching { store.last(watch)[slot.id] }.getOrNull())
        if (slot.kind == SlotKind.ALARM && !row.hasChoice && owner.why != OwnerWhy.DEFAULT && owner.why != OwnerWhy.CHOSEN && row.last == null) null else row
    }

    /** What the person picked for [slot] on [watch] (a provider id or [ContentStore.NOBODY]); null: never picked. */
    fun choice(watch: String, slot: ContentSlot): String? = runCatching { store.choices(watch)[slot.id] }.getOrNull()

    /** The person picked [owner] for [slot] on [watch] (a provider id, [ContentStore.NOBODY], or null for the default). */
    fun choose(watch: String, slot: ContentSlot, owner: String?) {
        store.choose(watch, slot, owner)
        val name = when (owner) {
            null -> "the default (${owners.name(owners.owner(watch, slot).provider) ?: "nobody"})"
            ContentStore.NOBODY -> "nobody (left as set on the watch)"
            else -> owners.name(ProviderId(owner))
        }
        AppLog.log(LogSource.App, "Watch content [$watch]: ${slot.log} now filled by $name (picked on its page)")
    }

    /**
     * A plugin's direct settings write ([keys], `ChangeSettings` or JS `watch.setSetting`): why it is refused, or null.
     * Writing the face or its item gives the plugin an implicit content role (it is offered for those slots); it
     * writes them only while it owns them. Each refusal is a line in the App log and the slot's last write.
     */
    fun refusal(provider: ProviderId, providerName: String, watch: String, values: Map<String, Any?>, reason: String?): String? {
        val content = values.filterKeys { it in PluginProviders.CONTENT_KEYS }
        if (content.isEmpty() || app == null) return null
        if (store.addImplicit(provider)) {
            AppLog.log(LogSource.App, "Watch content: $providerName sets the face, offered for the face and its item (implicit content role)")
            ProviderRegistry.app.refresh()
        }
        for ((key, value) in content) {
            val slot = ContentSlot(PluginProviders.CONTENT_KEYS.getValue(key))
            val why = writer.directRefusal(provider, watch, slot)
            if (why != null) {
                writer.record(ContentRequest(watch, slot, provider, providerName, value.toString(), reason ?: "a settings write"), ContentResult.Skipped(why))
                return "$key: $why (Watch tab > On the watch)"
            }
        }
        return null
    }

    /** A plugin's direct write of content keys that went through: each slot's last write and an App log line. */
    fun written(provider: ProviderId, providerName: String, watch: String, values: Map<String, Any?>, reason: String?, waiting: Boolean) {
        if (app == null) return
        values.filterKeys { it in PluginProviders.CONTENT_KEYS }.forEach { (key, v) ->
            val slot = ContentSlot(PluginProviders.CONTENT_KEYS.getValue(key))
            writer.record(ContentRequest(watch, slot, provider, providerName, v.toString(), reason ?: "a settings write"),
                if (waiting) ContentResult.Waiting(ContentWriter.AWAY) else ContentResult.Written)
        }
    }

    /** World city [slot] of the watch in [zone]: its pick waits in the setting queue with the others, as the World time page sends it. */
    suspend fun worldCity(context: Context, slot: Int, zone: String): WriteOutcome {
        val id = runCatching { java.time.ZoneId.of(zone).id }.getOrNull() ?: return WriteOutcome.Failed(io.github.excusemi.pulsesquared.log.StepReasons.notATimeZone(zone))
        val queue = context.appEntry().catalog().queue
        val waiting = io.github.excusemi.pulsesquared.worldtime.WorldTime.decode(queue.of()[io.github.excusemi.pulsesquared.worldtime.WorldTime.QUEUE_ID]?.value as? String).orEmpty()
        val name = io.github.excusemi.pulsesquared.worldtime.WorldZones().choice(id, java.util.Locale.ENGLISH).english
        val picks = io.github.excusemi.pulsesquared.worldtime.WorldTime.merge(waiting, org.avmedia.gshockapi.driver.WorldCity(slot, name, id))
        return queue.changeValue(io.github.excusemi.pulsesquared.worldtime.WorldTime.QUEUE_ID, io.github.excusemi.pulsesquared.worldtime.WorldTime.encode(picks), null, auto = true)
    }

    /** The tide facts (`app:tide/...`): high or low water within an hour at the watch's port, in the tide area. */
    private suspend fun tideFacts(context: Context) {
        val now = System.currentTimeMillis()
        val port = context.appEntry().tidePort()
        val stations = stations ?: port.stations().also { stations = it }
        val sent = port.sent()
        val station = sent?.let { s -> stations.firstOrNull { io.github.excusemi.pulsesquared.tide.TidePorts.hash(it) == s.hash } }
            ?: (io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.place(context) as? io.github.excusemi.pulsesquared.autolight.Place.At)
                ?.let { io.github.excusemi.pulsesquared.tide.TidePorts.nearest(it.lat, it.lon, stations)?.station }
        val facts = TideFacts.of(station, now).toMutableMap()
        facts[TideFacts.AREA] = runCatching {
            val st = io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.store(context)
            val s = st.load()
            if (s.on && s.isOn(io.github.excusemi.pulsesquared.autoface.Moment.TIDE)) st.state.inTide else null
        }.getOrNull() to null
        FactStore.app.putAll(facts.mapKeys { SourceKeys.of(BuiltinContent.TIDE, it.key) })
    }

    @Volatile private var stations: List<org.avmedia.gshockapi.io.TideStation>? = null

    private const val TIDE_TICK_MS = 5 * 60_000L

    /** Remote help: per watch, each slot's owner (and why), its candidates and its last write (value, reason, end). */
    fun stateJson(): JsonObject = JsonObject().apply {
        val watch = runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }.getOrDefault("")
        val name = runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.name() }.getOrDefault("")
        addProperty("watch", watch)
        add("implicit", JsonArray().apply { runCatching { store.implicit() }.getOrDefault(emptySet()).forEach { add(it) } })
        add("slots", JsonArray().apply {
            runCatching { rows(watch, name) }.getOrDefault(emptyList()).forEach { r ->
                add(JsonObject().apply {
                    addProperty("slot", r.slot.id)
                    addProperty("owner", r.owner.provider?.value)
                    addProperty("why", r.owner.why.name.lowercase())
                    addProperty("choice", r.hasChoice)
                    add("candidates", JsonArray().apply { r.candidates.forEach { add(it.first) } })
                    r.last?.let { l ->
                        add("last", JsonObject().apply {
                            addProperty("at", java.time.Instant.ofEpochMilli(l.at).toString())
                            addProperty("by", l.provider)
                            addProperty("value", l.value)
                            addProperty("reason", l.reason)
                            addProperty("end", l.end.name.lowercase())
                            l.detail?.let { addProperty("detail", it) }
                        })
                    }
                })
            }
        })
    }
}
