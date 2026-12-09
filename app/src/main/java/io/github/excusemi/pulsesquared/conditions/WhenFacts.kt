package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge

/**
 * The facts that may change a "When" rule's value, in one place: every rule runner (the watch settings, the calendars,
 * the notification sources) follows [changes]. The phone's facts come at once; the providers' facts
 * (CONDITION_CHANGED, from the FactStore) are debounced: a weather update that changes ten facts is one recheck.
 */
object WhenFacts {
    /** The phone's facts. */
    val KINDS: Set<EventKind> = setOf(
        EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DND_CHANGED,
        EventKind.HOME_ENTERED, EventKind.HOME_LEFT, EventKind.AREA_ENTERED, EventKind.AREA_LEFT, EventKind.HOLIDAY_STARTED, EventKind.HOLIDAY_ENDED,
    )

    /** A burst of provider facts within this is one change. */
    const val DEBOUNCE_MS = 2_000L

    fun isFact(kind: EventKind) = kind in KINDS || kind == EventKind.CONDITION_CHANGED

    /** Each change of a fact: a phone fact as it happens, the last of a burst of provider facts. */
    val changes: Flow<Event> get() = changesOf(Events.live)

    @OptIn(FlowPreview::class)
    fun changesOf(live: Flow<Event>, debounceMs: Long = DEBOUNCE_MS): Flow<Event> = merge(
        live.filter { it.kind in KINDS },
        live.filter { it.kind == EventKind.CONDITION_CHANGED }.debounce(debounceMs),
    )
}
