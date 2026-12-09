package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.EventRecord

/**
 * The app's events as Home Assistant gets them with "Send app events to Home Assistant": one JSON message each, never
 * retained, on `<base>/<watch>/event/activity` (`<base>/bridge/event/activity` for an event of no watch), so an
 * automation triggers on what happened, who asked (actor) and why (reason). An automation that reacts names the event
 * in its command's `caused_by` ([CommandPayload]).
 */
object EventForward {
    /** Left out: the values are the entities' states already, the locale is not news, a location stays on the phone. */
    val LEFT_OUT: Set<EventKind> = setOf(
        EventKind.WATCH_VALUES_CHANGED, EventKind.WATCH_LAST_SEEN_CHANGED, EventKind.LOCALE_CHANGED, EventKind.UNITS_CHANGED,
        EventKind.TIMEZONE_CHANGED,
    )

    /** What the plugin subscribes to: every other kind, its own requests and results too. */
    fun query(): EventQuery = EventQuery(kinds = EventKind.entries.toSet() - LEFT_OUT, includeOwn = true)

    fun forwarded(e: EventRecord): Boolean = e.kind !in LEFT_OUT

    /** The message of [e]: absent parts are left out, never null. */
    fun payload(e: EventRecord): String {
        val m = linkedMapOf<String, Any?>(
            "id" to e.id, "kind" to e.kind.name, "family" to e.family.name, "role" to e.kind.role.name,
            "actor" to linkedMapOf<String, Any?>("type" to e.actor.type.name, "id" to e.actor.id, "name" to e.actor.name).apply {
                e.actor.version?.let { put("version", it) }
                e.actor.pluginKind?.let { put("plugin_kind", it.name) }
                if (e.actor.via.isNotEmpty()) put("via", e.actor.via)
            },
            "created_at" to e.createdAt,
        )
        e.executedAt?.let { m["executed_at"] = it }
        e.reason?.let { m["reason"] = it }
        e.correlationId?.let { m["correlation_id"] = it }
        e.causedBy?.let { m["caused_by"] = it }
        e.outcome?.let { o -> m["outcome"] = linkedMapOf<String, Any?>("status" to o.status.name).apply { o.code?.let { put("code", it) }; o.why?.let { put("why", it) } } }
        if (e.fields.isNotEmpty()) m["fields"] = e.fields.mapValues { (_, v) -> v.value }
        return Json.write(m)
    }
}
