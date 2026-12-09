package io.github.excusemi.pulsesquared.plugin.homeassistant

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginIcon
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.api.Provides
import io.github.excusemi.pulsesquared.plugin.api.SourceSpec
import io.github.excusemi.pulsesquared.plugin.api.Redact
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import timber.log.Timber

/**
 * Publishes every paired watch's values and controls to an MQTT broker (one connection for all watches), with Home
 * Assistant MQTT discovery, and runs the commands that come back. Events only mark what changed; publishing never
 * holds the watch.
 */
class HomeAssistantPlugin(
    private val linkFactory: () -> MqttLink = { PahoLink() },
    private val logger: (String) -> Unit = { Timber.tag("home_assistant_mqtt").i(it) },
    private val channelFactory: (BrokerConfig, HaChannel.Listener) -> HaChannel = { c, l -> HaSocket(c, l) },
    private val clock: () -> Long = System::currentTimeMillis,
) : WatchPlugin {
    override val id = ID
    override val name = NAME
    override val summary = HaTexts.EN.getValue("plugin.summary")
    override val description = HaTexts.EN.getValue("plugin.description")
    override val setupNeeds = HaTexts.EN.getValue("plugin.setup_needs")
    override val infoUrl = "$REPO/blob/main/docs/homeassistant.md"
    override val sourceUrl = "$REPO/tree/main/plugins/homeassistant"
    override val issuesUrl = "$REPO/issues"
    override val author = "ExcuseMi"
    override val license = "Apache-2.0"
    override val apiVersion = PluginApi.VERSION
    override val version = VERSION
    override val access = ACCESS
    override val strings = HaTexts.TABLE
    override val icon: PluginIcon get() = PluginIcon.Vector(HaIcon.image)

    /**
     * Required: the Home Assistant address and token (through Home Assistant), or the broker (direct), and what
     * [BrokerConfig.problem] checks besides. Read without writing (a new client id is made at the first start, not here).
     */
    override fun missingSetting(settings: io.github.excusemi.pulsesquared.plugin.api.StoredSettings): String? {
        offStorage = settings.storage()
        return missingField(BrokerConfig.load(ReadOnlyStorage(settings.storage())).problem(), java.util.Locale.getDefault().language)
    }

    /** Its store while it is off (from [missingSetting]): its page fills in the required settings before it is turned on. */
    @Volatile internal var offStorage: io.github.excusemi.pulsesquared.plugin.api.PluginStorage? = null

    /** One notification source, `notify`: what Home Assistant's notify action sends (its notificationReceived goes there). */
    override val provides = Provides(listOf(notifySource(HaTexts.EN)))

    /** Turn on a scene and run a script, for the app's bindings (plugin interface 0.4.20). */
    override val actions: List<io.github.excusemi.pulsesquared.plugin.api.ActionSpec>
        get() = HaActions.specs { k -> HaTexts.of(host, k, emptyMap(), null) }

    private val haActions = HaActions({ channel }, logger)

    override suspend fun runAction(id: String, params: Map<String, String>, ctx: io.github.excusemi.pulsesquared.plugin.api.ActionContext) =
        haActions.run(id, params)

    @Volatile private var host: PluginHost? = null

    /** The app's state as this plugin keeps it: the context, read again with each event ([refresh]). */
    @Volatile private var context: EventContext = EventContext.EMPTY

    /** The app's state as this plugin last read it (its screens read it here, never from the app). */
    internal fun state(): EventContext = context

    private suspend fun refresh() {
        host?.let { context = it.context() }
    }
    @Volatile private var bridge: Bridge? = null
    @Volatile private var link: MqttLink? = null
    @Volatile private var channel: HaChannel? = null
    @Volatile private var stats: StatsSync? = null
    @Volatile private var scope: CoroutineScope? = null
    private val runLock = Mutex()

    /** When the gap check of the statistics last ran (each connection, and at a [WatchEvent.Wake] a day later). */
    @Volatile private var historyAt = 0L

    private val _status = MutableStateFlow(HaTexts.of(null, "status_not_set_up", emptyMap(), null))
    private val dashboardStore = DashboardStore { host?.storage() }
    private val dashboards = DashboardSync({ channel }, dashboardStore) { w -> (bridge?.ids ?: host?.let(::HaIds))?.of(w) ?: HaIds.fresh(w) }
    private val _dashboardStatus = MutableStateFlow<Map<WatchId, DashboardResult>>(emptyMap())

    /** Facts for the person's "When" rules, mapped from entities on this plugin's page ([HaFacts]). */
    internal val facts = HaFacts({ host }, { channel }, logger)

    /** The person's fact mappings (as kept), for the settings screen. */
    internal fun factMappings(): List<FactMapping> = FactMappings.load(host?.storage())

    /** Adds a mapping; the key ([HaTexts]) of what is wrong, null when added. */
    internal fun addFact(name: String, entity: String, op: FactOp, value: String): String? {
        val list = factMappings()
        FactMappings.problem(list, name, entity, op, value)?.let { return it }
        facts.setMappings(host?.storage(), list + FactMapping(FactMappings.nextId(list), name.trim().take(60), entity.trim(), op, value.trim()))
        return null
    }

    internal fun removeFact(id: String) = facts.setMappings(host?.storage(), factMappings().filter { it.id != id })

    /** Triggers from Home Assistant on `<base>/<watch>/trigger/<id>`, named on this plugin's page ([HaTriggers]). */
    internal val haTriggers = HaTriggers({ host }, { host?.storage()?.let { BrokerConfig.load(it).baseTopic } ?: BrokerConfig.DEFAULT_BASE_TOPIC }, logger)

    /** The person's named triggers (as kept), for the settings screen. */
    internal fun triggerNames(): List<TriggerName> = TriggerNames.load(host?.storage())

    /** Adds a named trigger; the key ([HaTexts]) of what is wrong, null when added. */
    internal fun addTrigger(id: String, name: String): String? {
        val list = triggerNames()
        TriggerNames.problem(list, id, name)?.let { return it }
        haTriggers.setNames(host?.storage(), list + TriggerName(id.trim(), name.trim().take(60)))
        return null
    }

    internal fun removeTrigger(id: String) = haTriggers.setNames(host?.storage(), triggerNames().filter { it.id != id })

    /** The last dashboard result per watch, for the settings screen. */
    val dashboardStatus: StateFlow<Map<WatchId, DashboardResult>> get() = _dashboardStatus

    /** One line for the settings card. */
    val status: StateFlow<String> get() = _status

    private val _connect = MutableStateFlow<ConnectResult>(ConnectResult.Idle)

    /** The progress and result of the last connection attempt, for the line above Connect. */
    val connect: StateFlow<ConnectResult> get() = _connect

    private val _choices = MutableStateFlow<Map<WatchId, List<Adoption.Candidate>>>(emptyMap())

    /** Watches that wait for the person to choose their device in Home Assistant, with the devices each may be. */
    val choices: StateFlow<Map<WatchId, List<Adoption.Candidate>>> get() = _choices

    /** The person's answer for [watch]: an existing device, or null for a new one. */
    fun chooseDevice(watch: WatchId, candidate: Adoption.Candidate?) {
        val b = bridge ?: return
        scope?.launch { b.choose(watch, candidate) }
    }

    override suspend fun activate(host: PluginHost) {
        this.host = host
        // Its name in the app's language.
        host.declareSources(listOf(notifySource { k -> host.t(k) }))
        facts.start(host.storage())
        haTriggers.start(host.storage())
        scope =CoroutineScope(SupervisorJob() + Dispatchers.IO)
        runLock.withLock { refresh(); start() }
    }

    override suspend fun deactivate() {
        runLock.withLock { stop() }
        scope?.cancel()
        scope = null
        host = null
        context = EventContext.EMPTY
    }

    override suspend fun onEvent(event: WatchEvent) {
        val b = bridge ?: return
        // Every event may follow a change of state: the context first, so what is published is the state now.
        if (event is WatchEvent.ContextSnapshot) context = event.context else if (event !is WatchEvent.Logged) refresh()
        when (event) {
            is WatchEvent.Connected -> { b.connectionChanged(event.watch, true); dashboardSoon(event.watch) }
            is WatchEvent.Disconnected -> b.connectionChanged(event.watch, false)
            is WatchEvent.ValuesUpdated -> b.sync(event.watch)
            is WatchEvent.SettingChanged -> b.sync(event.watch)
            // The device's model in Home Assistant follows the picked one.
            is WatchEvent.ModelChanged -> b.sync(event.watch)
            is WatchEvent.HealthRead -> { b.sync(event.watch); history(event.watch, StatsSync.GAP_DAYS) }
            is WatchEvent.WorkoutStored -> { b.sync(event.watch); history(event.watch, null) }
            is WatchEvent.ButtonPressed -> b.buttonPressed(event.watch)
            is WatchEvent.WatchRemoved -> { b.removeWatch(event.watch); scope?.launch { dashboards.remove(event.watch, asked = false) } }
            is WatchEvent.WatchForgotten -> { b.forgetWatch(event.watch); scope?.launch { dashboards.remove(event.watch, asked = false) } }
            is WatchEvent.WatchRePaired -> { b.rePaired(event.from, event.watch); rePairedDashboard(event.from, event.watch) }
            is WatchEvent.Wake -> wake(b)
            is WatchEvent.Logged -> if (forwardEvents()) b.forward(event.event)
            else -> Unit
        }
    }

    /**
     * The host's periodic wake-up ([PluginNeeds.wakeEveryMinutes]), also in a process the app was stopped in: through
     * Home Assistant the states again, and the daily gap check of the statistics. Runs to the
     * end here: the host keeps the process until this returns.
     */
    private suspend fun wake(b: Bridge) {
        if (link?.hasWill == false) b.heartbeat()
        val st = stats ?: return
        if (clock() - historyAt < DAY_MILLIS) return
        historyAt = clock()
        context.pairedWatches().forEach { pw ->
            b.syncHistory(pw)
            st.sync(pw, StatsSync.GAP_DAYS)
        }
    }

    /** "Share health data with Home Assistant" as saved; on until switched off. */
    fun shareHealth(): Boolean = host?.storage()?.get(BrokerConfig.KEY_SHARE_HEALTH) != "false"

    /** Turns health data in Home Assistant on or off: saved, then a new connection without (or with) the health entities. */
    fun setShareHealth(on: Boolean) {
        val h = host ?: return
        scope?.launch {
            h.storage().put(BrokerConfig.KEY_SHARE_HEALTH, on.toString())
            runLock.withLock { stop(); refresh(); start() }
        }
    }

    /** "Send app events to Home Assistant" as saved; off until switched on. */
    fun forwardEvents(): Boolean = host?.storage()?.get(BrokerConfig.KEY_FORWARD_EVENTS) == "true"

    /** Turns forwarding the app's events on or off: saved, and the subscription follows; the connection stays. */
    fun setForwardEvents(on: Boolean) {
        val h = host ?: return
        scope?.launch {
            h.storage().put(BrokerConfig.KEY_FORWARD_EVENTS, on.toString())
            runLock.withLock { if (bridge != null) h.subscribe(if (on) EventForward.query() else null) }
        }
    }

    /** Whether the person let this plugin read the activity log: without it only its own events are forwarded. */
    fun activityLogAllowed(): Boolean = host?.activityLogAllowed() == true

    /** After the settings were saved: a new connection with them. */
    fun restart() {
        scope?.launch { runLock.withLock { stop(); refresh(); start() } }
    }

    internal fun host(): PluginHost? = host

    /** [key] of [HaTexts] in the app's language. */
    private fun tr(key: String, args: Map<String, Any?> = emptyMap()): String = HaTexts.of(host)(key, args)

    /** The plugin's dashboard of [watch]: null when it made none, else whether it still keeps it up to date. */
    fun dashboardState(watch: WatchId): DashboardStore.State? = dashboardStore.get(watch)?.state

    /** "Create dashboard" for [watch]: made now and kept up to date; pressing it again changes nothing. */
    fun createDashboard(watch: WatchId) = dashboardAction(watch) { dashboards.create(it) }

    /** "Take over": the dashboard of [watch] is the person's; the plugin stops changing it. */
    fun takeOverDashboard(watch: WatchId) {
        scope?.launch { dashboardDone(watch, dashboards.takeOver(watch)) }
    }

    /** "Remove dashboard": deletes the dashboard of [watch] only when the plugin made it. */
    fun removeDashboard(watch: WatchId) {
        scope?.launch { dashboardDone(watch, dashboards.remove(watch, asked = true)) }
    }

    /** The dashboard of [watch] as YAML for the raw configuration editor, to [onDone] on the main thread's next frame. */
    fun dashboardYaml(watch: WatchId, onDone: (DashboardResult) -> Unit) {
        val input = dashboardInput(watch) ?: return
        scope?.launch { onDone(dashboards.yaml(input)) }
    }

    private fun dashboardAction(watch: WatchId, action: suspend (DashboardInput) -> DashboardResult) {
        val input = dashboardInput(watch) ?: return
        scope?.launch { dashboardDone(watch, action(input)) }
    }

    /** What the dashboard of [watch] is made from now; null when the watch is not paired. */
    private fun dashboardInput(watch: WatchId): DashboardInput? {
        val h = host ?: return null
        val pw = context.pairedWatch(watch) ?: return null
        return DashboardInput(
            pw, h.settingCatalog(watch), stepGoal(watch), shareHealth(), Entities.unsupportedKeys(h.measurementCatalog(watch)),
            Dashboard.language(h.locale().languageTags),
        )
    }

    /** After discovery had time to reach Home Assistant: the dashboards the plugin keeps follow the entities. */
    private fun dashboardSoon(watch: WatchId? = null) {
        val h = host ?: return
        scope?.launch {
            delay(DASHBOARD_DELAY_MS)
            for (pw in context.pairedWatches().filter { watch == null || it.id == watch }) {
                val input = dashboardInput(pw.id) ?: continue
                dashboards.update(input)?.let { dashboardDone(pw.id, it) }
            }
        }
    }

    /** A watch paired again: the dashboard of its old id goes (when unchanged), a kept one is made for the new id. */
    private fun rePairedDashboard(from: WatchId, to: WatchId) {
        val e = dashboardStore.get(from)
        scope?.launch {
            dashboards.remove(from, asked = false)
            if (e?.state == DashboardStore.State.MANAGED) dashboardInput(to)?.let { dashboardDone(to, dashboards.create(it.copy(lang = e.lang))) }
        }
    }

    private fun dashboardDone(watch: WatchId, r: DashboardResult) {
        logger("Home Assistant dashboard: ${r.message}")
        _dashboardStatus.value = _dashboardStatus.value + (watch to r)
        if (r.failure) host?.status(PluginStatus.Error("Dashboard: ${r.message}"))
    }

    private fun stepGoal(watch: WatchId): Int? = (context.values(watch)["health.step_goal"] as? Number)?.toInt()

    /** History topics and, with the Home Assistant API, statistics for [watch]; [statDays] null: topics only. */
    private fun history(watch: WatchId, statDays: Long?) {
        val pw = context.pairedWatch(watch) ?: return
        val b = bridge ?: return
        val st = stats
        scope?.launch {
            b.syncHistory(pw)
            if (statDays != null) st?.sync(pw, statDays)
        }
    }

    private fun historyAll() {
        historyAt = clock()
        context.pairedWatches().forEach { history(it.id, StatsSync.GAP_DAYS) }
    }

    private fun start() {
        val h = host ?: return
        val sc = scope ?: return
        val cfg = BrokerConfig.load(h.storage())
        val problem = cfg.problem()
        h.declareNeeds(if (problem != null) PluginNeeds() else needs(cfg))
        if (problem != null) {
            val blank = cfg.haUrl.isBlank() && cfg.host.isBlank()
            val notSetUp = tr("status_not_set_up")
            val why = tr("status_not_set_up_why", mapOf("problem" to tr(problem)))
            _status.value = if (blank) notSetUp else why
            _connect.value = if (blank) ConnectResult.Idle else ConnectResult.Failed(why)
            h.status(PluginStatus.Ok(notSetUp))
            return
        }
        val through = cfg.mode == ConnectMode.THROUGH_HA
        val server = if (through) NAME else tr("broker_word")
        var haLink: HaLink? = null
        var refused = false
        val ch: HaChannel? = if (through || cfg.hasHaApi) channelFactory(cfg, object : HaChannel.Listener {
            override fun onReady() {
                logger("Home Assistant: connected")
                if (through) haLink?.ready() else historyAll()
                dashboardSoon()
                facts.onReady()
            }

            override fun onLost(reason: String, authRefused: Boolean) {
                val r = cfg.scrub(reason)
                logger("Home Assistant: not connected: $r")
                refused = authRefused
                if (authRefused) h.status(PluginStatus.Error(r))
                if (through) haLink?.lost(r)
                facts.onLost()
            }
        }) else null
        val l: MqttLink = if (through) HaLink { channel }.also { haLink = it } else linkFactory()
        lateinit var b: Bridge
        b = Bridge(
            h, ::state, l, cfg, VERSION, later = { ms, block -> sc.launch { delay(ms); block() } }, adoptScanMs = Bridge.ADOPT_SCAN_MS,
            onChoices = { c -> if (bridge === b) choicesChanged(h, c) }, onTrigger = haTriggers::fire, log = logger,
        )
        channel = ch
        link = l
        bridge = b
        // The triggers' topics name the base topic, which may have changed.
        haTriggers.declare()
        stats = if (ch != null && cfg.shareHealth) StatsSync(h, { channel }, logger, ids = b.ids) else null
        val where = if (through) Redact.url(cfg.haUrl) else Redact.url(cfg.serverUri())
        logger("MQTT: connecting to $where")
        _status.value = tr("status_connecting", mapOf("where" to if (through) NAME else cfg.host))
        _connect.value = ConnectResult.Connecting(if (through) NAME else cfg.host)
        l.connect(cfg, b.will, object : MqttLink.Listener {
            override fun onConnected() {
                if (bridge !== b) return
                refused = false
                _status.value = if (through) tr("status_connected_ha") else tr("status_connected_to", mapOf("host" to cfg.host))
                logger("MQTT: connected")
                sc.launch {
                    b.onConnected()
                    // A watch without kept ids is published once its device in Home Assistant was looked for.
                    b.awaitScan()
                    // The result names what Home Assistant was told, so "connected" is never an empty promise.
                    val done = ConnectResult.Connected(if (cfg.discovery) b.announcedEntities() else null)
                    if (bridge === b) {
                        _connect.value = done
                        h.status(PluginStatus.Ok(choiceLine(h, context, b.choices()) ?: tr("connect_connected", emptyMap())))
                    }
                    historyAll()
                }
            }

            override fun onConnectionLost(reason: String) {
                if (bridge !== b) return
                val r = cfg.scrub(reason)
                val why = if (refused) tr("reason_login") else ConnectResult.reason(r, server, ::tr)
                val line = tr("status_not_connected", mapOf("why" to why))
                _status.value = line
                _connect.value = ConnectResult.Failed(why)
                h.status(PluginStatus.Error(line))
                logger("MQTT: not connected: $r")
            }

            override fun onMessage(topic: String, payload: String) {
                if (bridge !== b) return
                sc.launch { b.handle(topic, payload) }
            }
        })
        ch?.start()
        if (cfg.forwardEvents) h.subscribe(EventForward.query())
    }

    private fun choicesChanged(h: PluginHost, c: Map<WatchId, List<Adoption.Candidate>>) {
        _choices.value = c
        choiceLine(h, context, c)?.let { h.status(PluginStatus.Ok(it)) }
            ?: (_connect.value as? ConnectResult.Connected)?.let { h.status(PluginStatus.Ok(tr("connect_connected", emptyMap()))) }
    }

    private fun stop() {
        host?.subscribe(null)
        val l = link
        val b = bridge
        val ch = channel
        link = null
        bridge = null
        stats = null
        _choices.value = emptyMap()
        if (l != null && b != null) {
            b.goingOffline()
            l.disconnect(if (l.hasWill) b.will else null)
        }
        ch?.stop()
        channel = null
        facts.onLost()
    }

    companion object {
        /** The field of each settings problem ([BrokerConfig.problem]): its label key in [HaTexts]. */
        private val PROBLEM_FIELD = mapOf(
            "problem_no_ha_address" to "ha_address", "problem_token_needs_address" to "ha_address", "problem_ha_scheme" to "ha_address",
            "problem_no_token" to "token", "problem_token_space" to "token",
            "problem_no_broker" to "broker", "problem_broker_chars" to "broker", "problem_ws_path" to "broker",
            "problem_port" to "port", "problem_password_user" to "user", "problem_base_topic" to "base", "problem_prefix" to "prefix",
        )

        /** The name of the field of [problem] in [language] ("Home Assistant address"); null for no problem. */
        fun missingField(problem: String?, language: String): String? {
            val field = PROBLEM_FIELD[problem ?: return null] ?: return HaTexts.EN[problem] ?: problem
            return (if (language == "nl") HaTexts.NL[field] else null) ?: HaTexts.EN[field] ?: field
        }

        const val ID = "home_assistant_mqtt"
        const val NAME = "Home Assistant" // same in every language
        const val REPO = "https://github.com/ExcuseMi/pulse-squared"

        /** The plugin's version (homeassistant/build.gradle, tag v<version>). */
        const val VERSION = "0.1.13"
        const val DAY_MILLIS = 24 * 3_600_000L

        const val DASHBOARD_DELAY_MS = 15_000L

        /** Through Home Assistant: woken to send the states again ([Bridge.heartbeat]). */
        const val HEARTBEAT_WAKE_MIN = Bridge.HEARTBEAT_MIN.toInt()

        /** Direct to a broker with the Home Assistant API: woken a few times a day for the daily gap check. */
        const val GAP_WAKE_MIN = 360

        /** The status line while a watch waits for the choice of its device; null when none waits. */
        fun choiceLine(h: PluginHost, state: EventContext, c: Map<WatchId, List<Adoption.Candidate>>): String? {
            val w = c.keys.firstOrNull() ?: return null
            val tr = HaTexts.of(h)
            return tr("choice_line", mapOf("watch" to (state.watchName(w) ?: tr("your_watch", emptyMap()))))
        }

        /** What the host reads and sends for [cfg]: settings always, health only while it is shared. */
        fun needs(cfg: BrokerConfig) = PluginNeeds(
            values = if (cfg.shareHealth) Entities.VALUE_KEYS else Entities.VALUE_KEYS_WITHOUT_HEALTH,
            settings = true,
            buttonPress = true,
            healthReads = cfg.shareHealth,
            wakeEveryMinutes = when {
                cfg.mode == ConnectMode.THROUGH_HA -> HEARTBEAT_WAKE_MIN
                cfg.hasHaApi && cfg.shareHealth -> GAP_WAKE_MIN
                else -> null
            },
        )

        const val SOURCE_NOTIFY = "notify"

        /**
         * The source `notify`, with the defaults of before: When Always, and a message waits for the watch until its
         * deadline (an hour, [Bridge.NOTIFY_KEEP_MILLIS]). The person may set a rule, a wait and skip words.
         */
        fun notifySource(texts: Map<String, String>) = notifySource { texts.getValue(it) }

        fun notifySource(t: (String) -> String) = SourceSpec(
            SOURCE_NOTIFY, t("source_notify"), t("source_notify_about"),
            defaultWhen = SourceSpec.WHEN_ALWAYS, defaultWait = SourceSpec.WAIT_UNTIL_DEADLINE,
        )

        /** Everything the watch and phone give but the phone's location, which no entity uses; every control. */
        val ACCESS = PluginAccess(
            reads = DataUse.ALL - DataUse.PHONE_LOCATION - DataUse.CALENDAR,
            controls = Control.ALL,
            sendsTo = listOf(HaTexts.EN.getValue("plugin.sends_to.0"), HaTexts.EN.getValue("plugin.sends_to.1")),
            stores = listOf(HaTexts.EN.getValue("plugin.stores.0"), HaTexts.EN.getValue("plugin.stores.1")),
            uses = setOf(
                Capability.BATTERY, Capability.TEMPERATURE, Capability.STEPS, Capability.HEALTH_LOG, Capability.HEART_RATE,
                Capability.SLEEP, Capability.BLOOD_OXYGEN, Capability.WORKOUTS, Capability.NOTIFICATIONS,
                Capability.WATCH_SETTINGS, Capability.HEALTH_SETTINGS, Capability.FIRMWARE_INFO, Capability.HOME_TIME,
                Capability.TIMER,
            ),
        )
    }

    override val ui: PluginUi by lazy { HaUi(this) }
}
