package io.github.excusemi.pulsesquared.plugins

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.SettingWrites
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SourceMessage
import io.github.excusemi.pulsesquared.plugin.api.SourceSettings
import io.github.excusemi.pulsesquared.plugin.api.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.plugin.PluginSources
import io.github.excusemi.pulsesquared.providers.plugin.WatchSend
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watchvalues.SettingsCheck
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/**
 * One plugin's view of the app ([PluginHost]), one per activation; everything goes through the [hub]. No call lets an
 * exception out. Revoked when the plugin stops ([revoke]): suspend calls give STOPPED, reads give nothing, storage
 * still works.
 */
class AppPluginHost(
    private val hub: PluginHub,
    private val plugin: WatchPlugin,
    private val id: String = plugin.id,
    /** A user plugin (script) this plugin runs: the writes are its own ([PluginHost.userPlugin]); revoked with [parent]. */
    private val user: UserPlugin? = null,
    private val parent: AppPluginHost? = null,
) : PluginHost, RevocableHost {
    private val prefix = PluginNamespaces.prefixOf(id)
    private val name: String get() = user?.name ?: runCatching { plugin.name }.getOrDefault(id)
    @Volatile private var ownRevoked = false
    private val revoked: Boolean get() = ownRevoked || parent?.revoked == true

    override fun revoke() {
        ownRevoked = true
        runCatching { hub.eventFeed.unsubscribe(id) }
    }

    private val stopped = PluginResult.Failed(FailReason.STOPPED, "the plugin was stopped")

    override val context: Context get() = hub.context
    override val appVersion: String get() = hub.appVersion
    override val apiVersion: String get() = PluginApi.VERSION

    override fun locale(): PluginLocale = AppLocale.current

    private val strings by lazy { runCatching { plugin.strings }.getOrDefault(emptyMap()) }

    /** The plugin's texts as shown, with their English: its status lines reach the App log in English. */
    private val echo = io.github.excusemi.pulsesquared.plugin.api.EnglishEcho()

    override fun t(key: String, args: Map<String, Any?>, count: Number?): String = runCatching {
        val shown = PluginStrings(strings, locale()).t(key, args, count)
        echo.remember(shown, PluginStrings(strings, ENGLISH).t(key, args, count))
        shown
    }.getOrDefault(key)

    private val access = runCatching { plugin.access }.getOrDefault(PluginAccess())
    private val refused = ConcurrentHashMap.newKeySet<String>()

    /** Not served: the watch lacks a capability the plugin requires. */
    private fun unsupported(watch: WatchId): PluginResult.Failed? {
        val support = WatchSupport.of(access, hub.capsOf(watch))
        if (support !is WatchSupport.NotSupported) return null
        if (refused.add("watch $watch")) hub.log(id, "$watch is not served: it has no ${support.missing.joinToString { it.name.lowercase() }}")
        return PluginResult.Failed(FailReason.NOT_SUPPORTED, "this watch has no ${support.missing.joinToString { it.name.lowercase() }}")
    }

    /** The plugin's key per watch ([PluginWatches]): a user plugin's own ([PluginInstances.userKey]), else this plugin's. */
    private val instanceKey: String = user?.let { PluginInstances.userKey(it.id) } ?: id

    private val isRuntime: Boolean get() = user == null && runCatching { plugin.isRuntime }.getOrDefault(false)

    /**
     * A write to a watch the plugin (or the user plugin) is off for is refused, so an instance never writes to another
     * watch; a write that goes is logged with its plugin and watch.
     */
    private fun offFor(watch: WatchId, what: String): PluginResult.Failed? {
        if (isRuntime) return null
        if (onFor(instanceKey, watch)) {
            hub.log(id, "instance of $instanceKey for $watch: $what")
            return null
        }
        if (refused.add("off $watch")) hub.log(id, "$instanceKey is off for $watch: its writes there are refused")
        return PluginResult.Failed(FailReason.INVALID, "the plugin is off for this watch")
    }

    /** Whether [key] is on for [watch] ([PluginWatches], the first watch [io.github.excusemi.pulsesquared.watch.PerWatch.owner]). */
    private fun onFor(key: String, watch: WatchId): Boolean =
        PluginWatches.on(hub.kv, io.github.excusemi.pulsesquared.watch.PerWatch.owner(hub.context, hub.kv), key, watch.key)

    /** Refused because the plugin did not declare it; one log line per kind of refusal. */
    private fun notDeclared(what: String): PluginResult.Failed {
        if (refused.add(what)) hub.log(id, "not declared, refused: $what")
        return PluginResult.Failed(FailReason.NOT_DECLARED, "not declared: $what")
    }

    /** The actor of this host's writes: the plugin's own, or the user plugin's (PLUGIN, kind USER, via this plugin). */
    private val writer: Actor? = user?.let { Actor.plugin(it.id, it.name, it.version, PluginKind.USER).copy(via = listOf(id)) }

    override fun userPlugin(plugin: UserPlugin): PluginHost =
        if (user != null || Control.USER_PLUGINS !in access.controls || !USER_ID.matches(plugin.id)) DeniedWrites(this, notDeclared(AccessGuard.words(Control.USER_PLUGINS)))
        else AppPluginHost(hub, this.plugin, id, plugin, this)

    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> =
        notify(watch, notification, delivery, RequestContext())

    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> = call {
        if (Control.NOTIFICATIONS !in access.controls) notDeclared("notifications")
        else unsupported(watch) ?: offFor(watch, "notification") ?: routeOld(watch, notification, delivery, reasonOf(context), context.causedBy)
    }

    /** This plugin as a provider: `plugin:<id>`, or `js:<id>` for the JS plugin it runs. */
    private val providerId: ProviderId = user?.let { ProviderId.js(it.id) } ?: ProviderId.plugin(id)

    /** The write of a source message to the watch now, as this plugin's request (its reason and the event it reacts to). */
    private fun sender(causedBy: String?, first: Pair<io.github.excusemi.pulsesquared.providers.core.SourceMessage, WatchNotification>? = null): WatchSend =
        io.github.excusemi.pulsesquared.providers.plugin.hubSender(hub, id, writer, causedBy, first)

    /**
     * An old `notify` / `notificationReceived`: a message of the plugin's default source (or its first declared one).
     * Its delivery is its deadline: [Delivery.Now] may not wait, [Delivery.NextConnection] waits its keep time (a newer
     * one of the same key takes the place of a held one).
     */
    private suspend fun routeOld(watch: WatchId, n: WatchNotification, delivery: Delivery, reason: String?, causedBy: String?): PluginResult<Delivered> {
        val now = System.currentTimeMillis()
        val keep = delivery as? Delivery.NextConnection
        val msg = io.github.excusemi.pulsesquared.providers.core.SourceMessage(
            n.title, n.text, n.kind, n.app,
            key = keep?.key?.let { PluginSources.replacePrefix(it) + java.util.UUID.randomUUID() },
            deadline = if (keep == null) now else now + keep.keepMillis.coerceIn(0, MAX_KEEP_MS),
            reason = reason, summary = SUMMARY,
        )
        return hub.sources.submit(providerId, name, null, watch.key, msg, sender(causedBy, msg to n), replace = keep?.key)
    }

    override suspend fun message(source: String, watch: WatchId, message: SourceMessage, context: RequestContext): PluginResult<Delivered> = call {
        if (Control.NOTIFICATIONS !in access.controls) return@call notDeclared("notifications")
        unsupported(watch) ?: offFor(watch, "message of source $source") ?: run {
            val reason = message.reason?.trim()?.take(RequestContext.MAX_REASON)?.ifEmpty { null } ?: reasonOf(context)
            val msg = io.github.excusemi.pulsesquared.providers.core.SourceMessage(
                message.title, message.text, message.kind, message.app ?: name, key = message.key?.take(MAX_KEY), deadline = message.deadline,
                reason = reason, summary = SUMMARY,
            )
            hub.sources.submit(providerId, name, source, watch.key, msg, sender(context.causedBy))
        }
    }

    override fun declareSources(sources: List<SourceSpec>) {
        if (revoked) return
        // A JS plugin's are its manifest's (provides.sources).
        if (user != null) return
        runCatching {
            if (hub.declaredSources.declare(providerId, sources)) {
                hub.log(id, "sources: " + sources.joinToString { it.id }.ifEmpty { "none" })
                ProviderRegistry.app.refresh()
            }
        }
    }

    override fun sourceSkipped(source: String, watch: WatchId?, reason: String) {
        if (revoked) return
        runCatching { hub.sources.skipped(providerId, name, source, watch?.key, reason) }
    }

    override fun sourceSettings(source: String, watch: WatchId): SourceSettings? = read(null) { hub.sources.settings(providerId, name, source, watch.key) }

    override fun declareConditions(conditions: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec>) {
        if (revoked) return
        // A JS plugin's are its manifest's (provides.conditions).
        if (user != null) return
        runCatching { hub.live.declareConditions(providerId, id, conditions) }
    }

    override fun setCondition(id: String, value: Boolean?, validForMs: Long?): PluginResult<Unit> {
        if (revoked) return stopped
        return runCatching { hub.live.setCondition(providerId, id, value, validForMs) }.getOrElse { PluginResult.Failed(FailReason.INTERNAL, "not set") }.also {
            if (it is PluginResult.Failed && refused.add("condition $id ${it.reason}")) hub.log(this.id, "condition $id refused: ${it.message}")
        }
    }

    override fun declareTriggers(triggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec>) {
        if (revoked) return
        // A JS plugin's are its manifest's (provides.triggers).
        if (user != null) return
        runCatching { hub.live.declareTriggers(providerId, id, triggers) }
    }

    override fun fireTrigger(id: String, watch: WatchId?, fields: Map<String, String>): PluginResult<Unit> {
        if (revoked) return stopped
        return runCatching { hub.live.fireTrigger(providerId, name, writer ?: hub.actorOf(this.id), id, watch?.key, fields) }
            .getOrElse { PluginResult.Failed(FailReason.INTERNAL, "not fired") }
    }

    override fun publishCalendar(id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): PluginResult<Unit> {
        if (revoked) return stopped
        // A JS plugin publishes only the calendars of its manifest (provides.calendars): the runtime checks that first.
        return runCatching { hub.live.publishCalendar(providerId, this.id, this.name, id, name, events) }.getOrElse { PluginResult.Failed(FailReason.INTERNAL, "not published") }
    }

    override fun removeCalendar(id: String) {
        if (revoked) return
        runCatching { hub.live.removeCalendar(providerId, this.id, id) }
    }

    /**
     * The fact first (who it came to, its source line and kind, never its words), then the routing: a watch this plugin
     * serves gets it as a request caused by the fact, as [notify] would send it. The phone's own rules (the switch, the
     * chosen apps, ongoing and silent ones) are about Android's notifications and do not apply.
     */
    override suspend fun notificationReceived(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> = call {
        if (Control.NOTIFICATIONS !in access.controls) return@call notDeclared("notifications")
        if (Events.tooDeep(context.causedBy)) return@call PluginResult.Failed(FailReason.INVALID, "a chain of more than ${Events.MAX_DEPTH} reactions")
        val skip = unsupported(watch) ?: offFor(watch, "notification received")
        val fact = Events.emit(
            EventKind.NOTIFICATION_RECEIVED, writer ?: hub.actorOf(id), receivedFields(notification, skip?.message), watch = watch.key,
            reason = reasonOf(context), causedBy = context.causedBy,
        )
        when {
            skip != null -> skip
            fact == null -> PluginResult.Failed(FailReason.INVALID, "a chain of more than ${Events.MAX_DEPTH} reactions")
            else -> routeOld(watch, notification, delivery, reasonOf(context), fact.id)
        }
    }

    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> =
        command(watch, command, delivery, RequestContext())

    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery, context: RequestContext): PluginResult<Delivered> = call {
        if (!AccessGuard.mayRun(access, command)) return@call notDeclared((AccessGuard.controlsOf(command) - access.controls).joinToString { AccessGuard.words(it) })
        unsupported(watch)?.let { return@call it }
        offFor(watch, "command ${command.javaClass.simpleName}")?.let { return@call it }
        when (command) {
            WatchCommand.RefreshValues -> {
                if (access.reads.isEmpty()) return@call notDeclared("values (no data declared)")
                if (hub.isConnected(watch)) hub.refreshValues(watch, writer ?: hub.actorOf(id), reasonOf(context), context.causedBy)
                else if (delivery is Delivery.NextConnection) CommandScheduler.QUEUED // every connection reads the values
                else CommandScheduler.NOT_CONNECTED
            }
            is WatchCommand.ChangeSettings -> changeSettings(watch, command.values, delivery, context, viaContent = false)
        }
    }

    /**
     * A plugin's settings write: checked, then through the watch queue. [viaContent]: from [setContent], whose
     * [io.github.excusemi.pulsesquared.providers.core.ContentWriter] checked the owner and records the write; a direct
     * write of a content key (the face, its item) is refused unless this plugin owns the slot.
     */
    private suspend fun changeSettings(watch: WatchId, values: Map<String, Any?>, delivery: Delivery, context: RequestContext, viaContent: Boolean): PluginResult<Delivered> =
        when (val c = WatchSettingRegistry.checkAll(values, hub.watchName(watch))) {
            // All or nothing: one unknown key or bad value and nothing is written.
            is SettingsCheck.Refused -> PluginResult.Failed(c.reason, c.message)
            // Heart rate measurement is set by Heart rate sensor in the app, never by a plugin.
            is SettingsCheck.Ok -> if (HrSensor.refusesPlugin(c.values.keys)) {
                PluginResult.Failed(FailReason.INVALID, HR_SENSOR)
            } else io.github.excusemi.pulsesquared.conditions.WhenRunner.refusal(watch.key, c.values.keys)?.let {
                // A setting a "When" rule switches on this watch (the step reminder ...): the rule owns it.
                PluginResult.Failed(FailReason.INVALID, it)
            } ?: nightRefusal(c.values.keys, watch.key) ?: (if (viaContent) null else contentRefusal(watch, c.values, context))?.let {
                // The face or its item: only the slot's owner writes it (Watch tab > On the watch).
                PluginResult.Failed(FailReason.INVALID, it)
            } ?: hub.scheduler.submit(id, watch, delivery, "settings ${c.values.keys.joinToString()}", timeoutMs = 60_000,
                request = EventKind.WATCH_SETTING_CHANGE_REQUESTED, fields = RecentWords.settingFields(c.values),
                reason = reasonOf(context), causedBy = context.causedBy, actor = writer,
                // The settings' state now, after this request.
                after = { r, req ->
                    if (r is PluginResult.Ok) WatchFacts.settingsWritten(watch.key, c.values, req?.id)
                    if (r is PluginResult.Ok && !viaContent) runCatching {
                        io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.written(providerId, name, watch.key, c.values, reasonOf(context), r.value == Delivered.AT_NEXT_CONNECTION)
                    }
                }) {
                // Checked again where it runs: a write parked for the next connection may run at night.
                refusedAtRun(c.values.keys, watch.key) ?: SettingWrites.during(c.values.keys) { hub.writeSettings(name, watch, c.values) }
            }
        }

    /** Why a direct write of the face or its item is refused: another provider fills the slot, or the face is pinned; null: this plugin owns it. */
    private fun contentRefusal(watch: WatchId, values: Map<String, Any>, context: RequestContext): String? = runCatching {
        io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.refusal(providerId, name, watch.key, values, reasonOf(context))
    }.getOrNull()

    override suspend fun setContent(slot: String, watch: WatchId, value: String): PluginResult<Delivered> = call {
        val live = io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
        val s = io.github.excusemi.pulsesquared.providers.core.ContentSlot.parse(slot.trim().uppercase())
            ?: return@call PluginResult.Failed(FailReason.INVALID, "unknown slot $slot (FACE, CUSTOM_ITEM, WORLD_CITY:<n>)")
        if (!s.kind.forPlugins) return@call PluginResult.Failed(FailReason.NOT_SUPPORTED, "plugins do not fill ${s.kind.key} yet")
        val declared = { p: io.github.excusemi.pulsesquared.providers.core.Provider? -> p?.content?.any { s.kind in it.kinds } == true }
        if (!declared(ProviderRegistry.app.provider(providerId)) && !declared(ProviderRegistry.app.refresh().firstOrNull { it.id == providerId }))
            return@call notDeclared("content ${s.kind.key}")
        unsupported(watch)?.let { return@call it }
        offFor(watch, "content ${s.id}")?.let { return@call it }
        if (!live.family(hub.watchName(watch).orEmpty()).has(s)) return@call PluginResult.Failed(FailReason.INVALID, "this watch has no ${s.id}")
        // Inside the night window guarded content ([NightGuard.GUARDED]) is refused, never written later; the rest goes.
        val guardKey = when (s.kind) {
            io.github.excusemi.pulsesquared.providers.core.SlotKind.FACE -> "watch_face"
            io.github.excusemi.pulsesquared.providers.core.SlotKind.CUSTOM_ITEM -> "custom_slot"
            else -> NightGuard.WORLD
        }
        nightRefusal(setOf(guardKey), watch.key)?.let { return@call it }
        var sent: PluginResult<Delivered>? = null
        val ctx = RequestContext(reason = "set by $name")
        val r = io.github.excusemi.pulsesquared.providers.core.ContentRequest(watch.key, s, providerId, name, value, "content.set")
        val out = live.write(r) {
            when (s.kind) {
                io.github.excusemi.pulsesquared.providers.core.SlotKind.FACE, io.github.excusemi.pulsesquared.providers.core.SlotKind.CUSTOM_ITEM -> {
                    val key = if (s.kind == io.github.excusemi.pulsesquared.providers.core.SlotKind.FACE) "watch_face" else "custom_slot"
                    val res = changeSettings(watch, mapOf(key to value), Delivery.NextConnection(key = "content.${s.id}"), ctx, viaContent = true).also { sent = it }
                    when (res) {
                        is PluginResult.Ok -> if (res.value == Delivered.NOW) io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done else io.github.excusemi.pulsesquared.catalog.WriteOutcome.Waiting
                        is PluginResult.Failed -> io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(res.message)
                    }
                }
                else -> live.worldCity(hub.context, s.n, value)
            }
        }
        when (out) {
            is io.github.excusemi.pulsesquared.providers.core.ContentResult.Written -> PluginResult.Ok(Delivered.NOW)
            is io.github.excusemi.pulsesquared.providers.core.ContentResult.Waiting -> PluginResult.Ok(Delivered.AT_NEXT_CONNECTION)
            is io.github.excusemi.pulsesquared.providers.core.ContentResult.Skipped -> PluginResult.Failed(FailReason.DECLINED, "${s.id}: ${out.detail}")
            is io.github.excusemi.pulsesquared.providers.core.ContentResult.Failed -> (sent as? PluginResult.Failed) ?: PluginResult.Failed(FailReason.INVALID, out.detail)
        }
    }

    override fun valueCatalog(): List<ValueInfo> = read(emptyList()) { hub.values.catalog().filter { it.use in access.reads } }

    override fun settingCatalog(watch: WatchId): List<SettingInfo> = read(emptyList()) { hub.settingCatalog(watch) }

    override fun measurementCatalog(watch: WatchId): List<MeasurementInfo> =
        read(emptyList()) { hub.measurementCatalog(watch) }

    override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> = call {
        when {
            !AccessGuard.mayRead(access, kind) -> notDeclared(AccessGuard.words(DataUse.of(kind)))
            Duration.between(range.from, range.to).toDays() > MAX_HISTORY_DAYS -> PluginResult.Failed(FailReason.INVALID, "a range over $MAX_HISTORY_DAYS days")
            // Food is the person's, of no watch: any watch id (or none known) reads it.
            kind == DataKind.Food -> PluginResult.Ok(hub.history(watch, kind, range))
            !hub.knowsWatch(watch) -> PluginResult.Failed(FailReason.INVALID, "unknown watch")
            else -> unsupported(watch) ?: PluginResult.Ok(hub.history(watch, kind, range).map { AccessGuard.record(access, it) })
        }
    }

    /** The writer of this host's food entries: `js:<id>` for a user plugin, else `plugin:<id>`; and its name for the log. */
    private val foodOwner: String get() = providerId.toString()
    private val foodName: String get() = user?.name ?: hub.nameOf(id)

    override suspend fun addFood(entry: io.github.excusemi.pulsesquared.plugin.api.FoodEntry, watch: WatchId?): PluginResult<String> = call {
        if (Control.FOOD !in access.controls) notDeclared(AccessGuard.words(Control.FOOD))
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { hub.food.add(foodOwner, foodName, entry, watch) }
    }

    override suspend fun updateFood(id: String, entry: io.github.excusemi.pulsesquared.plugin.api.FoodEntry): PluginResult<Unit> = call {
        if (Control.FOOD !in access.controls) notDeclared(AccessGuard.words(Control.FOOD))
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { hub.food.update(foodOwner, foodName, id, entry) }
    }

    override suspend fun removeFood(id: String): PluginResult<Unit> = call {
        if (Control.FOOD !in access.controls) notDeclared(AccessGuard.words(Control.FOOD))
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { hub.food.remove(foodOwner, foodName, id) }
    }

    override suspend fun workoutRoute(watch: WatchId, start: java.time.Instant, end: java.time.Instant): PluginResult<List<io.github.excusemi.pulsesquared.plugin.api.RoutePosition>> = call {
        when {
            DataUse.ROUTES !in access.reads -> notDeclared(AccessGuard.words(DataUse.ROUTES))
            end.isBefore(start) -> PluginResult.Failed(FailReason.INVALID, "end before start")
            !hub.knowsWatch(watch) -> PluginResult.Failed(FailReason.INVALID, "unknown watch")
            else -> PluginResult.Ok(hub.workoutRoute(watch, start, end))
        }
    }

    override suspend fun events(query: EventQuery): PluginResult<List<EventRecord>> = call { PluginResult.Ok(hub.eventFeed.query(id, query)) }

    override fun subscribe(query: EventQuery?) { if (!revoked) runCatching { hub.eventFeed.subscribe(id, query) } }

    override fun activityLogAllowed(): Boolean = read(false) { DataUse.ACTIVITY_LOG in access.reads && hub.runtimeOrAllowed(id) }

    override suspend fun context(): EventContext =
        if (revoked) EventContext.EMPTY
        else runCatching { ownWatches(hub.eventFeed.context(id)) }.getOrDefault(EventContext.EMPTY)

    override suspend fun contextAt(version: Long): PluginResult<EventContext> = call {
        hub.eventFeed.contextAt(id, version)?.let { PluginResult.Ok(ownWatches(it)) }
            ?: PluginResult.Failed(FailReason.INVALID, "context version $version is not kept (now ${Events.context.value.version})")
    }

    /**
     * A built-in plugin sees only the watches it is on for (its instances), so its own loop over the paired watches
     * never reaches another. The JS runtime sees them all (it runs an instance per watch itself).
     */
    private fun ownWatches(c: EventContext): EventContext {
        if (isRuntime || user != null) return c
        val off = c.watches().filterNot { onFor(id, it) }.toSet()
        if (off.isEmpty()) return c
        return c.copy(entries = c.entries.filter { it.scope != io.github.excusemi.pulsesquared.plugin.api.ContextScope.WATCH || it.watch !in off })
    }

    override fun storage(): PluginStorage = NamespacedStorage(hub.kv, prefix, checked = !PluginNamespaces.isKept(id), log = { hub.log(id, it) })

    override fun storage(watch: WatchId): PluginStorage =
        WatchStorage(hub.kv, hub.watchStore, PluginNamespaces.perWatchPrefixOf(id), watch.key, log = { hub.log(id, it) })

    override fun missingPermissions(): Set<String> = read(emptySet()) { hub.missingPermissions(id).map { it.name }.toSet() }

    override fun requestPermissions() { if (!revoked) runCatching { hub.requestPermissions(id) } }

    override fun declareNeeds(needs: PluginNeeds) { if (!revoked) hub.declareNeeds(id, needs) }

    override fun status(status: PluginStatus) {
        if (revoked) return
        val before = hub.health.of(id).lastError
        val okBefore = hub.health.of(id).okText
        hub.health.reported(id, status)
        // A new error of the plugin is a Recent event; the same error again is not.
        if (status is PluginStatus.Error && status.text.take(120) != before) {
            Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, hub.actorOf(id), mapOf(EventText.MESSAGE to EventField(status.text), EventText.LOG to EventField(logText(status))))
        }
        // A new status line ("Connected, 84 sensors and controls in Home Assistant") is one too, also after an error was cleared.
        if (status is PluginStatus.Ok && status.text.isNotBlank() && (status.text.take(60) != okBefore || before != null)) {
            Events.emit(EventKind.PLUGIN_STATUS_CHANGED, hub.actorOf(id), mapOf(EventText.MESSAGE to EventField(status.text), EventText.LOG to EventField(logText(status))))
        }
    }

    private fun logText(status: PluginStatus): String = status.logText ?: echo.english(status.text)

    /** A read: nothing once revoked, the fallback when the app's call throws. */
    private inline fun <T> read(fallback: T, block: () -> T): T = if (revoked) fallback else try { block() } catch (e: Throwable) {
        hub.failure(id, "app call failed", e); fallback
    }

    /** A suspend call: STOPPED once revoked; its time does not count against the plugin's callback limit. */
    private suspend fun <T> call(block: suspend () -> PluginResult<T>): PluginResult<T> {
        if (revoked) return stopped
        hub.runtime.enterHost(id)
        return try { HostCalls.safely(block) } finally { hub.runtime.exitHost(id) }
    }

    companion object {
        const val MAX_HISTORY_DAYS = 400L
        private val ENGLISH = io.github.excusemi.pulsesquared.plugin.api.PluginLocale(listOf("en"))

        /** A plugin message in the App log's words (never its title). */
        const val SUMMARY = "a notification"
        const val MAX_KEY = 200
        /** The longest a `Delivery.NextConnection` write waits (its own limit). */
        const val MAX_KEEP_MS = 7 * 24 * 3_600_000L

        /** A user plugin's id: lower case letters, digits and `_`. */
        val USER_ID = Regex("[a-z0-9_]{1,40}")

        /**
         * A settings write refused when it runs: heart rate measurement (Heart rate sensor sets it), or inside the
         * night window ([NightGuard]); null when it may go. The night's refusal is final: nothing is kept for after the
         * night ([nightRefusal]).
         */
        fun refusedAtRun(keys: Collection<String>, watch: String? = null): PluginResult.Failed? = when {
            HrSensor.refusesPlugin(keys) -> PluginResult.Failed(FailReason.INVALID, HR_SENSOR)
            // A "When" rule took the setting over while the write waited (the watch's next connection).
            watch != null -> io.github.excusemi.pulsesquared.conditions.WhenRunner.refusal(watch, keys)?.let { PluginResult.Failed(FailReason.INVALID, it) }
                ?: nightRefusal(keys, watch)
            else -> nightRefusal(keys, null)
        }

        /**
         * The night guard's refusal of an automatic write of [keys] to [watch] ([NightGuard.refusalNow]): INVALID with
         * "<keys> not written: <why>", said once per setting and night in the App log; never written later. Null: it may go.
         */
        fun nightRefusal(keys: Collection<String>, watch: String?): PluginResult.Failed? {
            val why = NightGuard.refusalNow(keys, watch) ?: return null
            io.github.excusemi.pulsesquared.catalog.NightRefusals.refused(watch.orEmpty(), keys, why)
            return PluginResult.Failed(FailReason.INVALID, "${keys.filter { it in NightGuard.guarded }.joinToString()} not written, $why")
        }

        const val HR_SENSOR = HrSensor.REFUSED

        /** The asker's reason as kept: trimmed, at most [RequestContext.MAX_REASON] characters, none when blank. */
        fun reasonOf(context: RequestContext): String? = context.reason?.trim()?.take(RequestContext.MAX_REASON)?.takeIf { it.isNotEmpty() }

        /** A received notification's fields: its source line and kind, sent or skipped; never its title or text. */
        fun receivedFields(n: WatchNotification, skipped: String?): Map<String, EventField> = buildMap {
            put(EventText.APP, EventField(n.app))
            put(EventText.TYPE, EventField(n.kind.name))
            put(EventText.ROUTED, EventField(if (skipped == null) EventText.SENT else EventText.SKIPPED))
            skipped?.let { put(EventText.SKIP_REASON, EventField(it)) }
        }
    }
}

