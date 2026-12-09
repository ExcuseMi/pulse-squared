package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.StateEntry
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.plugin.api.ContextEntry
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventOutcome
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.EventValue
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables

/** Who reads: what the plugin declared and whether the person said yes to it reading the activity log. */
data class LogReader(val pluginId: String, val access: PluginAccess, val allowed: Boolean)

/**
 * What a plugin may read of the activity log ([io.github.excusemi.pulsesquared.events.Events]) and how it gets it. Its
 * own events: always (when it asks for them). Those of others, the app, the watch and the phone: only with
 * [DataUse.ACTIVITY_LOG] declared and the person's yes; then a field that is a watch value or setting of a kind it did
 * not declare is left out, and so is an event that had fields and keeps none (a step count without [DataUse.STEPS]).
 * Last seen needs [DataUse.PHONE_LOCATION] too, and each phone source its kind ([io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.NEEDS]).
 * The locale kinds and what a watch is and whether it is connected ([FOR_ALL]) need nothing; a watch's values and
 * settings ([BY_KIND]) need only their kind of data, as the app's getters served them. The context ([context]) follows
 * the same rules per entry. Android-free.
 */
object PluginActivityLog {
    /** Kinds that need a kind of data of their own besides the activity log. */
    private val NEEDS = mapOf(
        EventKind.WATCH_LAST_SEEN_CHANGED to DataUse.PHONE_LOCATION, EventKind.WATCH_WORKOUT_RECEIVED to DataUse.WORKOUTS,
    ) + io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.NEEDS

    /** Fields of the app's own events that hold health data (a health read's steps and night). */
    private val FIELD_USES = mapOf(
        EventText.STEPS_TODAY to DataUse.STEPS, EventText.STEPS_ADDED to DataUse.STEPS,
        EventText.NIGHT_DATE to DataUse.SLEEP, EventText.NIGHT_MINUTES to DataUse.SLEEP, EventText.NIGHT_SCORE to DataUse.SLEEP,
    ) + io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.FIELD_USES

    fun isOwn(e: Event, pluginId: String): Boolean = e.actor.type == ActorType.PLUGIN && e.actor.id == pluginId

    fun mayReadOthers(r: LogReader): Boolean = r.allowed && DataUse.ACTIVITY_LOG in r.access.reads

    /** [e] as [r] may see it, or null when it may not see it at all. */
    fun visible(e: Event, r: LogReader, uses: ValueUses): Event? {
        if (isOwn(e, r.pluginId) || e.kind in FOR_ALL) return e
        val others = mayReadOthers(r)
        if (!others && e.kind !in BY_KIND) return null
        NEEDS[e.kind]?.let { if (it !in r.access.reads) return null }
        // Without the yes a value or setting of no stated kind is not served; how the event came about stays.
        val fields = e.fields.filterKeys { k -> useOf(k, uses)?.let { it in r.access.reads } ?: (others || k in StateNames.META) }
        // An event that had state and keeps only how it came about ([StateNames.META]) says nothing to this reader.
        if (e.fields.keys.any { it !in StateNames.META } && fields.keys.all { it in StateNames.META }) return null
        return if (fields.size == e.fields.size) e else e.copy(fields = fields)
    }

    /** The kind of data of a field: a value key's, or a setting key's; null for a field that is neither (a reason, a count). */
    private fun useOf(key: String, uses: ValueUses): DataUse? = FIELD_USES[key] ?: uses(key) ?: uses(WatchSettingVariables.valueKey(key))

    fun filterOf(q: EventQuery): EventFilter = EventFilter(
        since = q.since, until = q.until, families = q.families, kinds = q.kinds, actorTypes = q.actorTypes,
        actorIds = q.actorIds, pluginKinds = q.pluginKinds, watch = q.watch?.key,
    )

    /** Does [e] pass [q] for [r] (its own events only with [EventQuery.includeOwn])? Visibility is [visible]'s. */
    fun matches(e: Event, q: EventQuery, r: LogReader): Boolean =
        filterOf(q).matches(e) && (q.includeOwn || !isOwn(e, r.pluginId))

    /** What [q] gives [r] of [all] (newest first): newest first, at most its limit. */
    fun query(all: List<Event>, q: EventQuery, r: LogReader, uses: ValueUses): List<EventRecord> {
        val limit = q.limit.coerceIn(0, EventQuery.MAX_LIMIT)
        return all.asSequence().filter { matches(it, q, r) }.mapNotNull { visible(it, r, uses) }.take(limit).map(::record).toList()
    }

