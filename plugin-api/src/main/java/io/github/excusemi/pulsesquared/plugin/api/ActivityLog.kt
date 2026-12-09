package io.github.excusemi.pulsesquared.plugin.api

// The activity log: the app's one event stream (what the watch reported, what the phone did, what the app, the person
// in the app or a plugin asked and how it ended). A plugin reads it by PluginHost.events and live by
// PluginHost.subscribe (WatchEvent.Logged). Its own events need nothing; those of others, the app and the watch need
// DataUse.ACTIVITY_LOG declared and the person's yes on the plugin's page. Since 0.2.3.

/**
 * Who an event is about: the watch itself did or reported it (WATCH), the phone did (PHONE), or the app, the person in
 * the app or a plugin asked for it or did it (APP).
 */
enum class EventFamily { WATCH, PHONE, APP }

/**
 * What an event is, from the last word of its name: a FACT happened (`_RECEIVED`, `_CHANGED`, `_PRESSED`,
 * `_STARTED` / `_STOPPED`, `_ENTERED` / `_LEFT`; no executor), a REQUEST asks for an action (`_REQUESTED`; exactly one executor), a RESULT says how a request ended
 * (`_DONE`, `_FAILED`; the request's correlation id).
 */
enum class EventRole(val suffixes: List<String>) {
    FACT(listOf("_RECEIVED", "_CHANGED", "_PRESSED", "_STARTED", "_STOPPED", "_ENTERED", "_LEFT", "_ENDED", "_CONFIRMED", "_MISSED", "_FIRED")),
    REQUEST(listOf("_REQUESTED")),
    RESULT(listOf("_DONE", "_FAILED")),
}

/**
 * Every event kind, its family and role, and for a request who carries it out. Names are past tense and end in their
 * role's word ([EventRole.suffixes]); a request `X_REQUESTED` ends in `X_DONE` or `X_FAILED`. A kind is never renamed,
 * only added: write `else ->` in a `when`. The README lists each kind's fields.
 */
enum class EventKind(val family: EventFamily, val role: EventRole, val executor: ActorType? = null) {
    // The watch did or reported it: `actor` is the watch, no reason.
    WATCH_CONNECTION_CHANGED(EventFamily.WATCH, EventRole.FACT),
    WATCH_VALUES_CHANGED(EventFamily.WATCH, EventRole.FACT),
    /**
     * A setting's value now, one event per setting: `change` says how (WATCH: changed on the watch itself; FIRST: seen
     * the first time; WRITE: the result of a write, `causedBy` its request where known). Since 0.3.3 for every
     * catalogue setting, also after the app's own writes.
     */
    WATCH_SETTING_CHANGED(EventFamily.WATCH, EventRole.FACT),
    WATCH_BUTTON_PRESSED(EventFamily.WATCH, EventRole.FACT),
    WATCH_WORKOUT_RECEIVED(EventFamily.WATCH, EventRole.FACT),
    /** Where the phone was when a watch's link dropped (`lat`, `lon`, `accuracy_m`, `place` with the location permission). */
    WATCH_LAST_SEEN_CHANGED(EventFamily.WATCH, EventRole.FACT),
    /**
     * What a watch is: `paired`, `name`, `capabilities` (comma separated [Capability] names), `model` (as
     * [PairedWatch.model], since 0.3.5). For every plugin, nothing to declare (since 0.3.5). Since 0.3.3.
     */
    WATCH_INFO_CHANGED(EventFamily.WATCH, EventRole.FACT),

