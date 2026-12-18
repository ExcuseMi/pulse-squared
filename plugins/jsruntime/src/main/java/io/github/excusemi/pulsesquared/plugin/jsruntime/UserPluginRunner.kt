package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import java.time.LocalDate

/** An action a handler asked for: [permission] it needs, [refused] why the host said no (null: allowed). */
data class PlannedAction(
    val name: String,
    val permission: String,
    val title: String? = null,
    val message: String? = null,
    val settingId: String? = null,
    val value: Any? = null,
    val reason: String? = null,
    val refused: String? = null,
) {
    fun describe(): String = when (name) {
        JsApi.PHONE_NOTIFY -> "phone notify \"$title\": \"$message\""
        else -> "set $settingId to $value"
    } + (reason?.let { " (reason: $it)" } ?: "") + (refused?.let { ", refused: $it" } ?: "")
}

/** A request the code made in a call ([JsBridge.request]), checked; the runtime serves it and [UserPluginRunner.resume]s. */
data class HostRequest(val ticket: String, val what: Any) {
    /** The service it is of (`fetch`, `history`): each has its own limits. */
    val name: String get() = when (what) {
        is FetchRequest -> JsFetch.NAME
        is HistoryRequest -> JsHistory.NAME
        is CalendarRequest -> JsCalendar.NAME
        is NearbyRequest -> JsBluetooth.NEARBY
        is WorkoutFileRequest -> JsWorkoutFile.NAME
        is SignInRequest -> JsSignIn.NAME
        is FoodRequest -> JsFood.NAME
        else -> "request"
    }

    fun describe(): String = when (what) {
        is FetchRequest -> "fetch " + what.describe()
        is HistoryRequest -> what.describe()
        is CalendarRequest -> what.describe()
        is NearbyRequest -> what.describe()
        is WorkoutFileRequest -> what.describe()
        is SignInRequest -> what.describe()
        is FoodRequest -> what.describe()
        else -> what.toString()
    }
}

/** What one call did: its actions (refused ones included), its requests to serve, log lines and error. */
data class RunOutcome(
    val handlers: Int, val actions: List<PlannedAction>, val logs: List<String>, val error: JsError?, val requests: List<HostRequest> = emptyList(),
    /** Lines for the run record from the services (`mqtt` publishes: topic and size). */
    val notes: List<String> = emptyList(),
    /** The delays (`after`) it set: the runtime runs each later ([UserPluginRunner.runAfter]). */
    val delays: List<DelaySpec> = emptyList(),
    /** The messages it sent (`emit`), checked: the runtime delivers each to the plugins that listen. */
    val emits: List<PlannedEmit> = emptyList(),
    /** Its last `ui.show` or `ui.clear`, checked; the runtime shows and keeps it ([JsUi]). */
    val ui: UiRequest? = null,
    /** What it asked of `bluetooth.track` (the last word of the call): the runtime starts or stops the scan. */
    val track: TrackCommand? = null,
    /** What it asked of `button.hold` / `button.release` (the last word of the call). */
    val hold: HoldCommand? = null,
    /** The results of `actions.on` handlers that ended in this call ([JsActions]): the runtime hands each to its waiting run. */
    val actionsDone: List<JsActions.Done> = emptyList(),
)

/** Calls per day and time per call (wall clock of the JS call, which runs on one thread without waiting). */
class RunStats {
    var day: LocalDate? = null; private set
    var runs = 0; private set
    var totalNanos = 0L; private set
    var maxNanos = 0L; private set

    @Synchronized fun record(nanos: Long, today: LocalDate) {
        if (day != today) { day = today; runs = 0; totalNanos = 0; maxNanos = 0 }
        runs++; totalNanos += nanos; maxNanos = maxOf(maxNanos, nanos)
    }

    /** "214 runs today, 0.3 ms avg, 2 ms max" in the language of [words], with its decimal mark ("0,3 ms" in Dutch). */
    @Synchronized fun summary(today: LocalDate, words: Words = Words.ENGLISH): String {
        if (day != today || runs == 0) return words.tr("stats_none")
        return words.tr("stats_runs", "avg" to ms(totalNanos / runs, words.numbers), "max" to ms(maxNanos, words.numbers), count = runs)
    }

    companion object {
        fun ms(nanos: Long, locale: java.util.Locale = java.util.Locale.ROOT): String = if (nanos < 10_000_000) "%.1f ms".format(locale, nanos / 1e6) else "${nanos / 1_000_000} ms"
    }
}

/** At most [perMinute] actions (or [what]) a minute and [perHour] an hour for one plugin; dry runs do not count. */
class ActionLimit(private val perMinute: Int = 10, private val perHour: Int = 60, private val clock: () -> Long = System::currentTimeMillis, private val what: String = "actions") {
    private val times = ArrayDeque<Long>()

