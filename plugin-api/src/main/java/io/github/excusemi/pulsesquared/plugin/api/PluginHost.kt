package io.github.excusemi.pulsesquared.plugin.api

import android.content.Context

/**
 * What the app offers a plugin. One instance per plugin and activation: storage, log lines and queues are that
 * plugin's own.
 *
 * No call throws: each one that can fail returns a [PluginResult]. The app's state (which watches, connected or not,
 * their values and settings) is the [context] and its events, never a getter; [history] is the one query, from the
 * host's stores. No read touches the watch. Writes to the watch ([notify], [command]) go
 * through the host's single watch queue: one at a time, never during a health or workout transfer, fair between
 * plugins (round robin), each with a time limit. Time a plugin spends waiting in these calls does not count against
 * its own callback limits ([WatchPlugin]).
 *
 * After [WatchPlugin.deactivate] this instance is revoked: suspend calls give `Failed(STOPPED)`, reads give empty
 * results, [declareNeeds] and [status] do nothing; [storage] still works (a plugin's screen may run while it is off).
 *
 * Work that must happen later or survive the app being stopped: ask for [PluginNeeds.wakeEveryMinutes] and handle
 * [WatchEvent.Wake]. A WorkManager job of the plugin's own runs in a process where the plugin may not be started.
 */
interface PluginHost {
    /**
     * The application context (for the plugin's own Android work: network, its resources). Plugins are compiled into
     * the app: the context reaches more than this interface does, and the access declaration is a promise the host
     * checks for what goes through this interface only.
     */
    val context: Context

    /** The app's version name, for example "42.9.30". */
    val appVersion: String

    /** The interface version of the host ([PluginApi.VERSION] of the app). */
    val apiVersion: String