    // The phone did or saw it: `actor` is the phone. Each source is off until the person turns it on (since 0.2.4).
    PHONE_NOTIFICATION_RECEIVED(EventFamily.PHONE, EventRole.FACT),
    /** In a car: Android Auto connected, or the phone's activity recognition says in a vehicle. Stops 2 min after both end. */
    DRIVING_STARTED(EventFamily.PHONE, EventRole.FACT),
    DRIVING_STOPPED(EventFamily.PHONE, EventRole.FACT),
    /** What the phone's activity recognition says the person does: `activity` (STILL, WALKING, RUNNING, ON_BICYCLE, IN_VEHICLE). */
    PHONE_ACTIVITY_CHANGED(EventFamily.PHONE, EventRole.FACT),
    /**
     * Asleep, from the phone's Sleep API with the watch's heart rate when it is recent: `confidence` (%), `basis`
     * (PHONE, PHONE_AND_HEART_RATE, SLEEP_SEGMENT), `heart_rate` (bpm, needs HEART_RATE); a stop from the night's segment
     * has `asleep_from`, `asleep_until` (epoch ms) and `minutes`. Since 0.3.1.
     */
    SLEEP_STARTED(EventFamily.PHONE, EventRole.FACT),
    SLEEP_STOPPED(EventFamily.PHONE, EventRole.FACT),
    /** The phone came into or left the home area the person set: `at_home`. No coordinates. */
    HOME_ENTERED(EventFamily.PHONE, EventRole.FACT),
    HOME_LEFT(EventFamily.PHONE, EventRole.FACT),
    /** The phone came into or left one of the person's areas: `area` (its name), `inside`. No coordinates. */
    AREA_ENTERED(EventFamily.PHONE, EventRole.FACT),
    AREA_LEFT(EventFamily.PHONE, EventRole.FACT),
    /** Do Not Disturb: `dnd` (on or off), `mode` (ALL, PRIORITY, ALARMS, NONE). */
    DND_CHANGED(EventFamily.PHONE, EventRole.FACT),
    /**
     * Holiday mode (the person's own switch, with an end date or until turned off): `until` (the last day, "YYYY-MM-DD";
     * absent: until turned off). Its state is the context's `holiday` (yes/no) and `holiday.until`. Since 0.4.16.
     */
    HOLIDAY_STARTED(EventFamily.PHONE, EventRole.FACT),
    HOLIDAY_ENDED(EventFamily.PHONE, EventRole.FACT),
    /** `charging` (yes or no), `plug` (AC, USB, WIRELESS, DOCK; absent when not charging). */
    CHARGING_CHANGED(EventFamily.PHONE, EventRole.FACT),
    /** The phone's battery passed a 10 % step: `level` (percent). */
    PHONE_BATTERY_CHANGED(EventFamily.PHONE, EventRole.FACT),

