package io.github.excusemi.pulsesquared.events

import java.io.File
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** What a query or a subscription wants; every part left empty or null matches all. */
data class EventFilter(
    val since: Long? = null,
    val until: Long? = null,
    val families: Set<EventFamily> = emptySet(),
    val kinds: Set<EventKind> = emptySet(),
    val actorTypes: Set<ActorType> = emptySet(),
    val actorIds: Set<String> = emptySet(),
    val pluginKinds: Set<PluginKind> = emptySet(),
    /** A watch's key: its events and those of no watch. */
    val watch: String? = null,
    val limit: Int = Int.MAX_VALUE,
) {
    fun matches(e: Event): Boolean =
        (since == null || e.createdAt >= since) &&
            (until == null || e.createdAt <= until) &&
            (families.isEmpty() || e.family in families) &&
            (kinds.isEmpty() || e.kind in kinds) &&
            (actorTypes.isEmpty() || e.actor.type in actorTypes) &&
            (actorIds.isEmpty() || e.actor.id in actorIds) &&
            (pluginKinds.isEmpty() || e.actor.pluginKind in pluginKinds) &&
            (watch == null || e.watch == null || e.watch == watch)
}

/**
 * The app's one event stream: what the watch reported, what the phone did, and what the app, the user or a plugin
 * asked and how it ended. Each event is redacted ([EventRedaction]), kept in the bounded store ([EventStore], also on
 * disk) and its words written to the App log ([sink]). The Recent list and, later, the plugins read it: the history by
 * [query], live by [live]. Android-free.
 */
object Events {
    /** A reaction to a reaction to ...: deeper than this is dropped (a loop between two reacting plugins). */
    const val MAX_DEPTH = 5

    @Volatile var clock: () -> Long = System::currentTimeMillis
    @Volatile var zone: () -> String = { java.time.ZoneId.systemDefault().id }
    @Volatile var newId: () -> String = { UUID.randomUUID().toString() }

    /** The watch an event without its own belongs to (the connected watch's key, "" none); set by the app. */
    @Volatile var currentWatch: () -> String = { "" }