    /** Shows [notification] on [watch] (needs [Control.NOTIFICATIONS]). */
    suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery = Delivery.Now): PluginResult<Delivered>

    /** Runs [command] on [watch]. */
    suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery = Delivery.Now): PluginResult<Delivered>

    /**
     * [notify] with why it is asked ([RequestContext]: a reason shown in Recent, the event it reacts to). Since 0.2.3;
     * an older host has the default (the write without them).
     */
    suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> =
        notify(watch, notification, delivery)

    /** [command] with why it is asked ([RequestContext]). Since 0.2.3; an older host has the default. */
    suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery, context: RequestContext): PluginResult<Delivered> =
        command(watch, command, delivery)

    /**
     * A notification that came to this plugin for [watch] (a message from a home server, not one of the phone's): the
     * host records the fact NOTIFICATION_RECEIVED (actor this plugin; the source line and kind, never the title or
     * text), routes it like the phone's notifications, and asks for it on the watch as WATCH_NOTIFICATION_REQUESTED with
     * `causedBy` that fact and [RequestContext.reason]. The result is that request's, as [notify] gives it. Needs
     * [Control.NOTIFICATIONS]. Since 0.3.4; an older host has the default ([notify], no fact).
     */
    suspend fun notificationReceived(
        watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext = RequestContext(),
    ): PluginResult<Delivered> = notify(watch, notification, delivery, context)

    /**
     * A message of this plugin's notification source [source] for [watch] (needs [Control.NOTIFICATIONS]). It goes
     * through the person's settings of that source (on, the watch shows notifications, skip words, once per
     * [SourceMessage.key], its "When" rule, the watch connected), then to the watch through the host's watch queue
     * and/or to the phone. `Ok(NOW)`: given now; `Ok(AT_NEXT_CONNECTION)`: kept until the rule or the watch lets it, at
     * most until its deadline; `Failed(DECLINED, "<layer>: <detail>")`: the person's settings declined it (off, a skip
     * word, the rule, given before, ...). An unknown [source] goes to the plugin's default source. Since 0.4.18; an
     * older host has the default ([notify] now).
     */
    suspend fun message(source: String, watch: WatchId, message: SourceMessage, context: RequestContext = RequestContext()): PluginResult<Delivered> =
        notify(watch, WatchNotification(message.kind, message.app.orEmpty(), message.title, message.text), Delivery.Now, RequestContext(message.reason ?: context.reason, context.causedBy))

    /**
     * The sources this plugin has now ([SourceSpec]), instead of [WatchPlugin.provides]: the last call wins and is kept
     * while the plugin is off (its sources stay listed, greyed). Since 0.4.18; an older host does nothing.
     */
    fun declareSources(sources: List<SourceSpec>) {}

    /**
     * The plugin skipped a message of [source] itself (its own filter), with why ([reason]: a few words, never a title
     * or text). Shown in the source's recent outcomes and the App log. [watch]: null for every watch. Since 0.4.18.
     */
    fun sourceSkipped(source: String, watch: WatchId?, reason: String) {}

    /** The person's setup of [source] on [watch]; null for an unknown source or from an older host. Since 0.4.18. */
    fun sourceSettings(source: String, watch: WatchId): SourceSettings? = null

    /**
     * The conditions (facts for "When" rules) this plugin has now ([ConditionSpec]), instead of
     * [WatchPlugin.conditions]: the last call wins and is kept while the plugin is off. Ids that are not valid or come
     * twice are left out. Since 0.4.19; an older host does nothing.
     */
    fun declareConditions(conditions: List<ConditionSpec>) {}

    /**
     * Sets this plugin's fact [id] (declared with [WatchPlugin.conditions] or [declareConditions]): true, false, or
     * null for "not known" (a rule then uses its base value, never "no"). [validForMs]: how long it holds (null: the
     * declared [ConditionSpec.validMinutes], else until the next call); at most [ConditionSpec.MAX_VALID_MINUTES]. A
     * change is an App log line and a CONDITION_CHANGED event, and the person's rules are checked again. While the
     * plugin is off its facts are unknown. An undeclared id: `Failed(NOT_DECLARED)`; a bad time: `Failed(INVALID)`.
     * Since 0.4.19; an older host gives NOT_SUPPORTED.
     */
    /**
     * A call for routines of a JS plugin (plugin interface 0.5.0): [name] one of `moments.publish`, `triggers.fire`,
     * `triggers.update`, `triggers.end`, `facts.set`, `options.set`, `routines.uses`; [json] its arguments, checked
     * against the plugin's manifest by the runtime. `Ok` carries the answer as JSON (`routines.uses`: a list of the
     * args of the routines that are on with the trigger), `Failed` why the app refused. An older host gives
     * NOT_SUPPORTED.
     */
    fun routineCall(name: String, json: String): PluginResult<String> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no routines for plugins")

    fun setCondition(id: String, value: Boolean?, validForMs: Long? = null): PluginResult<Unit> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no conditions for plugins")

    /**
     * The triggers this plugin has now ([TriggerSpec]), instead of [WatchPlugin.triggers]: the last call wins and is
     * kept while the plugin is off (a binding on one still names it). Ids that are not valid or come twice are left out.
     * Since 0.4.21; an older host does nothing.
     */
    fun declareTriggers(triggers: List<TriggerSpec>) {}

    /**
     * Fires this plugin's trigger [id] (declared with [WatchPlugin.triggers] or [declareTriggers]): the person's
     * bindings on it run (each checks its own "When" rule) for [watch] (null: the watch connected now). [fields]: values
     * the actions may use as `{name}` placeholders; with declared [TriggerSpec.fields] only those are kept, at most
     * [TriggerSpec.MAX_FIELDS], each cut at [TriggerSpec.VALUE_MAX]. The values are never logged or kept: the App log
     * and the activity log get the trigger and the field names only. Each fire is a TRIGGER_FIRED event and an App log
     * line. An undeclared id: `Failed(NOT_DECLARED)`; a bad field name: `Failed(INVALID)`; while the plugin is off:
     * `Failed(STOPPED)`. Since 0.4.21; an older host gives NOT_SUPPORTED.
     */
    fun fireTrigger(id: String, watch: WatchId? = null, fields: Map<String, String> = emptyMap()): PluginResult<Unit> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no triggers for plugins")

    /**
     * Publishes this plugin's calendar [id] ([CalendarEvent.CALENDAR_ID]) named [name] with all its [events] (each call
     * replaces the ones before). It shows in the app's Manage calendars next to the phone's calendars and the links,
     * marked with the plugin's name, and gets what every shared calendar gets: reminders on the watch and the "In an
     * event of" fact for "When" rules. Kept on the phone; while the plugin is off it is listed but not used. At most
     * [CalendarEvent.MAX_CALENDARS] calendars and [CalendarEvent.MAX_EVENTS] events each; a bad event is
     * `Failed(INVALID)` naming it, and nothing changes. Since 0.4.19; an older host gives NOT_SUPPORTED.
     */
    fun publishCalendar(id: String, name: String, events: List<CalendarEvent>): PluginResult<Unit> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no calendars from plugins")

    /** Removes this plugin's calendar [id] ([publishCalendar]) from the app. Since 0.4.19; an older host does nothing. */
    fun removeCalendar(id: String) {}

    /**
     * Puts [value] in watch slot [slot] ([ContentSlots]: "FACE", "CUSTOM_ITEM", "WORLD_CITY:2") of [watch]. Only the
     * slot's owner writes: the app's own feature unless the person picked this plugin on the slot's page (Watch tab > On
     * the watch); otherwise `Failed(DECLINED, "<slot>: filled by <name>")`. A kind not declared in
     * [WatchPlugin.content]: `Failed(NOT_DECLARED)`; a slot the watch does not have or a bad value: `Failed(INVALID)`.
     * The write goes through the app's watch queue: it waits while the face is pinned or the watch asks not to be
     * changed (`Ok(AT_NEXT_CONNECTION)`). Values: FACE and CUSTOM_ITEM as the settings `watch_face` and `custom_slot`
     * take them, WORLD_CITY a time zone id ("Asia/Tokyo"). Every write, wait and refusal is an App log line. Since
     * 0.4.22; an older host gives NOT_SUPPORTED.
     */
    suspend fun setContent(slot: String, watch: WatchId, value: String): PluginResult<Delivered> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no watch content for plugins")

    /**
     * The route of a workout: the positions the phone recorded for [watch] from [start] to [end] (both included),
     * oldest first; empty when none were recorded. Needs [DataUse.ROUTES] (personal: precise positions; never part of
     * [DataUse.ALL]), else `Failed(NOT_DECLARED)`; a watch the host never saw or [end] before [start]:
     * `Failed(INVALID)`. Since 0.4.24; an older host gives NOT_SUPPORTED: check `PluginApi.atLeast(host.apiVersion,
     * "0.4.24")` first.
     */
    suspend fun workoutRoute(watch: WatchId, start: java.time.Instant, end: java.time.Instant): PluginResult<List<RoutePosition>> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no workout routes for plugins")

    /**
     * Writes a food entry of this plugin (for a user plugin: of that one) and gives its id. App data, not the plugin's:
     * every plugin with [DataUse.FOOD] reads it ([DataKind.Food]), the export and the backup have it, Health Connect gets
     * it when that plugin is on. [watch]: the watch it is about, if any. Needs [Control.FOOD], else NOT_DECLARED; a bad
     * entry ([FoodEntry]) is INVALID. Since 0.4.27; an older host gives NOT_SUPPORTED.
     */
    suspend fun addFood(entry: FoodEntry, watch: WatchId? = null): PluginResult<String> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app keeps no food entries")

    /** Replaces entry [id] of this plugin with [entry]; another plugin's entry or an unknown id is INVALID. Since 0.4.27. */
    suspend fun updateFood(id: String, entry: FoodEntry): PluginResult<Unit> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app keeps no food entries")

    /** Removes entry [id] of this plugin; another plugin's entry or an unknown id is INVALID. Since 0.4.27. */
    suspend fun removeFood(id: String): PluginResult<Unit> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app keeps no food entries")

    /**
     * The activity log that [query] matches and this plugin may see, newest first, at most [EventQuery.limit]
     * ([EventQuery.MAX_LIMIT]). Its own events (with [EventQuery.includeOwn]) need nothing; the rest needs
     * [DataUse.ACTIVITY_LOG] and the person's yes ([activityLogAllowed]), else only its own come. Since 0.2.3; an older
     * host has the default (NOT_SUPPORTED).
     */
    suspend fun events(query: EventQuery): PluginResult<List<EventRecord>> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no activity log for plugins")

    /**
     * Live events ([WatchEvent.Logged]) that [query] matches and this plugin may see; null stops. One subscription per
     * plugin: a new one replaces the last. Right after it, and after the person's yes, the host replays the latest
     * state events the plugin may see (snapshot). Since 0.2.3; an older host does nothing.
     */
    fun subscribe(query: EventQuery?) {}

    /** Whether the person said yes to this plugin reading the activity log (and it declared [DataUse.ACTIVITY_LOG]). Since 0.2.3. */
    fun activityLogAllowed(): Boolean = false

    /**
     * The context this plugin may see now: the latest value of every state (README "Context"). The locale, units and
     * time zone and the plugin's own state need nothing; the rest is what [events] would give it. Since 0.3.3; an
     * older host has the default (empty).
     */
    suspend fun context(): EventContext = EventContext.EMPTY

    /**
     * The context as it was at [version] ([EventRecord.contextVersion] of an event being handled), as this plugin may
     * see it now. The host keeps the last [CONTEXT_HISTORY] versions at least; an older or a future one is
     * Failed(INVALID). Since 0.3.3.
     */
    suspend fun contextAt(version: Long): PluginResult<EventContext> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "this app has no context for plugins")

    /**
     * A host for the person's own plugin [plugin] that this plugin runs (a user script): its [notify] and [command]
     * are events with actor PLUGIN, kind USER and [UserPlugin.id], via this plugin. Everything else is this plugin's
     * own (storage, needs, status). Needs [Control.USER_PLUGINS]; without it the writes give NOT_DECLARED. Revoked with
     * this host. Since 0.2.6; an older host has the default (this host: the writes are this plugin's).
     */
    fun userPlugin(plugin: UserPlugin): PluginHost = this

    /** Every value key the host can read ([WatchValues]) that this plugin declared, with its kind, type and unit, in a stable order. */
    fun valueCatalog(): List<ValueInfo>

    /** The settings [WatchCommand.ChangeSettings] accepts for [watch] (only those its capabilities have), with their allowed values. */
    fun settingCatalog(watch: WatchId): List<SettingInfo>

    /** What [watch]'s family gathers: every measurement with whether it has it, how and when (since 0.1.1; empty from an older host). */
    fun measurementCatalog(watch: WatchId): List<MeasurementInfo> = emptyList()

    /**
     * Stored records of [kind] for [watch] in [range], oldest first. A store that cannot be read, a watch the host never
     * saw or a range over 400 days is a Failed result. The one query of the host's stores: needs the kind's
     * [DataUse] (the health kinds).
     */
    suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>>

    /**
     * This plugin's storage, for all watches. Kept until the person deletes the plugin's data (Settings > Plugins). Not
     * encrypted, and backed up with the app's data.
     */
    fun storage(): PluginStorage

    /** This plugin's storage for [watch]: kept when the watch is paired again ([WatchId]), deleted with the watch. */
    fun storage(watch: WatchId): PluginStorage

    /**
     * The Android permissions of [PluginAccess.androidPermissions] (and the location permission for
     * [DataUse.PHONE_LOCATION]) that were missing at the host's last check; empty when all are. Never blocks: the host
     * checks at start, after a turn-on or an answer and when the app comes to the front. A permission revoked in the
     * system settings shows here only, without a [WatchEvent.PermissionsChanged].
     */
    fun missingPermissions(): Set<String>

    /**
     * Asks the person for [missingPermissions] through the app's screen (the host also does when the plugin is turned
     * on). Call it from the plugin's screen; it returns at once, the answer comes as [WatchEvent.PermissionsChanged].
     * With [WatchPlugin.permissionIntent] the host opens that screen instead.
     */
    fun requestPermissions()

    /** States or changes what the plugin needs ([PluginNeeds]). */
    fun declareNeeds(needs: PluginNeeds)

    /**
     * How the plugin is doing, for its line in Settings > Plugins: [PluginStatus.Ok] shows its text ("Connected", "Not
     * set up"); an [PluginStatus.Error] shows as "Last error: <text>, <time>" until the next [PluginStatus.Ok]. A plugin
     * reports its own failures here (a server that cannot be reached after its retries) instead of throwing or retrying
     * for ever.
     */
    fun status(status: PluginStatus)

    /**
     * The app's language, region, time zone, clock, week and units ([PluginLocale]); needs nothing. Changes come as
     * [WatchEvent.LocaleChanged], [WatchEvent.UnitsChanged] and [WatchEvent.TimeZoneChanged]. Since 0.2.5; an older
     * host has the default (English, UTC, metric).
     */
    fun locale(): PluginLocale = PluginLocale.DEFAULT

    /**
     * [key] from the plugin's [WatchPlugin.strings] in the app's language ([PluginStrings.t]: fallback order,
     * `{name}` placeholders from [args], the plural form for [count]); the key itself when no language has it. Since
     * 0.2.5; an older host gives the key.
     */
    fun t(key: String, args: Map<String, Any?> = emptyMap(), count: Number? = null): String = key

    companion object {
        /** How many context versions the host keeps at least for [contextAt]. */
        const val CONTEXT_HISTORY = 500
    }
}