    /** Null when [n] more (one action; the beats of a rhythm) may run now (and counts them), else why not. */
    @Synchronized fun take(n: Int = 1): String? {
        val now = clock()
        while (times.isNotEmpty() && times.first() < now - 3_600_000) times.removeFirst()
        if (times.count { it >= now - 60_000 } + n > perMinute) return "more than $perMinute $what a minute"
        if (times.size + n > perHour) return "more than $perHour $what an hour"
        repeat(n) { times.addLast(now) }
        return null
    }
}

/**
 * The rate limits of one instance ([UserPluginRunner]'s defaults), kept by the runtime per instance key: a restart (an
 * overrun, a setting changed, an update) does not give it a fresh hour.
 */
class RunnerLimits {
    val actions = ActionLimit()
    val requests = ActionLimit(UserPluginRunner.REQUESTS_PER_MINUTE, UserPluginRunner.REQUESTS_PER_HOUR, what = "requests")
    val history = ActionLimit(JsHistory.PER_MINUTE, JsHistory.PER_HOUR, what = "history requests")
    val mqtt = ActionLimit(JsMqtt.PER_MINUTE, JsMqtt.PER_HOUR, what = "mqtt messages")
    val emits = ActionLimit(JsMessages.PER_MINUTE, Int.MAX_VALUE, what = "messages")
    val calendar = ActionLimit(JsCalendar.PER_MINUTE, JsCalendar.PER_HOUR, what = "calendar requests")
    val bluetooth = ActionLimit(JsBluetooth.PER_MINUTE, JsBluetooth.PER_HOUR, what = "bluetooth scans")
    val workoutFiles = ActionLimit(JsWorkoutFile.PER_MINUTE, JsWorkoutFile.PER_HOUR, what = "workout files")
    val signIn = ActionLimit(JsSignIn.PER_MINUTE, JsSignIn.PER_HOUR, what = "sign-ins")
    val food = ActionLimit(JsFood.PER_MINUTE, JsFood.PER_HOUR, what = "food writes")
}

/**
 * One JS plugin in its own warm context: created once ([start], the cold start measured), then each event of a kind
 * it listens to and was approved for is one call. Actions are checked (declared in the manifest, approved by the
 * person, under the rate limit) when the code asks and carried out by the caller after the call ([RunOutcome]):
 * the runner itself does nothing outside the context. A dry run uses a fresh context of its own and plans only.
 */