    /**
     * Kinds any plugin sees in the context and the log, with nothing declared: the locale is not personal, and which
     * watch it is and whether it is connected is what every plugin needs to work at all.
     */
    val FOR_ALL: Set<EventKind> = setOf(
        EventKind.LOCALE_CHANGED, EventKind.UNITS_CHANGED, EventKind.TIMEZONE_CHANGED,
        EventKind.WATCH_INFO_CHANGED, EventKind.WATCH_MODEL_CHANGED, EventKind.WATCH_CONNECTION_CHANGED,
    )

    /** A watch's state that needs only the kind of data of each field, without the activity log's yes. */
    val BY_KIND: Set<EventKind> = setOf(EventKind.WATCH_VALUES_CHANGED, EventKind.WATCH_SETTING_CHANGED)

    /**
     * Whether [r] may see [entry] of the context: [FOR_ALL] and the plugin's own state always, a value or setting by
     * its kind of data ([BY_KIND]); the rest as the event that set it ([visible]): the activity log's yes, the kind's
     * own need and the field's kind of data.
     */
    fun visible(entry: StateEntry, r: LogReader, uses: ValueUses): Boolean {
        if (entry.kind in FOR_ALL) return true
        if (entry.actorType == ActorType.PLUGIN && entry.actorId == r.pluginId) return true
        val others = mayReadOthers(r)
        if (entry.kind in BY_KIND) {
            val key = if (entry.kind == EventKind.WATCH_SETTING_CHANGED) entry.name.removePrefix(io.github.excusemi.pulsesquared.plugin.api.ContextNames.SETTING_PREFIX) else entry.name
            return useOf(key, uses)?.let { it in r.access.reads } ?: others
        }
        if (!others) return false
        NEEDS[entry.kind]?.let { if (it !in r.access.reads) return false }
        // A field of another state with a kind of its own (a sleep's heart rate): its last name part.
        val field = entry.name.substringAfterLast('.').takeIf { it in FIELD_USES } ?: return true
        return useOf(field, uses)?.let { it in r.access.reads } ?: true
    }

    /** [state] as [r] may see it ([visible]), in the interface's words. */
    fun context(state: ContextState, r: LogReader, uses: ValueUses): EventContext =
        EventContext(state.version, state.entries.values.filter { visible(it, r, uses) }.map(::entry))

    fun entry(e: StateEntry): ContextEntry = ContextEntry(
        e.scope, e.watch?.let(::WatchId), e.name, EventValue(e.field.value, e.field.text, e.field.unit), e.kind, e.eventId, e.version, e.at,
    )

    /** One state: its kind's state (a pair shares one), watch and actor, and for values, settings and areas which ones. */
    fun stateKey(e: Event): String {
        val which = when (e.kind) {
            EventKind.WATCH_SETTING_CHANGED, EventKind.WATCH_VALUES_CHANGED -> e.fields.keys.sorted().joinToString(",")
            EventKind.AREA_ENTERED, EventKind.AREA_LEFT -> e.fields[io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.AREA]?.value?.toString().orEmpty()
            else -> ""
        }
        return listOf(e.kind.state ?: e.kind.name, e.watch.orEmpty(), e.actor.id, which).joinToString("|")
    }

    /** [e] as the plugin interface gives it, with the words the app shows. */
    fun record(e: Event): EventRecord = EventRecord(
        id = e.id, kind = e.kind,
        actor = EventActor(e.actor.type, e.actor.id, e.actor.name, e.actor.version, e.actor.pluginKind, e.actor.via),
        createdAt = e.createdAt, zone = e.zone, watch = e.watch?.let(::WatchId), correlationId = e.correlationId,
        causedBy = e.causedBy, depth = e.depth, outcome = e.outcome?.let { EventOutcome(it.status, it.code, it.why) },
        reason = e.reason, fields = e.fields.mapValues { (_, f) -> EventValue(f.value, f.text, f.unit) },
        queuedAt = e.queuedAt, startedAt = e.startedAt, executedAt = e.executedAt, receivedAt = e.receivedAt,
        watchTime = e.watchTime, text = runCatching { EventText.logWords(e)?.let { RecentWords.fit(it, EventText.MAX_TEXT) } ?: EventText.line(e) }.getOrNull(), contextVersion = e.contextVersion,
    )
}