/**
 * A plugin's stored settings while it may be off ([WatchPlugin.missingSetting]): the same stores [PluginHost.storage]
 * gives. The check only reads them; a plugin whose page fills in its settings while it is off (it has no host then)
 * may keep [storage] for that page and write it: each write checks the required settings again. [watches]: the
 * paired watches. Made by the host. Since 0.4.23.
 */
interface StoredSettings {
    fun storage(): PluginStorage
    fun storage(watch: WatchId): PluginStorage
    val watches: List<WatchId>
}

/**
 * A string store, namespaced by the host. Keys are `[A-Za-z0-9._-]` (no `@`: the per-watch store uses it). Every call
 * is durable on return and may block on a disk write: never call it from the main thread. No call throws; a refused
 * key or a store over its bound (2000 keys, 64 KiB a value) is a log line and nothing written.
 */
interface PluginStorage {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun delete(key: String)

    /** Writes [values] in one disk write: a null value deletes its key. */
    fun putAll(values: Map<String, String?>)

    /** Every key of this store (without the namespace). */
    fun keys(): Set<String>
}

/** When a write to the watch may happen. */
sealed interface Delivery {
    /** Only while the watch is connected now; else Failed with [FailReason.NOT_CONNECTED]. */
    data object Now : Delivery

    /**
     * Now when connected, else at the watch's next connection (a watch that connects by its button). Kept in memory
     * only, for [keepMillis] at most (up to 7 days); a newer entry of the same [key] replaces the older one (null key:
     * never replaced). Lost when the app process ends, when the plugin stops and when the watch is removed:
     * `Ok(AT_NEXT_CONNECTION)` means accepted, not delivered, so a plugin that must deliver resends from its own state
     * on [WatchEvent.Connected].
     */
    data class NextConnection(val keepMillis: Long = 24 * 3_600_000L, val key: String? = null) : Delivery
}