    // The app, the person or a plugin asked or did it; the app carries out every watch action.
    WATCH_READ_REQUESTED(EventFamily.APP, EventRole.REQUEST, ActorType.APP),
    WATCH_READ_DONE(EventFamily.APP, EventRole.RESULT),
    WATCH_READ_FAILED(EventFamily.APP, EventRole.RESULT),
    WATCH_HEALTH_READ_REQUESTED(EventFamily.APP, EventRole.REQUEST, ActorType.APP),
    WATCH_HEALTH_READ_DONE(EventFamily.APP, EventRole.RESULT),
    WATCH_HEALTH_READ_FAILED(EventFamily.APP, EventRole.RESULT),
    WATCH_SETTING_CHANGE_REQUESTED(EventFamily.APP, EventRole.REQUEST, ActorType.APP),
    WATCH_SETTING_CHANGE_DONE(EventFamily.APP, EventRole.RESULT),
    WATCH_SETTING_CHANGE_FAILED(EventFamily.APP, EventRole.RESULT),
    WATCH_NOTIFICATION_REQUESTED(EventFamily.APP, EventRole.REQUEST, ActorType.APP),
    WATCH_NOTIFICATION_DONE(EventFamily.APP, EventRole.RESULT),
    WATCH_NOTIFICATION_FAILED(EventFamily.APP, EventRole.RESULT),
    WATCH_COMMAND_REQUESTED(EventFamily.APP, EventRole.REQUEST, ActorType.APP),
    WATCH_COMMAND_DONE(EventFamily.APP, EventRole.RESULT),
    WATCH_COMMAND_FAILED(EventFamily.APP, EventRole.RESULT),
    PLUGIN_ERROR_RECEIVED(EventFamily.APP, EventRole.FACT),
    /** A plugin's status line changed (connected, paused for a missing app, started again): `message`. */
    PLUGIN_STATUS_CHANGED(EventFamily.APP, EventRole.FACT),
    APP_ERROR_RECEIVED(EventFamily.APP, EventRole.FACT),
    /** A plugin was turned on or off: `state` (ON, OFF, PAUSED, FAILED, INCOMPATIBLE), `why` where there is one. Since 0.3.3. */
    PLUGIN_STATE_CHANGED(EventFamily.APP, EventRole.FACT),
    /** The tide port the app put on a watch: `port` (its name), `auto` (picked as the nearest). Since 0.3.3. */
    TIDE_PORT_CHANGED(EventFamily.APP, EventRole.FACT),
    /** The person's languages, region, first day of the week (README "Context"). No permission needed. Since 0.3.3. */
    LOCALE_CHANGED(EventFamily.APP, EventRole.FACT),
    /** The clock (12/24 h), measurement system, temperature unit and the app's unit choices. No permission needed. Since 0.3.3. */
    UNITS_CHANGED(EventFamily.APP, EventRole.FACT),
    /** The phone's time zone: `time_zone` (IANA). No permission needed. Since 0.3.3. */
    TIMEZONE_CHANGED(EventFamily.APP, EventRole.FACT),
    /**
     * The person picked the exact model of a watch (the watch reports only its family): `model` (the code, or the
     * family's name for "not listed"), `variant` (the code; absent for "not listed"). Actor USER. Since 0.3.2.
     */
    WATCH_MODEL_CHANGED(EventFamily.APP, EventRole.FACT),
    /**
     * A plugin received a notification for a watch (Home Assistant's notify): `app` (the source line), `type` (MESSAGE,
     * CALENDAR, EMAIL, CALL, GENERIC), `routed` (sent / skipped), `skipReason`; never the title or text. Actor the
     * plugin. A sent one is followed by WATCH_NOTIFICATION_REQUESTED with `causedBy` this event. Since 0.3.4.
     */
    NOTIFICATION_RECEIVED(EventFamily.APP, EventRole.FACT),
    /**
     * A provider fact a "When" rule can use changed its value (the weather's "rain within 30 min", a calendar's "in an
     * event"): `key` (`<provider>/<condition>`), `value` (yes, no or unknown: stale or not known). Actor the app.
     */
    CONDITION_CHANGED(EventFamily.APP, EventRole.FACT),
    /**
     * The person stopped the wake-up alarm (on the watch or the phone, by the proof or a sign of being up): `alarm`
     * (the planned time, HH:mm), `how` (STOP, SIGN, PROOF, TURN_OFF). Actor the app. Since 0.4.20.
     */
    WAKEUP_ALARM_STOPPED(EventFamily.APP, EventRole.FACT),
    /** The wake-up's awake check: the person answered "I'm awake": `alarm` (HH:mm). Actor the app. Since 0.4.20. */
    AWAKE_CHECK_CONFIRMED(EventFamily.APP, EventRole.FACT),
    /** The wake-up's awake check got no answer and the alarm starts again: `alarm` (HH:mm). Actor the app. Since 0.4.20. */
    AWAKE_CHECK_MISSED(EventFamily.APP, EventRole.FACT),
    /**
     * A provider's trigger fired: `trigger` (`<provider>/<trigger>`) and `fields` (the names of the values it carried,
     * comma separated; never the values); the person's bindings on it run. Plugin triggers since 0.4.21
     * ([PluginHost.fireTrigger]), and the app's own (a calendar event starts or ends). Since 0.4.20.
     */
    TRIGGER_FIRED(EventFamily.APP, EventRole.FACT),
    ;

    /** A request's result kinds; null for others. */
    val done: EventKind? get() = resultOf("_DONE")
    val failed: EventKind? get() = resultOf("_FAILED")

    /**
     * The state this fact says how things are now, or null: a `_CHANGED` kind is its own state, a pair (`_STARTED` /
     * `_STOPPED`, `_ENTERED` / `_LEFT`) shares one (DRIVING_STARTED and DRIVING_STOPPED: "DRIVING"). The latest event
     * of each state is replayed as a snapshot ([WatchEvent.Logged.snapshot]). Since 0.2.4.
     */
    val state: String? get() = when {
        role != EventRole.FACT -> null
        name.endsWith("_CHANGED") -> name
        else -> PAIRED.firstOrNull { name.endsWith(it) }?.let { name.removeSuffix(it) }
    }

    /** A state the latest event of which says how things are now ([state]). */
    val isState: Boolean get() = state != null

    private companion object {
        val PAIRED = listOf("_STARTED", "_STOPPED", "_ENTERED", "_LEFT", "_ENDED")
    }