    /** Where an event's words go: the App log (set by [io.github.excusemi.pulsesquared.log.AppLog]). */
    @Volatile var sink: (Event) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }

    @Volatile private var store = EventStore(null)
    @Volatile private var persist: Executor = Executor { it.run() }
    @Volatile private var contexts = ContextStore(null)

    private val _context = MutableStateFlow(ContextState.EMPTY)

    /** The context now: the latest value of every state ([StateNames]), built from the state events only. */
    val context: StateFlow<ContextState> = _context

    /** The context at [version] (the last [ContextStore.keep] versions); null for an older or a future one. */
    @Synchronized
    fun contextAt(version: Long): ContextState? = contexts.at(version)

    private val _events = MutableStateFlow<List<Event>>(emptyList())

    /** The kept events, newest first. */
    val events: StateFlow<List<Event>> = _events

    /** Live events a slow collector may still have to take ([live]); older ones are dropped for it. */
    const val LIVE_BUFFER = 64

    private val _live = MutableSharedFlow<Event>(extraBufferCapacity = LIVE_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each event as it is emitted. */
    val live: SharedFlow<Event> = _live

    /** Reads the stored events of [file] and keeps every later one there; writes go to [writer] (one thread by default). */
    @Synchronized
    fun install(file: File?, writer: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "events").apply { isDaemon = true } }) {
        store = EventStore(file)
        persist = writer
        // The state events of this run made before it (the kept events are not read yet) come after what was kept.
        val early = _events.value.asReversed().filter { it.kind.isState }
        contexts = ContextStore(file?.let { File(it.parentFile, "context.json") }).also { c -> c.load(); early.forEach { c.apply(it) } }
        _context.value = contexts.current
        // Events of this run made before it are kept too.
        _events.value = store.bound((_events.value + store.load(clock())).distinctBy { it.id }.sortedByDescending { it.createdAt }, clock())
    }

    /** The kept events that pass [filter], newest first. */
    fun query(filter: EventFilter = EventFilter()): List<Event> = _events.value.asSequence().filter(filter::matches).take(filter.limit).toList()

    fun byId(id: String): Event? = _events.value.firstOrNull { it.id == id }

    /** The depth an event caused by [causedBy] would have: 0 for none, one more than its cause's. */
    fun depthFor(causedBy: String?): Int = causedBy?.let { (byId(it)?.depth ?: 0) + 1 } ?: 0

    /** A reaction to [causedBy] would be deeper than [MAX_DEPTH]: refused (a loop between reacting plugins). */
    fun tooDeep(causedBy: String?): Boolean = depthFor(causedBy) > MAX_DEPTH

    /**
     * Makes, keeps and sends one event; null when its [causedBy] chain is deeper than [MAX_DEPTH] (then it is only
     * logged). [watch] defaults to the connected one; "" means none.
     */
    fun emit(
        kind: EventKind,
        actor: Actor,
        fields: Map<String, EventField> = emptyMap(),
        watch: String? = currentWatchOrNull(),
        outcome: Outcome? = null,
        reason: String? = null,
        correlationId: String? = null,
        causedBy: String? = null,
        queuedAt: Long? = null,
        startedAt: Long? = null,
        executedAt: Long? = null,
        receivedAt: Long? = null,
        watchTime: Long? = null,
        id: String = newId(),
        /** When it happened, when that was before now (a disconnect judged late); now by default. */
        at: Long? = null,
    ): Event? {
        val depth = depthFor(causedBy)
        if (depth > MAX_DEPTH) {
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "${kind.name} dropped: a chain of more than $MAX_DEPTH reactions")
            return null
        }
        val now = at ?: clock()
        val made = EventRedaction.event(
            Event(
                id = id, kind = kind, actor = actor, createdAt = now, zone = zone(), watch = watch?.takeIf { it.isNotEmpty() },
                correlationId = correlationId, causedBy = causedBy, depth = depth, outcome = outcome, reason = reason?.takeIf { it.isNotBlank() },
                fields = fields, queuedAt = queuedAt, startedAt = startedAt, executedAt = executedAt,
                receivedAt = receivedAt ?: if (kind.family == EventFamily.WATCH) now else null, watchTime = watchTime,
            ),
        )
        val e = add(made)
        runCatching { sink(e) }
        _live.tryEmit(e)
        return e
    }

    /** A request: its own id is the correlation id its results carry. */
    fun request(
        kind: EventKind, actor: Actor, fields: Map<String, EventField> = emptyMap(), watch: String? = currentWatchOrNull(),
        reason: String? = null, causedBy: String? = null, queuedAt: Long? = null,
    ): Event? {
        require(kind.role == EventRole.REQUEST) { "${kind.name} is not a request" }
        val id = newId()
        return emit(kind, actor, fields, watch, reason = reason, correlationId = id, causedBy = causedBy, queuedAt = queuedAt, id = id)
    }

    /** The result of [request]: DONE when [outcome] is not a failure, else FAILED; same actor, watch and reason. */
    fun result(
        request: Event, outcome: Outcome, fields: Map<String, EventField> = emptyMap(),
        queuedAt: Long? = request.queuedAt, startedAt: Long? = null, executedAt: Long? = null,
    ): Event? {
        val kind = (if (outcome.status == OutcomeStatus.FAILED) request.kind.failed else request.kind.done)
            ?: error("${request.kind.name} has no result kinds")
        return emit(
            kind, request.actor, fields, request.watch ?: "", outcome, request.reason, request.correlationId ?: request.id,
            request.causedBy, queuedAt, startedAt, executedAt,
        )
    }

    /** Keeps [made] with the context version it was made at; a state event moves the context first. */
    @Synchronized
    private fun add(made: Event): Event {
        val e = made.copy(contextVersion = contexts.apply(made))
        if (e.kind.isState) {
            _context.value = contexts.current
            saveContext()
        }
        val all = store.bound(listOf(e) + _events.value, clock())
        _events.value = all
        val s = store
        persist.execute { s.save(all) }
        return e
    }

    private val contextSavePending = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Writes the context on the writer thread; several changes before it runs make one write. */
    private fun saveContext() {
        if (!contextSavePending.compareAndSet(false, true)) return
        persist.execute {
            contextSavePending.set(false)
            val (c, text) = synchronized(this) { contexts to contexts.snapshotText() }
            c.save(text)
        }
    }

    /** Forgets every event and the context (tests; the stored files too). */
    @Synchronized
    fun clear() {
        _events.value = emptyList()
        contexts.clear()
        _context.value = contexts.current
        val s = store
        persist.execute { s.save(emptyList()) }
        saveContext()
    }

    private fun currentWatchOrNull(): String? = runCatching { currentWatch() }.getOrDefault("").takeIf { it.isNotEmpty() }
}