/** How a write was delivered. */
enum class Delivered {
    NOW,

    /** Kept for the next connection ([Delivery.NextConnection]); a later failure is logged by the host. */
    AT_NEXT_CONNECTION,
}

/** The result of a host call that can fail. Nothing crosses the interface as an exception. */
sealed interface PluginResult<out T> {
    data class Ok<T>(val value: T) : PluginResult<T>

    data class Failed(val reason: FailReason, val message: String) : PluginResult<Nothing>

    fun valueOrNull(): T? = (this as? Ok)?.value
}

/** Why a call failed. More reasons may come in a compatible release: write `else ->` in a `when`. */
enum class FailReason {
    NOT_CONNECTED,

    /** The watch (or this app) does not have it: no notifications on this model, an unknown setting, ... */
    NOT_SUPPORTED,

    /** A transfer or other writes held the link for longer than the time limit, or the plugin has too many writes queued. */
    BUSY,

    /** No answer in time: the write may or may not have reached the watch. */
    TIMEOUT,

    /** Checked and refused before anything was written (a bad value, an unknown watch, a range too long). */
    INVALID,

    /** Something failed inside the host (a store that cannot be read, a write that failed). */
    INTERNAL,

    /** The plugin did not declare this data or control ([PluginAccess]). */
    NOT_DECLARED,