    private fun resultOf(suffix: String): EventKind? =
        if (role != EventRole.REQUEST) null else entries.firstOrNull { it.name == name.removeSuffix("_REQUESTED") + suffix }
}

/** Who did or asked: a typed actor, never a free string. */
enum class ActorType { WATCH, PHONE, USER, APP, PLUGIN }

/** A plugin built into the app (OFFICIAL), or a user's own (a script). */
enum class PluginKind { OFFICIAL, USER }

/**
 * Who did or asked. [id]: the watch's key, a plugin's stable id ([WatchPlugin.id], never its name), "app", "user" or
 * "phone". [name] is for display. [version] a plugin's. [via]: how the request came, outermost last (a plugin's MQTT
 * command); empty when direct.
 */
data class EventActor(
    val type: ActorType,
    val id: String,
    val name: String,
    val version: String? = null,
    val pluginKind: PluginKind? = null,
    val via: List<String> = emptyList(),
)

enum class OutcomeStatus { OK, FAILED, SKIPPED }

/** How a request ended: [code] a stable reason code (a [FailReason] name), [why] the reason in words. */
data class EventOutcome(val status: OutcomeStatus, val code: String? = null, val why: String? = null)

/** A typed value: a whole number (Long), a decimal (Double), a text or a yes/no; [text] how it reads, [unit] where it has one. */
data class EventValue(val value: Any, val text: String? = null, val unit: String? = null)

/**
 * One event of the activity log, made by the host (a plugin never constructs one outside its tests). Times are epoch
 * millis; a time that does not apply is null, never 0: [createdAt] when it was made (a request: when it was asked),
 * [queuedAt] / [startedAt] / [executedAt] for a request in the app's write queue, [receivedAt] and the watch's own
 * [watchTime] for a watch event. A request and its results share [correlationId]; a reaction names the event it reacts
 * to in [causedBy] ([depth] counts that chain). [reason] is the asker's free text. [text] the words the app shows
 * (null: no Recent row). Secrets are redacted when the event is written.
 */
data class EventRecord(
    val id: String,
    val kind: EventKind,
    val actor: EventActor,
    val createdAt: Long,
    val zone: String,
    val watch: WatchId?,
    val correlationId: String?,
    val causedBy: String?,
    val depth: Int,
    val outcome: EventOutcome?,
    val reason: String?,
    val fields: Map<String, EventValue>,
    val queuedAt: Long?,
    val startedAt: Long?,
    val executedAt: Long?,
    val receivedAt: Long?,
    val watchTime: Long?,
    val text: String?,
    /** The context version ([EventContext.version]) this event was made at: a state event's own (since 0.3.3). */
    val contextVersion: Long = 0,
) {
    val family: EventFamily get() = kind.family
}

/**
 * What [PluginHost.events] and [PluginHost.subscribe] want; every part left empty or null matches all. [since] and
 * [until] are epoch millis of [EventRecord.createdAt], both included. [watch]: that watch's events and those of no
 * watch. [limit] at most [MAX_LIMIT], newest first. [includeOwn]: also this plugin's own events (left out unless asked).
 * Gets no new constructor parameter in a compatible release (README).
 */
data class EventQuery(
    val since: Long? = null,
    val until: Long? = null,
    val families: Set<EventFamily> = emptySet(),
    val kinds: Set<EventKind> = emptySet(),
    val actorTypes: Set<ActorType> = emptySet(),
    val actorIds: Set<String> = emptySet(),
    val pluginKinds: Set<PluginKind> = emptySet(),
    val watch: WatchId? = null,
    val limit: Int = 100,
    val includeOwn: Boolean = false,
) {
    companion object {
        const val MAX_LIMIT = 1000
    }
}

/**
 * Why a plugin asks for a write ([PluginHost.notify], [PluginHost.command]): [reason] its free text, shown in Recent
 * below the line ("User went outside"; redacted like every text, at most [MAX_REASON] characters kept); [causedBy] the
 * [EventRecord.id] it reacts to (a chain deeper than 5 is refused). Gets no new constructor parameter in a compatible
 * release.
 */
data class RequestContext(val reason: String? = null, val causedBy: String? = null) {
    companion object {
        const val MAX_REASON = 200
    }
}