/** A host whose writes are refused with [refusal] (a user plugin the plugin may not run); the rest is [base]'s. */
private class DeniedWrites(private val base: PluginHost, private val refusal: PluginResult.Failed) : PluginHost by base {
    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> = refusal
    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> = refusal
    override suspend fun notificationReceived(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> = refusal
    override suspend fun message(source: String, watch: WatchId, message: SourceMessage, context: RequestContext): PluginResult<Delivered> = refusal
    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> = refusal
    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery, context: RequestContext): PluginResult<Delivered> = refusal
    override suspend fun setContent(slot: String, watch: WatchId, value: String): PluginResult<Delivered> = refusal
    // A user plugin's food is its own: never written as the runtime's.
    override suspend fun addFood(entry: io.github.excusemi.pulsesquared.plugin.api.FoodEntry, watch: WatchId?): PluginResult<String> = refusal
    override suspend fun updateFood(id: String, entry: io.github.excusemi.pulsesquared.plugin.api.FoodEntry): PluginResult<Unit> = refusal
    override suspend fun removeFood(id: String): PluginResult<Unit> = refusal
    override fun userPlugin(plugin: UserPlugin): PluginHost = this
    // Never the base's own facts or calendars.
    override fun declareConditions(conditions: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec>) {}
    override fun setCondition(id: String, value: Boolean?, validForMs: Long?): PluginResult<Unit> = refusal
    override fun declareTriggers(triggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec>) {}
    override fun fireTrigger(id: String, watch: WatchId?, fields: Map<String, String>): PluginResult<Unit> = refusal
    override fun publishCalendar(id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): PluginResult<Unit> = refusal
    override fun removeCalendar(id: String) {}
}

/** The one guard of every host call that can fail: an exception becomes a Failed result, cancellation stays one. */
object HostCalls {
    suspend fun <T> safely(block: suspend () -> PluginResult<T>): PluginResult<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        PluginResult.Failed(FailReason.INTERNAL, e.javaClass.simpleName)
    }
}