class UserPluginRunner(
    val manifest: Manifest,
    private val code: String,
    val approved: Set<String>,
    private val engine: JsEngine,
    private val limits: JsLimits = JsLimits(),
    private val limit: ActionLimit = ActionLimit(),
    private val nanos: () -> Long = System::nanoTime,
    private val today: () -> LocalDate = LocalDate::now,
    /** The plugin's texts by language tag ([JsTexts.table]) and the app's locale now. */
    private val strings: Map<String, Map<String, String>> = manifest.strings,
    private val locale: () -> PluginLocale = { PluginLocale.DEFAULT },
    /** Its `.js` files by path, for imports ([JsModules]). */
    private val modules: Map<String, String> = emptyMap(),
    /** Its settings and the pack variables it uses, now ([PluginSettings.values]). */
    private val settings: () -> Map<String, Any?> = { emptyMap() },
    /** Its secret setting values now: masked in its logs, errors and run lines ([Secrets]). */
    private val secrets: () -> Collection<String> = { emptyList() },
    /** Requests (`fetch`) a minute and an hour. */
    private val requestLimit: ActionLimit = ActionLimit(REQUESTS_PER_MINUTE, REQUESTS_PER_HOUR, what = "requests"),
    /** `history` requests a minute and an hour: limits of their own, apart from fetch's (a local read, no network). */
    private val historyLimit: ActionLimit = ActionLimit(JsHistory.PER_MINUTE, JsHistory.PER_HOUR, what = "history requests"),
    /** Its key-value store (`storage.*`), null when the runtime has none. */
    private val store: JsStorage? = null,
    /** Its session with the app's MQTT connection, null while it has none ([JsMqtt]). */
    private val mqtt: () -> MqttPort? = { null },
    /** `context()` as it may see it now ([JsState]); null when the runtime has none. */
    private val state: () -> String? = { null },
    /** MQTT messages it publishes a minute and an hour. */
    private val mqttLimit: ActionLimit = ActionLimit(JsMqtt.PER_MINUTE, JsMqtt.PER_HOUR, what = "mqtt messages"),
    /** Messages (`emit`) it sends a minute: over that they are dropped and logged once ([JsMessages.PER_MINUTE]). */
    private val emitLimit: ActionLimit = ActionLimit(JsMessages.PER_MINUTE, Int.MAX_VALUE, what = "messages"),
    /** `calendar.*` requests a minute and an hour: limits of their own (a local read). */
    private val calendarLimit: ActionLimit = ActionLimit(JsCalendar.PER_MINUTE, JsCalendar.PER_HOUR, what = "calendar requests"),
    /** `bluetooth.nearby` scans a minute and an hour ([JsBluetooth]). */
    private val bluetoothLimit: ActionLimit = ActionLimit(JsBluetooth.PER_MINUTE, JsBluetooth.PER_HOUR, what = "bluetooth scans"),
    /** `workoutFile` requests a minute and an hour ([JsWorkoutFile]). */
    private val workoutFileLimit: ActionLimit = ActionLimit(JsWorkoutFile.PER_MINUTE, JsWorkoutFile.PER_HOUR, what = "workout files"),
    /** `signIn` requests a minute and an hour ([JsSignIn]). */
    private val signInLimit: ActionLimit = ActionLimit(JsSignIn.PER_MINUTE, JsSignIn.PER_HOUR, what = "sign-ins"),
    /** `food.*` writes a minute and an hour ([JsFood]). */
    private val foodLimit: ActionLimit = ActionLimit(JsFood.PER_MINUTE, JsFood.PER_HOUR, what = "food writes"),
    /** Whether its step is in the Watch button list now ([JsButton]); `button.hold` is refused when not. */
    private val buttonBound: () -> Boolean = { true },
    /** The time now (epoch ms), for the wait after a track that ended by itself. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** Several watches: the watch this instance runs for ([InstanceWatches]); null: the watch connected now, as before. */
    val watch: io.github.excusemi.pulsesquared.plugin.api.WatchId? = null,
    /** Calendars, watch content and routines in the app ([JsSourceCalls]); null: none (a check, a test). */
    private val sources: JsSourceCalls? = null,
    /** Its key among the runtime's runners: the plugin's id, or `<id>@<watch>` for a watch other than the first. */
    val key: String = manifest.id,
    /** `storage.shared`: one store of all the plugin's instances (the same object for each), null when the runtime has none. */
    private val shared: JsStorage? = null,
    /** The name and model of a watch, for `plugin.watch`; null when the app does not know it. */
    private val watchInfo: (io.github.excusemi.pulsesquared.plugin.api.WatchId) -> io.github.excusemi.pulsesquared.plugin.api.PairedWatch? = { null },
) : AutoCloseable {
    val stats = RunStats()
    var coldStartNanos: Long? = null; private set

    /** The kinds its code registered with `on()`. */
    val listened: Set<String> get() = live?.bridge?.kinds.orEmpty()

    /** The timers its top level set (`every`, `at`), when it may run them. */
    val timers: List<TimerSpec> get() = live?.bridge?.timers.orEmpty().takeIf { JsTimers.PERMISSION in approved }.orEmpty()

    /** The subscriptions its top level made (`mqtt.subscribe`), its will and whether it has an onConnect function. */
    val mqttSubscriptions: List<MqttSub> get() = live?.bridge?.mqttCalls?.subscriptions.orEmpty()
    val mqttWill: io.github.excusemi.pulsesquared.mqtt.Will? get() = live?.bridge?.mqttCalls?.will
    val mqttOnConnect: Boolean get() = live?.bridge?.mqttCalls?.onConnect == true

    private class Session(val context: JsContext, val bridge: Bridge)
    private var live: Session? = null

    /** Delays (`after`) set and not run yet; lost when it stops. */
    private val pendingDelays = mutableSetOf<String>()
    private var delayIds = 0

    /** Tickets handed out and not yet resumed, with the service of each. */
    private val waiting = mutableMapOf<String, String>()
    private var tickets = 0

    /** The global `plugin`: its id as the app writes it (`js:<id>`), its version and the watch of this instance (null: none). */
    fun selfJson(): String = com.google.gson.GsonBuilder().serializeNulls().create().toJson(
        mapOf(
            "id" to USER_PREFIX + manifest.id, "version" to manifest.version,
            "watch" to watch?.let { w ->
                val info = runCatching { watchInfo(w) }.getOrNull()
                mapOf("id" to w.key, "address" to JsBluetooth.addressOf(w.key), "name" to info?.name.orEmpty(), "model" to info?.model.orEmpty())
            },
        ),
    )

    /** [text] with its secret setting values masked. */
    fun mask(text: String): String = Secrets.mask(text, secrets())

    private inner class Bridge(val dry: Boolean) : JsBridge {
        val kinds = linkedSetOf<String>()
        val actions = mutableListOf<PlannedAction>()
        val logs = mutableListOf<String>()
        val requests = mutableListOf<HostRequest>()
        /** The top level runs: it registers handlers, it asks nothing yet. */
        var loading = false
        val timers = mutableListOf<TimerSpec>()
        val delays = mutableListOf<DelaySpec>()
        val emits = mutableListOf<PlannedEmit>()
        private var emitLimitLogged = false
        /** The last `ui.show` or `ui.clear` of the call. */
        var ui: UiRequest? = null
        var track: TrackCommand? = null
        var hold: HoldCommand? = null
        val actionsDone = mutableListOf<JsActions.Done>()
        /** The action ids its code handles (`actions.on`). */
        val actionIds = linkedSetOf<String>()
        fun bluetoothRefused(): String? = when {
            !manifest.bluetooth -> "not in manifest.yaml: ${JsBluetooth.PERMISSION}"
            JsBluetooth.PERMISSION !in approved -> "not approved: ${JsBluetooth.PERMISSION}"
            else -> null
        }
        private val storageAllowed: () -> String? = {
            when {
                !manifest.storage -> "not in manifest.yaml: ${JsStorage.PERMISSION}"
                JsStorage.PERMISSION !in approved -> "not approved: ${JsStorage.PERMISSION}"
                else -> null
            }
        }
        val storageCalls = StorageCalls(store, storageAllowed, dry)
        val sharedCalls = StorageCalls(shared, storageAllowed, dry)

        /** Both stores' changes of the call, written at its end. */
        fun flushStores() {
            runCatching { storageCalls.flush() }.onFailure { timber.log.Timber.tag(manifest.id).w("storage not written (${it.javaClass.simpleName})") }
            runCatching { sharedCalls.flush() }.onFailure { timber.log.Timber.tag(manifest.id).w("shared storage not written (${it.javaClass.simpleName})") }
        }
        val mqttCalls = MqttCalls(manifest, approved, mqtt, dry, mqttLimit) { loading }

        override fun service(name: String, argsJson: String): String = when {
            name.startsWith(SHARED_PREFIX) -> sharedCalls.call(name.removePrefix(SHARED_PREFIX), argsJson)
            name.startsWith("storage.") -> storageCalls.call(name.removePrefix("storage."), argsJson)
            name == SELF -> selfJson()
            name.startsWith("mqtt.") -> mqttCalls.call(name.removePrefix("mqtt."), argsJson)
            name == JsMessages.NAME -> emit(argsJson)
            name == JsSignIn.REDIRECT_URI -> "{\"value\":" + Gson().toJson(JsSignIn.redirectUri(manifest.id)) + "}"
            name == JsUi.SHOW || name == JsUi.CLEAR -> { ui = uiRequest(name, argsJson); "{}" }
            name == JsState.NAME -> when {
                manifest.reads.isEmpty() -> "{\"watches\":[]}"
                manifest.reads.none { (JsState.PREFIX + it) in approved } -> throw JsRefused("not approved: ${JsState.PREFIX}${manifest.reads.first()}")
                else -> state() ?: "{\"watches\":[]}"
            }
            name == JsBluetooth.TRACK || name == JsBluetooth.UNTRACK -> {
                if (loading) throw JsRefused("$name: only inside a handler, not at the top level")
                bluetoothRefused()?.let { throw JsRefused(it) }
                val key = if (name == JsBluetooth.TRACK) JsBluetooth.parseTrack(argsJson) else null
                // A track starts a scan of the phone like nearby does, and Android stops every scan of an app that starts
                // more than 5 in 30 s (the watch's reconnect too): it counts in the same limit, and after a track the
                // phone ended a new one waits.
                if (key != null && !dry) {
                    val wait = trackEndedAt?.let { JsBluetooth.RETRACK_MS - (clock() - it) }?.takeIf { it in 1..JsBluetooth.RETRACK_MS }
                    if (wait != null) throw JsRefused("${JsBluetooth.TRACK}: the last track ended by itself, wait ${(wait + 999) / 1000} s")
                    bluetoothLimit.take()?.let { throw JsRefused("rate limit: $it") }
                }
                track = TrackCommand(key)
                "{}"
            }
            name == JsProvides.PUBLISH -> {
                if (loading) throw JsRefused("${JsProvides.PUBLISH}: only inside a handler or timer, not at the top level")
                val c = JsProvides.publish(manifest, argsJson)
                if (!dry) sources?.publishCalendar(c.id, c.name, c.events)?.let { throw JsRefused("${JsProvides.PUBLISH}: $it") }
                "{}"
            }
            name == JsContent.SET -> {
                if (loading) throw JsRefused("${JsContent.SET}: only inside a handler or timer, not at the top level")
                val c = JsContent.set(manifest, argsJson)
                if (!dry) sources?.setContent(c.slot, c.value, c.watch ?: watch?.key)?.let { throw JsRefused("${JsContent.SET}: $it") }
                "{}"
            }
            name in JsRoutines.NAMES -> {
                if (loading && name != JsRoutines.USES && name != JsRoutines.OPTIONS) throw JsRefused("$name: only inside a handler or timer, not at the top level")
                val json = JsRoutines.check(manifest, name, argsJson)
                when {
                    dry -> if (name == JsRoutines.USES) "{\"value\":[]}" else "{}"
                    else -> {
                        val calls = sources ?: throw JsRefused("$name: this app has no routines for plugins")
                        val w = if (name == JsRoutines.FIRE || name == JsRoutines.UPDATE) json.let { j ->
                            val o = Gson().fromJson(j, JsonObject::class.java)
                            if (!o.has("watch") && watch != null) o.addProperty("watch", watch.key)
                            o.toString()
                        } else json
                        val answer = calls.routine(name, w).getOrElse { throw JsRefused("$name: ${it.message}") }
                        if (name == JsRoutines.USES) "{\"value\":$answer}" else "{}"
                    }
                }
            }
            name == JsActions.ON -> { actionIds += JsActions.on(manifest, argsJson); "{}" }
            name == JsActions.DONE -> { if (!dry) actionsDone += JsActions.done(argsJson); "{}" }
            name == JsButton.HOLD || name == JsButton.RELEASE -> {
                if (loading) throw JsRefused("$name: only inside a handler, not at the top level")
                if (!buttonBound()) throw JsRefused("$name: this plugin is not in the Watch button list")
                hold = HoldCommand(if (name == JsButton.HOLD) holdSeconds(argsJson) else null)
                "{}"
            }
            else -> throw JsRefused("unknown call $name")
        }

        private fun holdSeconds(argsJson: String): Int {
            val v = runCatching { Gson().fromJson(argsJson, JsonObject::class.java).get("seconds").asDouble }.getOrNull()
            if (v == null || v.isNaN() || v < 1 || v > JsButton.MAX_SECONDS) throw JsRefused("button.hold(seconds): 1 to ${JsButton.MAX_SECONDS} seconds")
            return Math.ceil(v).toInt()
        }

        /** `emit(name, data)`: checked now (declared, approved, size), then rate limited; delivered by the runtime after the call. */
        private fun emit(argsJson: String): String {
            if (loading) throw JsRefused("emit(): only inside a handler or timer, not at the top level")
            val a = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()
            val name = a.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val data = a.get("data")?.takeIf { it.isJsonPrimitive }?.asString ?: "null"
            when {
                !JsMessages.validName(name) -> throw JsRefused("emit: not a message name (lower case letters, digits, . and _, at most ${JsMessages.MAX_NAME} characters): $name")
                name !in manifest.emits -> throw JsRefused("not in manifest.yaml: ${JsMessages.EMIT_PREFIX}$name")
                (JsMessages.EMIT_PREFIX + name) !in approved -> throw JsRefused("not approved: ${JsMessages.EMIT_PREFIX}$name")
                data.toByteArray(Charsets.UTF_8).size > JsMessages.MAX_DATA_BYTES -> throw JsRefused("emit: data over ${JsMessages.MAX_DATA_BYTES / 1024} KB")
            }
            if (!dry) {
                val over = emitLimit.take()
                if (over != null) {
                    if (!emitLimitLogged) { emitLimitLogged = true; logs += "emit dropped, rate limit: $over" }
                    return "{}"
                }
                emitLimitLogged = false
            }
            if (emits.size < MAX_ACTIONS_PER_CALL) emits += PlannedEmit(name, data)
            return "{}"
        }

        /** `ui.show` checked (the blocks, the Today permission when asked for) or `ui.clear`. */
        private fun uiRequest(name: String, argsJson: String): UiRequest {
            if (loading) throw JsRefused("$name(): only inside a handler or timer, not at the top level")
            if (name == JsUi.CLEAR) return UiRequest(null)
            val a = runCatching { com.google.gson.JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("ui.show: bad arguments")
            val json = a.get("blocks")?.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("ui.show(blocks): a list of blocks")
            val blocks = JsUi.parse(json)
            val asked = a.get("today")?.takeIf { it.isJsonPrimitive }?.asBoolean
            val refused = when {
                JsUi.TODAY !in manifest.ui -> "not in manifest.yaml: ${JsUi.PERMISSION_TODAY}"
                JsUi.PERMISSION_TODAY !in approved -> "not approved: ${JsUi.PERMISSION_TODAY}"
                else -> null
            }
            if (asked == true && refused != null) throw JsRefused(refused)
            return UiRequest(UiShown(json, blocks, asked ?: (refused == null)))
        }

        override fun timer(kind: String, value: String): String {
            if (!loading) throw JsRefused("$kind(): only at the top level")
            when {
                !manifest.timers -> throw JsRefused("not in manifest.yaml: ${JsTimers.PERMISSION}")
                JsTimers.PERMISSION !in approved -> throw JsRefused("not approved: ${JsTimers.PERMISSION}")
                timers.size >= JsTimers.MAX_PER_PLUGIN -> throw JsRefused("more than ${JsTimers.MAX_PER_PLUGIN} timers")
            }
            val t = JsTimers.parse((timers.size + 1).toString(), kind, value)
            timers += t
            return t.id
        }

        override fun after(ms: String): String {
            if (loading) throw JsRefused("after(): only inside a handler or timer, not at the top level")
            when {
                !manifest.timers -> throw JsRefused("not in manifest.yaml: ${JsTimers.PERMISSION}")
                JsTimers.PERMISSION !in approved -> throw JsRefused("not approved: ${JsTimers.PERMISSION}")
                pendingDelays.size + delays.size >= JsTimers.MAX_AFTER -> throw JsRefused("more than ${JsTimers.MAX_AFTER} delays waiting")
            }
            val d = JsTimers.parseAfter("a${++delayIds}", ms)
            delays += d
            return d.id
        }

        override fun request(name: String, argsJson: String): String {
            if (loading) throw JsRefused("$name: only inside a handler, not at the top level")
            val history = name == JsHistory.NAME
            val calendar = name == JsCalendar.EVENTS || name == JsCalendar.LIST
            val nearby = name == JsBluetooth.NEARBY
            val file = name == JsWorkoutFile.NAME
            val signIn = name == JsSignIn.NAME
            val food = name in JsFood.CALLS
            // An upload is a fetch: the same permission, waiting count and rate limit.
            val service = if (calendar) JsCalendar.NAME else if (name == JsFetch.UPLOAD) JsFetch.NAME else if (food) JsFood.NAME else name
            val max = if (history) JsHistory.MAX_WAITING else if (calendar) JsCalendar.MAX_WAITING else if (nearby || signIn) 1 else if (file) JsWorkoutFile.MAX_WAITING else if (food) JsFood.MAX_WAITING else MAX_WAITING
            if (waiting.values.count { it == service } + requests.count { it.name == service } >= max) throw JsRefused(
                if (history) "more than $max history requests waiting" else if (calendar) "more than $max calendar requests waiting" else if (nearby) "a bluetooth scan is running already"
                else if (signIn) "a sign-in is open already" else if (file) "more than $max workout files waiting" else if (food) "more than $max food writes waiting" else "more than $max requests waiting",
            )
            val what: Any = when (name) {
                JsFetch.NAME -> JsFetch.withAgent(JsFetch.parse(argsJson, ::fetchRefused), manifest.id, manifest.version)
                JsFetch.UPLOAD -> JsFetch.withAgent(JsFetch.parseUpload(argsJson, Multipart.boundary(), ::fetchRefused), manifest.id, manifest.version)
                JsWorkoutFile.NAME -> JsWorkoutFile.parse(argsJson) {
                    val read = JsHistory.PREFIX + JsWorkoutFile.KIND
                    when {
                        JsWorkoutFile.KIND !in manifest.files -> "not in manifest.yaml: ${JsWorkoutFile.PERMISSION}"
                        JsWorkoutFile.PERMISSION !in approved -> "not approved: ${JsWorkoutFile.PERMISSION}"
                        JsWorkoutFile.KIND !in manifest.history -> "not in manifest.yaml: $read"
                        read !in approved -> "not approved: $read"
                        else -> null
                    }
                }
                JsSignIn.NAME -> JsSignIn.parse(argsJson, manifest.id, {
                    when {
                        !manifest.signin -> "not in manifest.yaml: ${JsSignIn.PERMISSION}"
                        JsSignIn.PERMISSION !in approved -> "not approved: ${JsSignIn.PERMISSION}"
                        else -> null
                    }
                }, ::fetchRefused)
                JsHistory.NAME -> JsHistory.parse(argsJson) { kind ->
                    val permission = JsHistory.PREFIX + kind
                    when {
                        kind !in manifest.history -> "not in manifest.yaml: $permission"
                        permission !in approved -> "not approved: $permission"
                        else -> null
                    }
                }
                JsCalendar.EVENTS, JsCalendar.LIST -> JsCalendar.parse(name, argsJson, this@UserPluginRunner.locale().zone()) { calendarDenied() }
                JsBluetooth.NEARBY -> { bluetoothRefused()?.let { throw JsRefused(it) }; JsBluetooth.parseNearby(argsJson) }
                JsFood.ADD, JsFood.UPDATE, JsFood.REMOVE -> JsFood.parse(name, argsJson, UserPlugin(manifest.id, manifest.name, manifest.version)) {
                    when {
                        !manifest.food -> "not in manifest.yaml: permissions.food: write"
                        JsFood.PERMISSION !in approved -> "not approved: ${JsFood.PERMISSION}"
                        else -> null
                    }
                }
                else -> throw JsRefused("unknown request $name")
            }
            if (!dry) (if (history) historyLimit else if (calendar) calendarLimit else if (nearby) bluetoothLimit else if (file) workoutFileLimit else if (signIn) signInLimit else if (food) foodLimit else requestLimit).take()?.let { throw JsRefused("rate limit: $it") }
            val ticket = "t${++tickets}"
            requests += HostRequest(ticket, what)
            return ticket
        }
        /** Why `fetch` (and `upload`, the page of `signIn`) may not reach [host]: not listed in the manifest, or not approved. */
        private fun fetchRefused(host: String): String? {
            val permission = JsFetch.PREFIX + host
            return when {
                host !in manifest.fetch -> "not in manifest.yaml: $permission"
                permission !in approved -> "not approved: $permission"
                else -> null
            }
        }

        /** Why `calendar.*` is refused: the manifest does not list the read CALENDAR, or the person has not approved it. */
        private fun calendarDenied(): String? = when {
            JsCalendar.KIND !in manifest.reads -> "not in manifest.yaml: ${JsCalendar.PERMISSION}"
            JsCalendar.PERMISSION !in approved -> "not approved: ${JsCalendar.PERMISSION}"
            else -> null
        }

        override fun listen(kind: String) { kinds += kind }
        override fun log(text: String) { if (logs.size < MAX_LOGS) logs += text }
        override fun text(key: String, argsJson: String, count: Double?) = JsTexts.t(PluginStrings(strings, this@UserPluginRunner.locale()), key, argsJson, count)
        override fun format(name: String, argsJson: String) = JsTexts.format(this@UserPluginRunner.locale(), name, argsJson)
        override fun locale() = JsTexts.localeJson(this@UserPluginRunner.locale())
        override fun settings(): String = Gson().toJson(this@UserPluginRunner.settings())
        override fun act(name: String, argsJson: String) {
            val a = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()
            fun str(k: String) = a.get(k)?.takeIf { !it.isJsonNull }?.asString
            val settingId = if (name == JsApi.SET_SETTING) str("id") else null
            val permission = JsApi.permissionOf(name, settingId)
            val refused = when {
                name != JsApi.SET_SETTING && name != JsApi.PHONE_NOTIFY -> "unknown action"
                permission !in manifest.actions -> "not in manifest.yaml: $permission"
                permission !in approved -> "not approved: $permission"
                !dry -> limit.take()?.let { "rate limit: $it" }
                else -> null
            }
            val value = a.get("value")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.let { p ->
                when {
                    p.isBoolean -> p.asBoolean
                    p.isNumber -> p.asDouble.let { d -> if (d == Math.floor(d) && kotlin.math.abs(d) < Int.MAX_VALUE) d.toInt() else d }
                    else -> p.asString
                }
            }
            if (actions.size >= MAX_ACTIONS_PER_CALL) throw JsRefused("more than $MAX_ACTIONS_PER_CALL actions in one call")
            actions += PlannedAction(name, permission, str("title"), str("message"), settingId, value, str("reason")?.take(200), refused)
            if (refused != null) throw JsRefused(refused)
        }
    }

    /** Creates the context and runs the code's top level; null when it started, else why not. */
    suspend fun start(): JsError? {
        close()
        val bridge = Bridge(dry = false)
        val t0 = nanos()
        val context = engine.create(limits, bridge)
        return try {
            bridge.loading = true
            context.load(code, manifest.main, modules)
            bridge.loading = false
            bridge.flushStores()
            coldStartNanos = nanos() - t0
            live = Session(context, bridge)
            null
        } catch (e: JsError) {
            context.close(); JsError(e.failure, mask(e.message.orEmpty()))
        } catch (e: Throwable) {
            // Cancelled (or failed otherwise) while loading: the new context is never live, so it is closed here.
            context.close(); throw e
        }
    }

    val running: Boolean get() = live != null

    /** Whether an event of [kind] enters this plugin's context: it listens to it, declared it and the person approved it (a locale event needs neither). */
    fun wants(kind: String): Boolean = live != null && kind in listened &&
        (kind in JsTexts.LOCALE_KINDS || kind in JsLifecycle.KINDS || kind in JsUi.KINDS || (kind == JsCalendar.SOON && calendarSoon) || (kind != JsCalendar.SOON && kind in manifest.events && (Manifest.EVENT_PREFIX + kind) in approved) ||
            (kind.startsWith(JsMessages.KIND_PREFIX) && kind.removePrefix(JsMessages.KIND_PREFIX).let { it in manifest.listens && (JsMessages.LISTEN_PREFIX + it) in approved }))

    /** Whether it may receive `CALENDAR_EVENT_SOON`: it declared the kind, the read CALENDAR and lead times, and the person approved the read. */
    val calendarSoon: Boolean get() = JsCalendar.SOON in manifest.events && JsCalendar.KIND in manifest.reads && JsCalendar.PERMISSION in approved && manifest.calendarLeadMinutes.isNotEmpty()

    /** One event, in the warm context; nothing for an event it does not [wants] (the context is not entered). */
    suspend fun handle(kind: String, eventJson: String): RunOutcome? {
        val s = live ?: return null
        if (!wants(kind)) return null
        return call(s) { s.context.dispatch(eventJson) }
    }

    /** The answer to request [ticket]: the code waiting on it runs, a call of its own; null when not running or not waiting. */
    suspend fun resume(ticket: String, ok: Boolean, payload: String): RunOutcome? {
        if (waiting.remove(ticket) == null) return null
        val s = live ?: return null
        return call(s) { s.context.resume(ticket, ok, payload) }
    }

    /** Runs timer [id]: one call in the warm context; null when it is not running or has no such timer. */
    suspend fun fire(id: String): RunOutcome? {
        val s = live ?: return null
        if (timers.none { it.id == id }) return null
        return call(s) { s.context.fire(id) }
    }

    /** Runs delay [id] (`after`): one call in the warm context; null when it is not running or the delay is gone. */
    suspend fun runAfter(id: String): RunOutcome? {
        val s = live ?: return null
        if (!pendingDelays.remove(id)) return null
        return call(s) { s.context.fire(id) }
    }

    /** The action ids its code handles (`actions.on` at its top level or later). */
    val actionIds: Set<String> get() = live?.bridge?.actionIds.orEmpty()

    /**
     * Runs its `actions.on` handler of [id] with [paramsJson] and [ctxJson]: one call; its result comes in this call's
     * [RunOutcome.actionsDone] or a later one's (after an await). Null when it is not running or has no handler for [id].
     */
    suspend fun action(id: String, ticket: String, paramsJson: String, ctxJson: String): RunOutcome? {
        val s = live ?: return null
        if (id !in actionIds) return null
        return call(s) { s.context.action(id, ticket, paramsJson, ctxJson) }
    }

    /** Whether it follows a device now (`bluetooth.track`). */
    var tracking = false; private set

    /** When its last track was ended by the phone (its time was up, or it could not scan); null when the plugin stopped it. */
    private var trackEndedAt: Long? = null

    /** One update of its track ([JsBluetooth.update]; [ended]: the last one): one call; null when not running or not tracking. */
    suspend fun bluetooth(updateJson: String, ended: Boolean): RunOutcome? {
        val s = live ?: return null
        if (!tracking) return null
        if (ended) { tracking = false; trackEndedAt = clock() }
        return call(s) { s.context.bluetooth(updateJson) }
    }

    /** A message of subscription [id] (null [id]: the connection is up, its onConnect function runs): one call; null when not running. */
    suspend fun mqtt(id: String?, topic: String, payload: String): RunOutcome? {
        val s = live ?: return null
        if (id == null && !mqttOnConnect) return null
        if (id != null && mqttSubscriptions.none { it.id == id }) return null
        return call(s) { s.context.mqtt(id ?: "connect", topic, payload) }
    }

    private suspend fun call(s: Session, block: suspend () -> Unit): RunOutcome {
        s.bridge.actions.clear(); s.bridge.logs.clear(); s.bridge.requests.clear(); s.bridge.delays.clear(); s.bridge.emits.clear(); s.bridge.mqttCalls.runLines.clear(); s.bridge.ui = null; s.bridge.track = null; s.bridge.hold = null
        s.bridge.actionsDone.clear()
        val t0 = nanos()
        val error = try { block(); null } catch (e: JsError) { e }
        s.bridge.flushStores()
        stats.record(nanos() - t0, today())
        val requests = s.bridge.requests.toList()
        requests.forEach { waiting[it.ticket] = it.name }
        pendingDelays += s.bridge.delays.map { it.id }
        s.bridge.track?.let { tracking = it.key != null }
        val out = outcome(1, s.bridge, error, requests)
        // Over a limit the context may hold half done work: it is closed, the plugin stops until it is started again.
        if (error != null && error.failure != JsFailure.ERROR) close()
        return out
    }

    /** What a call did, with the secrets masked in its logs and error. */
    private fun outcome(handlers: Int, b: Bridge, error: JsError?, requests: List<HostRequest>) = RunOutcome(
        handlers, b.actions.toList(), b.logs.map(::mask), error?.let { JsError(it.failure, mask(it.message.orEmpty())) }, requests,
        b.mqttCalls.runLines.map(::mask), b.delays.toList(), b.emits.toList(), b.ui, b.track, b.hold,
        b.actionsDone.map { it.copy(text = mask(it.text)) },
    )

    /** What the code WOULD do with [eventJson] of [kind]: a fresh context, nothing carried out, no rate limit used. */
    suspend fun dryRun(kind: String, eventJson: String): RunOutcome {
        val bridge = Bridge(dry = true)
        engine.create(limits, bridge).use { c ->
            bridge.loading = true
            try { c.load(code, manifest.main, modules) } catch (e: JsError) { return outcome(0, bridge, e, emptyList()) }
            bridge.loading = false
            bridge.logs.clear()
            if (kind !in bridge.kinds) return RunOutcome(0, emptyList(), emptyList(), null)
            val error = try { c.dispatch(eventJson); null } catch (e: JsError) { e }
            return outcome(1, bridge, error, bridge.requests.toList())
        }
    }

    override fun close() {
        live?.context?.let { runCatching { it.close() } }
        live = null
        waiting.clear()
        pendingDelays.clear()
        tracking = false
    }

    companion object {
        /** The prefix of a JS plugin's id where the app writes it (its food entries, its provider): `js:calories`. */
        const val USER_PREFIX = "js:"
        /** The global `plugin` ([selfJson]) and `storage.shared.*` (plugin interface 0.4.28). */
        const val SELF = "plugin"
        const val SHARED_PREFIX = "storage.shared."
        const val MAX_ACTIONS_PER_CALL = 5
        const val MAX_LOGS = 20
        /** Requests (`fetch`) handed out and not answered yet, per plugin; `history` has its own ([JsHistory.MAX_WAITING]). */
        const val MAX_WAITING = 3
        const val REQUESTS_PER_MINUTE = 10
        const val REQUESTS_PER_HOUR = 120
    }
}