    /** The plugin was stopped: this host is revoked ([WatchPlugin.deactivate]). */
    STOPPED,

    /**
     * The person's settings of the source declined the message ([PluginHost.message], also [PluginHost.notify]): the
     * message says which layer and why ("off: the source is off", "rule: asleep"). Since 0.4.18.
     */
    DECLINED,
}

/** What a plugin tells about itself ([PluginHost.status]). */
sealed interface PluginStatus {
    val text: String

    /** [text] in English for the App log (it is in English only); null: the app finds it from the plugin's texts. */
    val logText: String?

    data class Ok @JvmOverloads constructor(override val text: String = "", override val logText: String? = null) : PluginStatus

    data class Error @JvmOverloads constructor(override val text: String, override val logText: String? = null) : PluginStatus
}

/**
 * Logging: a plugin logs with Timber (5.x), tagged with its id (`Timber.tag("home_assistant").i(...)`), like the rest of
 * the app. In this app info and above also reach the App log file under that tag; a host without a file log has Timber
 * only. Never put a token, a webhook id, a URL with a secret or a notification's text in a line: pass such values
 * through [Redact.secret] and [Redact.url].
 */
object Redact {
    /** [value] masked for a log line: the first 2 characters and the length ("ab…(32)"); null or "" gives "". */
    fun secret(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        if (value.length <= 4) return "…(${value.length})"
        return value.take(2) + "…(" + value.length + ")"
    }

    /** [url] without its query, fragment, user info and path, for a log line: "https://ha.example:8123/…". */
    fun url(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val noQuery = url.substringBefore('?').substringBefore('#')
        val scheme = noQuery.substringBefore("://", "")
        val rest = if (scheme.isNotEmpty()) noQuery.substringAfter("://") else noQuery
        // The authority ends at the first '/': a user part ends at its last '@' (a password may hold one).
        val authority = rest.substringBefore('/')
        val host = authority.substringAfterLast('@')
        val path = rest.substringAfter('/', "")
        return (if (scheme.isNotEmpty()) "$scheme://" else "") + host + if (path.isNotEmpty()) "/…" else ""
    }
}
