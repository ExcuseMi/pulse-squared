package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchValues
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Between the host and the broker, for one broker setting. Publishes each watch's retained topics (discovery, states,
 * availability) only when they changed, empties the ones a watch no longer has (also of a forgotten watch), and turns
 * command messages into host calls. Thread safe: publishing runs under one lock, host calls that wait run outside it.
 */
class Bridge(
    private val host: PluginHost,
    /** The app's state as the plugin keeps it from the context ([EventContext]); read, never asked of the app. */
    private val state: () -> EventContext,
    private val link: MqttLink,
    val config: BrokerConfig,
    pluginVersion: String,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val today: () -> LocalDate = LocalDate::now,
    /** Runs the block after the delay in ms, off the caller's thread (the plugin's scope); tests run it by hand. */
    private val later: (Long, () -> Unit) -> Unit = { _, _ -> },
    /** Each watch's Home Assistant ids, kept by watch. */
    val ids: HaIds = HaIds(host),
    /**
     * How long a watch without kept ids waits for the broker's retained discovery configs before it is published, to
     * take over its device in Home Assistant ([Adoption]); 0: no look, new ids at once.
     */
    private val adoptScanMs: Long = 0L,
    /** The watches whose device the person must choose, each with the devices it may be (empty: none left). */
    private val onChoices: (Map<WatchId, List<Adoption.Candidate>>) -> Unit = {},
    /** A message on a watch's trigger topic ([Topics.triggerFilter]): the trigger fired, or why not ([HaTriggers.fire]). */
    private val onTrigger: (WatchId, String, String) -> PluginResult<Unit> = { _, _, _ -> PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.NOT_SUPPORTED, "no triggers") },
    private val log: (String) -> Unit,
) {
    val topics = Topics(config.baseTopic, config.discoveryPrefix, ids::of)

    init {
        ids.adopting = adoptScanMs > 0 && config.discovery
    }

    /**
     * No expire_after: a sensor with it starts unavailable and is set unavailable again by every change of its config,
     * and a retained state does not undo that (all sensors unavailable after a plugin update). A value the
     * watch never gave shows unknown; the app's absence shows through the availability topics.
     */
    private val discovery = Discovery(topics, pluginVersion, health = config.shareHealth)
    private val lock = Any()

    /** What this connection published per topic: the broker keeps retained messages, so equal ones are not sent again. */
    private val sent = HashMap<String, String>()

    /** Connected state from the latest Connected/Disconnected event, newer than [state] may be. */
    private val connectedNow = HashMap<WatchId, Boolean>()

    /** The last will, and the goodbye of a planned stop: the bridge goes offline, the entities show unavailable. */
    val will: Will get() = Will(topics.bridgeAvailability, OFFLINE)

    /** After every (re)connection: availability, the command subscription, every watch, and the forgotten ones emptied. */
    fun onConnected() = synchronized(lock) {
        sent.clear()
        // The subscriptions are gone: a scan that was running starts again for the watches still waiting.
        if (scanning) { scanning = false; scanGen++ }
        publish(topics.bridgeAvailability, ONLINE, retain = true)
        clearOldBridge()
        if (!link.subscribe(topics.commandFilter)) log("MQTT: could not subscribe to the command topics")
        if (!link.subscribe(topics.triggerFilter)) log("MQTT: could not subscribe to the trigger topics")
        // Home Assistant says "online" on its restart: discovery and states go out again then.
        if (config.discovery && !link.subscribe(topics.haStatus)) log("MQTT: could not subscribe to the Home Assistant status")
        val paired = state().pairedWatches()
        val nodes = paired.map { topics.node(it.id) }.toSet()
        host.storage().keys().filter { it.startsWith(TOPICS_KEY) }.map { it.removePrefix(TOPICS_KEY) }
            .filter { it !in nodes }.forEach { clearNode(it) }
        paired.forEach { syncLocked(it) }
        while (queued.isNotEmpty() && link.publish(queued.first().topic, queued.first().payload, retain = false)) queued.removeFirst()
        while (activityQueued.isNotEmpty() && link.publish(activityQueued.first().topic, activityQueued.first().payload, retain = false)) activityQueued.removeFirst()
    }

    /** The discovery configs sent on this connection: the entities Home Assistant was told about. */
    fun announcedEntities(): Int = synchronized(lock) { sent.count { (t, p) -> t.endsWith("/config") && p.isNotEmpty() } }

    /** [watch]'s values, settings, capabilities or catalogue may have changed. */
    fun sync(watch: WatchId) = synchronized(lock) {
        state().pairedWatches().firstOrNull { it.id == watch }?.let { syncLocked(it) }
        Unit
    }

    fun syncAll() = synchronized(lock) { state().pairedWatches().forEach { syncLocked(it) } }

    /** Home Assistant restarted (or lost its retained configs): every config and state again. */
    fun rediscover() = synchronized(lock) {
        sent.clear()
        publish(topics.bridgeAvailability, ONLINE, retain = true)
        state().pairedWatches().forEach { syncLocked(it) }
    }

    /** States and availability again although unchanged: repairs anything Home Assistant lost while the app runs. */
    fun heartbeat() = synchronized(lock) {
        sent.keys.removeAll { !it.endsWith("/config") }
        publish(topics.bridgeAvailability, ONLINE, retain = true)
        state().pairedWatches().forEach { syncLocked(it) }
    }

    /**
     * [watch]'s states again although unchanged. Runs [ANNOUNCE_DELAY_MS] after its discovery configs changed: Home
     * Assistant sets up or updates the entities from them first, and a state sent before that is lost to them.
     */
    fun announce(watch: WatchId) = synchronized(lock) {
        val root = topics.availability(watch).removeSuffix("availability")
        sent.keys.removeAll { it.startsWith(root) }
        state().pairedWatches().firstOrNull { it.id == watch }?.let { syncLocked(it) }
        Unit
    }

    /** A planned stop: the bridge and every watch go offline (through Home Assistant there is no last will to do it). */
    fun goingOffline() = synchronized(lock) {
        if (link.connected) {
            state().pairedWatches().forEach { link.publish(topics.availability(it.id), OFFLINE, retain = true) }
            link.publish(topics.bridgeAvailability, OFFLINE, retain = true)
        }
        sent.clear()
    }

    fun connectionChanged(watch: WatchId, connected: Boolean) {
        synchronized(lock) { connectedNow[watch] = connected }
        sync(watch)
    }

    /**
     * A press of the watch button: one event message, never retained. While the broker is away the press is kept
     * (the newest [MAX_QUEUED]) and sent at the next connection, so an automation still runs.
     */
    fun buttonPressed(watch: WatchId) = synchronized(lock) {
        val m = Pending(topics.button(watch), BUTTON_PAYLOAD)
        if (!link.connected || !link.publish(m.topic, m.payload, retain = false)) {
            queued.addLast(m)
            while (queued.size > MAX_QUEUED) queued.removeFirst()
        }
    }

    private data class Pending(val topic: String, val payload: String)

    /**
     * One of the app's events for Home Assistant ([EventForward]): never retained; while the broker is away the newest
     * [MAX_QUEUED] are kept apart from the presses and sent at the next connection.
     */
    fun forward(e: io.github.excusemi.pulsesquared.plugin.api.EventRecord) = synchronized(lock) {
        if (!EventForward.forwarded(e)) return@synchronized
        val m = Pending(e.watch?.let(topics::activity) ?: topics.bridgeActivity, EventForward.payload(e))
        if (!link.connected || !link.publish(m.topic, m.payload, retain = false)) {
            activityQueued.addLast(m)
            while (activityQueued.size > MAX_QUEUED) activityQueued.removeFirst()
        }
    }

    /** Forwarded events kept while the broker was away, oldest first. */
    private val activityQueued = ArrayDeque<Pending>()

    /** Event messages kept while the broker was away, oldest first. */
    private val queued = ArrayDeque<Pending>()

    /** [watch] was removed from the app: every retained topic it had is emptied, so Home Assistant drops the device. */
    fun removeWatch(watch: WatchId) = synchronized(lock) {
        connectedNow.remove(watch)
        renaming.remove(watch)
        waiting.remove(watch)
        if (choices.remove(watch) != null) onChoices(choices.toMap())
        clearNode(topics.node(watch))
        ids.forget(watch)
    }

    /**
     * The person deleted the data of the removed [watch]: every retained topic of its node (the one kept with the watch,
     * read without storing anything) is emptied, so Home Assistant drops the device. The host deletes its ids after.
     * The broker away: the topics stay listed and go at the next connection (no paired watch has that node).
     */
    fun forgetWatch(watch: WatchId) = synchronized(lock) {
        connectedNow.remove(watch)
        renaming.remove(watch)
        waiting.remove(watch)
        if (choices.remove(watch) != null) onChoices(choices.toMap())
        val node = runCatching { host.storage(watch).get(HaIds.KEY_NODE) }.getOrNull()?.takeIf { it.isNotBlank() } ?: Topics.safe(watch.key)
        val n = loadTopics(node).size
        clearNode(node)
        ids.forget(watch)
        val left = runCatching { host.storage().get(TOPICS_KEY + node) != null }.getOrDefault(false)
        log("Watch data deleted: ${if (left) "its $n Home Assistant topics are emptied at the next connection" else "$n Home Assistant topics of ${watch.key} emptied"}")
    }

    /** [from] re-paired as [to]: Home Assistant drops the device of the old id and gets the watch under the new one. */
    fun rePaired(from: WatchId, to: WatchId) = synchronized(lock) {
        connectedNow.remove(from)
        renaming.remove(from)
        waiting.remove(from)
        if (choices.remove(from) != null) onChoices(choices.toMap())
        clearNode(topics.node(from))
        ids.forget(from)
        state().pairedWatches().firstOrNull { it.id == to }?.let { syncLocked(it) }
        Unit
    }

    // Commands

    suspend fun handle(topic: String, payload: String) {
        if (topic.endsWith("/config") && topic.startsWith(topics.prefix + "/")) return found(topic, payload)
        if (topic == topics.haStatus) {
            if (payload.trim().equals(ONLINE, ignoreCase = true)) rediscover()
            return
        }
        topics.parseTrigger(topic)?.let { (node, id) -> return trigger(node, id, payload) }
        val (node, rest) = topics.parseCommand(topic) ?: return
        val watch = state().pairedWatches().firstOrNull { topics.node(it.id) == node }
        if (watch == null) {
            log("MQTT: a command for a watch that is not paired")
            return
        }
        val target = rest.joinToString("/")
        when {
            rest.size == 2 && rest[0] == "setting" -> changeSetting(watch, rest[1], payload)
            rest == listOf("notify") -> notify(watch, payload)
            rest == listOf("refresh") -> answer(
                watch.id, target, null,
                host.command(watch.id, WatchCommand.RefreshValues, Delivery.NextConnection(key = "mqtt.refresh"), CommandPayload.context(payload)),
            )
            else -> refuse(watch.id, target, null, "unknown command")
        }
    }

    private suspend fun changeSetting(watch: PairedWatch, key: String, payload: String) {
        val target = "setting/$key"
        // The value as a plain payload, or wrapped with the reason an automation gave.
        val (value, why) = CommandPayload.setting(payload)
        val info: SettingInfo = host.settingCatalog(watch.id).firstOrNull { Topics.safe(it.key) == key }
            ?: return refuse(watch.id, target, value, "not a setting of this watch")
        when (val c = SettingValue.check(info, value)) {
            is Checked.Refused -> refuse(watch.id, target, value, c.reason)
            is Checked.Ok -> answer(
                watch.id, target, value,
                host.command(watch.id, WatchCommand.ChangeSettings(mapOf(info.key to c.value)), Delivery.NextConnection(key = "mqtt.setting.${info.key}"), why),
            )
        }
        // A control shows the watch's real value again after a refused or failed change (a written one is read back).
        val last = lastResult[watch.id]
        if (last == "refused" || last == "failed") restoreState(watch.id, info.key)
    }

    /**
     * A message on `<base>/<watch>/trigger/<id>`: the app's trigger [id] for that watch, its payload's fields (a JSON
     * object, optional) for the actions. The values are the person's: never in a log line or the result.
     */
    private fun trigger(node: String, id: String, payload: String) {
        val watch = state().pairedWatches().firstOrNull { topics.node(it.id) == node }
        if (watch == null) {
            log("MQTT: a trigger for a watch that is not paired")
            return
        }
        val target = "trigger/$id"
        when (val r = onTrigger(watch.id, id, payload)) {
            is PluginResult.Ok -> result(watch.id, target, null, "done", null)
            is PluginResult.Failed -> result(watch.id, target, null, "refused", "${r.reason.name.lowercase()}: ${r.message}")
        }
    }

    private suspend fun notify(watch: PairedWatch, payload: String) {
        val n = NotifyPayload.parse(payload) ?: return refuse(watch.id, "notify", null, "empty notification")
        // The text is the person's: never in a log line or the result.
        // A fact for the app first: its routing sends it to the watch as a request caused by it.
        answer(watch.id, "notify", null, host.notificationReceived(watch.id, n, Delivery.NextConnection(keepMillis = NOTIFY_KEEP_MILLIS), CommandPayload.context(payload)))
    }

    private fun refuse(watch: WatchId, target: String, value: String?, reason: String) {
        log("MQTT: $target refused: $reason")
        result(watch, target, value, "refused", reason)
    }

    private fun answer(watch: WatchId, target: String, value: String?, r: PluginResult<Delivered>) {
        when (r) {
            is PluginResult.Ok -> result(watch, target, value, if (r.value == Delivered.NOW) "done" else "queued", null)
            is PluginResult.Failed -> {
                log("MQTT: $target failed: ${r.reason.name.lowercase()}")
                result(watch, target, value, "failed", "${r.reason.name.lowercase()}: ${r.message}")
            }
        }
    }

    private val lastResult = HashMap<WatchId, String>()

    private fun restoreState(watch: WatchId, key: String) = synchronized(lock) {
        sent.remove(topics.settingState(watch, key))
        state().pairedWatches().firstOrNull { it.id == watch }?.let { syncLocked(it) }
        Unit
    }

    private fun result(watch: WatchId, target: String, value: String?, status: String, reason: String?) = synchronized(lock) {
        lastResult[watch] = status
        if (status == "done" || status == "queued") log("MQTT: $target $status")
        val m = linkedMapOf<String, Any?>("target" to target)
        if (value != null) m["value"] = value.trim().take(MAX_ECHO)
        m["status"] = status
        if (reason != null) m["reason"] = reason
        link.publish(topics.result(watch), Json.write(m), retain = false)
        Unit
    }

    // Publishing

    private fun syncLocked(w: PairedWatch) {
        if (!link.connected) return
        if (w.id in choices) return
        if (w.id in waiting || ids.held(w.id) || (ids.adopting && ids.undecided(w.id))) return startScan(w.id)
        val current = ids.of(w.id)
        if (current.prefix != ExternalIds.ID_PREFIX) return rename(w, current)
        val values = state().values(w.id)
        val catalog = host.settingCatalog(w.id)
        val desired = LinkedHashMap<String, String>()
        if (config.discovery) desired.putAll(discovery.build(w, values, catalog, unsupported(w)))
        desired[topics.availability(w.id)] = if (online(w)) ONLINE else OFFLINE
        desired.putAll(states(w, values, catalog))
        val node = topics.node(w.id)
        val before = loadTopics(node)
        // A value missing now (not read yet since an app restart) keeps its last value: only the topics of entities the
        // watch no longer has are emptied. The last value is sent again from storage, not only left retained: a changed
        // config (a plugin update, a firmware not read yet) makes Home Assistant set the entity up anew, and the retained
        // state does not reach it then (sleep sensors would stay "unknown" after an update until the next read).
        val own = stateTopics(w, catalog)
        val last = loadStates(node)
        val kept = before.filter { it in own && it !in desired.keys }
        for (t in kept) last[t]?.let { desired[t] = it }
        val wanted = desired.keys + kept
        var ok = true
        for (t in before - wanted) ok = publish(t, "", retain = true) && ok
        var configChanged = false
        for ((t, p) in desired) {
            if (t.endsWith("/config") && sent[t] != p) configChanged = true
            ok = publish(t, p, retain = true) && ok
        }
        if (ok && before != wanted) saveTopics(node, wanted)
        else if (!ok) saveTopics(node, before + wanted)
        val states = desired.filterKeys { it in own }
        if (states != last) saveStates(node, states)
        if (configChanged) later(ANNOUNCE_DELAY_MS) { announce(w.id) }
    }

    /** Value keys of measurements [w]'s family does not have: no entity for them (a lower one emptied). */
    private fun unsupported(w: PairedWatch): Set<String> = Entities.unsupportedKeys(host.measurementCatalog(w.id))

    /** Every state topic [w] has an entity for, with or without a value now. */
    private fun stateTopics(w: PairedWatch, catalog: List<SettingInfo>): Set<String> =
        Entities.valuesFor(w.capabilities, config.shareHealth, unsupported(w)).map { topics.state(w.id, it.obj) }.toSet() +
            catalog.map { topics.settingState(w.id, it.key) }

    /**
     * A watch that keeps its link up (ALWAYS_CONNECTED) is unavailable while disconnected; one that connects by its
     * button stays available with its last values (it is away most of the day by design).
     */
    private fun online(w: PairedWatch): Boolean =
        Capability.ALWAYS_CONNECTED !in w.capabilities || (connectedNow[w.id] ?: w.connected)

    /** State topic to payload for [w]: its values, then its settings. Absent values publish nothing. */
    internal fun states(w: PairedWatch, values: WatchValues, catalog: List<SettingInfo>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val types = host.valueCatalog().associate { it.key to it.type }
        for (e in Entities.valuesFor(w.capabilities, config.shareHealth, unsupported(w))) {
            val v: Any? = if (e.key == "watch.connected") connectedNow[w.id] ?: w.connected else Entities.convert(e, values[e.key], zone(), types[e.key])
            Values.format(v)?.let { out[topics.state(w.id, e.obj)] = it }
        }
        val settings = state().settings(w.id).values
        for (s in catalog) {
            SettingValue.format(s, settings[s.key])?.let { out[topics.settingState(w.id, s.key)] = it }
        }
        return out
    }

    // The rename of the ids to ExternalIds.ID_PREFIX (once per watch with an old prefix)

    /** Watches whose old configs were emptied, waiting [RENAME_DELAY_MS] before the configs under the new ids go out. */
    private val renaming = HashSet<WatchId>()

    /**
     * Moves [w] from its [old] ids to [ExternalIds.ID_PREFIX] with the same node: first every retained discovery
     * config it has is emptied, so Home Assistant removes the old entities (and the device) and frees their entity
     * ids; [RENAME_DELAY_MS] later the new ids are kept and the configs go out again, each with its default_entity_id,
     * so the new entities get the same entity ids and their history goes on. Nothing else is published meanwhile.
     */
    private fun rename(w: PairedWatch, old: HaIds.Ids) {
        if (w.id in renaming) return
        val configs = loadTopics(old.node).filter { it.endsWith("/config") }
        var ok = true
        for (t in configs) ok = publish(t, "", retain = true) && ok
        // Not all emptied (the broker went away): the next connection or sync tries again, still under the old ids.
        if (!ok) return
        if (configs.isEmpty()) {
            ids.decide(w.id, HaIds.Ids(ExternalIds.ID_PREFIX, old.node))
            return syncLocked(w)
        }
        renaming += w.id
        log("MQTT: Home Assistant ids move to ${ExternalIds.ID_PREFIX}: ${configs.size} old configs emptied, the new ones follow")
        later(RENAME_DELAY_MS) { renamed(w.id, old.node) }
    }

    private fun renamed(w: WatchId, node: String) = synchronized(lock) {
        if (!renaming.remove(w)) return@synchronized
        ids.decide(w, HaIds.Ids(ExternalIds.ID_PREFIX, node))
        state().pairedWatches().firstOrNull { it.id == w }?.let { syncLocked(it) }
        Unit
    }

    /** The retained availability under an older version's default base topic ([BrokerConfig.KEY_OLD_BASE_TOPIC]), once. */
    private fun clearOldBridge() {
        val s = runCatching { host.storage() }.getOrNull() ?: return
        val old = s.get(BrokerConfig.KEY_OLD_BASE_TOPIC)?.takeIf { it.isNotBlank() } ?: return
        if (old == topics.base) return s.delete(BrokerConfig.KEY_OLD_BASE_TOPIC)
        val bridge = Topics(old, config.discoveryPrefix)
        if (link.publish(bridge.bridgeAvailability, "", retain = true)) s.delete(BrokerConfig.KEY_OLD_BASE_TOPIC)
    }

    private fun clearNode(node: String) {
        val topicsOf = loadTopics(node) + loadHistory(node).keys
        var ok = true
        for (t in topicsOf) ok = publish(t, "", retain = true) && ok
        if (ok) {
            host.storage().delete(TOPICS_KEY + node)
            host.storage().delete(HISTORY_KEY + node)
            host.storage().delete(STATES_KEY + node)
        }
    }

    // Taking over an existing device (Adoption)

    /** Watches waiting for the scan. */
    private val waiting = LinkedHashSet<WatchId>()

    /** Watches whose device the person chooses ([choose]), with the devices each may be. */
    private val choices = LinkedHashMap<WatchId, List<Adoption.Candidate>>()
    private val entries = LinkedHashMap<String, Adoption.Entry>()
    private var scanning = false
    private var scanGen = 0
    private var scanDone = CompletableDeferred<Unit>().also { it.complete(Unit) }

    /** Waits (at most a little longer than the scan) until no scan runs. */
    suspend fun awaitScan() {
        val d = synchronized(lock) { scanDone }
        withTimeoutOrNull(adoptScanMs + SCAN_GRACE_MS) { d.await() }
    }

    /** The watches whose device the person chooses now. */
    fun choices(): Map<WatchId, List<Adoption.Candidate>> = synchronized(lock) { choices.toMap() }

    /**
     * [w]'s device in Home Assistant: [candidate], or null for a new device. False when [w] has no choice open, or
     * [candidate] is not one of its devices or is another watch's now.
     */
    fun choose(w: WatchId, candidate: Adoption.Candidate?): Boolean = synchronized(lock) {
        val open = choices[w] ?: return false
        if (candidate != null && candidate !in open) return false
        // Another watch took that device meanwhile: two watches never share one device.
        if (candidate != null && state().pairedWatches().any { it.id != w && !ids.held(it.id) && !ids.undecided(it.id) && topics.node(it.id) == candidate.ids.node }) return false
        choices.remove(w)
        decide(w, candidate)
        onChoices(choices.toMap())
        state().pairedWatches().firstOrNull { it.id == w }?.let { syncLocked(it) }
        true
    }

    private fun startScan(w: WatchId) {
        ids.hold(w)
        waiting += w
        if (scanning) return
        scanning = true
        val gen = ++scanGen
        entries.clear()
        if (scanDone.isCompleted) scanDone = CompletableDeferred()
        log("MQTT: looking for this watch's device in Home Assistant")
        if (!link.subscribe(Adoption.filter(topics.prefix))) log("MQTT: could not subscribe to the discovery configs")
        later(adoptScanMs) { endScan(gen) }
    }

    private fun found(topic: String, payload: String) = synchronized(lock) {
        if (!scanning || payload.isEmpty()) return@synchronized
        if (entries.size >= Adoption.MAX_ENTRIES && topic !in entries) return@synchronized
        Adoption.entry(topics.prefix, topic, payload)?.let { entries[topic] = it }
        Unit
    }

    private fun endScan(gen: Int) = synchronized(lock) {
        if (gen != scanGen || !scanning) return@synchronized
        scanning = false
        link.unsubscribe(Adoption.filter(topics.prefix))
        scanDone.complete(Unit)
        // Without the broker the configs may not have come: the watches wait for the next connection's scan.
        if (!link.connected) return@synchronized
        val paired = state().pairedWatches().associateBy { it.id }
        val pending = waiting.filter { it in paired }
        waiting.clear()
        val taken = paired.keys.filter { it !in pending && !ids.held(it) && !ids.undecided(it) }.map { topics.node(it) }.toSet() +
            host.storage().keys().filter { it.startsWith(TOPICS_KEY) }.map { it.removePrefix(TOPICS_KEY) }
        val found = pending.associateWith { w ->
            val pw = paired.getValue(w)
            Adoption.candidates(entries.values, pw.name, Discovery.model(pw, state().values(w)), taken)
        }
        entries.clear()
        for ((w, list) in found) {
            val shared = list.size == 1 && found.any { (o, l) -> o != w && list[0] in l }
            when {
                list.isEmpty() -> decide(w, null)
                list.size == 1 && !shared -> decide(w, list[0])
                else -> choices[w] = list
            }
        }
        if (choices.isNotEmpty()) log("MQTT: ${choices.size} watch(es) wait for the choice of their Home Assistant device")
        onChoices(choices.toMap())
        pending.filter { it !in choices }.forEach { w -> paired[w]?.let { syncLocked(it) } }
    }

    /** Keeps [candidate]'s ids for [w] (null: new ones); its config topics become the watch's, so unused ones are emptied. */
    private fun decide(w: WatchId, candidate: Adoption.Candidate?) {
        ids.decide(w, candidate?.ids)
        if (candidate == null) return
        log("MQTT: this watch takes over its device in Home Assistant (${candidate.entities} entities)")
        val node = candidate.ids.node
        saveTopics(node, loadTopics(node) + candidate.topics)
    }

    // History topics (HistoryTopics): the last days, each published again only when it changed.

    suspend fun syncHistory(watch: PairedWatch) {
        if (Capability.HEALTH_LOG !in watch.capabilities && Capability.WORKOUTS !in watch.capabilities) return
        if (ids.held(watch.id)) return
        val w = watch.id
        val range = HistoryRange.days(HistoryTopics.firstDay(today()), today())
        // Health kept out of Home Assistant: nothing is built, so the topics published before are emptied below.
        val built = if (!config.shareHealth) emptyMap() else HistoryTopics.build(
            topics, w,
            host.history(w, DataKind.Hours, range).valueOrNull().orEmpty(),
            host.history(w, DataKind.HeartRate, range).valueOrNull().orEmpty(),
            host.history(w, DataKind.Workouts, range).valueOrNull().orEmpty(),
            zone(),
        )
        synchronized(lock) {
            if (!link.connected) return
            val node = topics.node(w)
            val stored = loadHistory(node)
            val next = LinkedHashMap<String, String>()
            for ((t, p) in built) {
                val h = Integer.toHexString(p.hashCode())
                when {
                    stored[t] == h -> next[t] = h
                    link.publish(t, p, retain = true) -> next[t] = h
                    else -> stored[t]?.let { next[t] = it }
                }
            }
            // Days (and workouts) older than the kept days are emptied, so the broker keeps a bounded history.
            for ((t, h) in stored) if (t !in built && !link.publish(t, "", retain = true)) next[t] = h
            if (next.isEmpty()) host.storage().delete(HISTORY_KEY + node)
            else host.storage().put(HISTORY_KEY + node, next.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        }
    }

    private fun loadHistory(node: String): Map<String, String> =
        host.storage().get(HISTORY_KEY + node)?.split('\n')?.mapNotNull { l ->
            val i = l.lastIndexOf('\t')
            if (i <= 0) null else l.substring(0, i) to l.substring(i + 1)
        }?.toMap().orEmpty()

    private fun publish(topic: String, payload: String, retain: Boolean): Boolean {
        if (sent[topic] == payload) return true
        if (!link.publish(topic, payload, retain)) return false
        sent[topic] = payload
        return true
    }

    private fun loadTopics(node: String): Set<String> =
        host.storage().get(TOPICS_KEY + node)?.split('\n')?.filter { it.isNotBlank() }?.toSet().orEmpty()

    /** The last state payload per state topic of [node], kept across app restarts. */
    private fun loadStates(node: String): Map<String, String> =
        host.storage().get(STATES_KEY + node)?.split('\n')?.mapNotNull { l ->
            val i = l.indexOf('\t')
            if (i <= 0) null else l.substring(0, i) to unescape(l.substring(i + 1))
        }?.toMap().orEmpty()

    private fun saveStates(node: String, states: Map<String, String>) {
        if (states.isEmpty()) host.storage().delete(STATES_KEY + node)
        else host.storage().put(STATES_KEY + node, states.entries.joinToString("\n") { "${it.key}\t${escape(it.value)}" })
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                out.append(when (s[i + 1]) { 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; else -> s[i + 1] })
                i += 2
            } else { out.append(c); i++ }
        }
        return out.toString()
    }

    private fun saveTopics(node: String, t: Set<String>) {
        if (t.isEmpty()) host.storage().delete(TOPICS_KEY + node) else host.storage().put(TOPICS_KEY + node, t.joinToString("\n"))
    }

    companion object {
        const val ONLINE = "online"
        const val OFFLINE = "offline"

        /** Plugin storage key per watch node: every retained topic published for it, to empty them later. */
        const val TOPICS_KEY = "topics."

        /** Plugin storage key per watch node: the last payload of each state topic, sent again after a restart. */
        const val STATES_KEY = "states."

        /** Plugin storage key per watch node: the history topics published, with a hash of each payload. */
        const val HISTORY_KEY = "history."

        /** Through Home Assistant: every state again this often ([heartbeat]). */
        const val HEARTBEAT_MIN = 30L

        /** How long Home Assistant gets to set up the entities of new or changed configs before the states follow. */
        const val ANNOUNCE_DELAY_MS = 5_000L

        /**
         * Between emptying a watch's configs under its old ids and sending them under the new ones ([rename]): Home
         * Assistant removes the old entities first, so the new ones get the same entity ids.
         */
        const val RENAME_DELAY_MS = 5_000L

        /** How long a watch without kept ids waits for the retained discovery configs ([Adoption]). */
        const val ADOPT_SCAN_MS = 3_000L
        private const val SCAN_GRACE_MS = 2_000L
        const val MAX_ECHO = 60
        const val NOTIFY_KEEP_MILLIS = 3_600_000L
        const val MAX_QUEUED = 50
        val BUTTON_PAYLOAD: String = Json.write(mapOf("event_type" to Discovery.EVENT_PRESS))
    }
}
