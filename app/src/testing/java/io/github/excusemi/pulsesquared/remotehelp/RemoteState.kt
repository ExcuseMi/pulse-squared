package io.github.excusemi.pulsesquared.remotehelp

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.Source
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.logupload.WatchData
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.smartalarm.WatchAlarmState
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.wakeup.SmartValue
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeAlarmCodec
import io.github.excusemi.pulsesquared.wakeup.WakeOccurrence
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import io.github.excusemi.pulsesquared.wakeup.WatchAlarmMapper
import io.github.excusemi.pulsesquared.wakeup.WatchWant
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZonedDateTime

/** The app's state as one JSON object for Remote help's `state`: what the developer needs to see what the phone does. */
object RemoteState {
    /** The wake-up part. Pure: the alarms as the app keeps them, the one-off days, the next wake-ups and the watch sync. */
    fun wake(alarms: List<WakeAlarm>, oneOffs: List<OneOff>, next: List<WakeOccurrence>, watch: WatchAlarmState, want: WatchWant?): JsonObject = JsonObject().apply {
        add("alarms", JsonParser.parseString(WakeAlarmCodec.encode(alarms)))
        add("oneOffs", JsonArray().apply {
            oneOffs.sortedBy { it.date }.forEach { o -> add(JsonObject().apply { addProperty("date", o.date.toString()); addProperty("alarm", o.alarmId ?: "*"); addProperty("time", o.time?.toString() ?: "skip") }) }
        })
        add("next", JsonArray().apply {
            next.forEach { o ->
                add(JsonObject().apply {
                    addProperty("alarm", o.alarmId); addProperty("at", o.at.toOffsetDateTime().toString()); addProperty("level", o.level.name)
                    addProperty("window", o.window); addProperty("day", o.kind.name); addProperty("why", o.why.name); addProperty("heavy", o.heavy); addProperty("awakeCheck", o.awakeCheck)
                })
            }
        })
        add("watch", JsonObject().apply {
            add("smart", held(watch.smart) { smart(it) })
            if (watch.slot != null) addProperty("backupSlot", watch.slot + 1) else add("backupSlot", JsonNull.INSTANCE)
            add("backup", held(watch.backup) { slot(it) })
            addProperty("lastWriteFailed", watch.failed)
            add("wantNow", want?.let { w ->
                JsonObject().apply {
                    add("smart", w.smart?.let(::smart) ?: JsonNull.INSTANCE); add("backup", w.backup?.let(::slot) ?: JsonNull.INSTANCE)
                    addProperty("nextChange", w.nextChange?.toString())
                }
            } ?: JsonNull.INSTANCE)
        })
    }

    private fun smart(v: SmartValue) = JsonObject().apply { addProperty("on", v.on); addProperty("time", HhMm.of(v.minutes)); addProperty("window", v.window) }
    private fun slot(v: SlotValue) = JsonObject().apply { addProperty("on", v.on); addProperty("time", HhMm.of(v.minutes)) }
    private fun <T> held(h: Held<T>, enc: (T) -> JsonElement) = JsonObject().apply {
        add("known", h.known?.let(enc) ?: JsonNull.INSTANCE); add("respect", h.respect?.let(enc) ?: JsonNull.INSTANCE); add("attempted", h.attempted?.let(enc) ?: JsonNull.INSTANCE)
    }

    /** A value as JSON: a yes/no, a number or a text; null as null. */
    fun value(v: Any?): JsonElement = when (v) {
        null -> JsonNull.INSTANCE
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }

    /**
     * Each known watch with its role and why, whether it is connected (an always-connected watch's link up), its last
     * sync visit, the plugins on for it (each an instance: the built-in ones by id, the JS plugins running there under
     * userPlugins), and the transfer that holds the radio now.
     */
    private fun watches(app: Context, jsInstances: Map<String, List<String>> = emptyMap()): JsonObject = JsonObject().apply {
        // The library has no focus: the watch the screens show (the opened one).
        addProperty("opened", io.github.excusemi.pulsesquared.session.ScreenWatch.opened())
        addProperty("transfer", org.avmedia.gshockapi.io.TransferGate.holder())
        val live = io.github.excusemi.pulsesquared.watch.PerWatch.live()
        val connected = runCatching { org.avmedia.gshockapi.ble.Connection.watches() }.getOrDefault(emptyList())
        val hub = io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.hub(app)
        add("list", com.google.gson.JsonArray().apply {
            io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceAddresses(app).forEach { a ->
                val address = a.uppercase()
                val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
                add(JsonObject().apply {
                    addProperty("address", address)
                    addProperty("name", io.github.excusemi.pulsesquared.session.WatchRoles.nameOf(address))
                    addProperty("role", io.github.excusemi.pulsesquared.session.WatchRoles.describe(address))
                    addProperty("connection", address in connected)
                    addProperty("linkUp", address in live)
                    addProperty("lastSyncVisit", io.github.excusemi.pulsesquared.sync.SyncVisits.lastVisit(address)?.let { java.time.Instant.ofEpochMilli(it).toString() })
                    addProperty("lastSyncRead", io.github.excusemi.pulsesquared.watch.AppStores.watchStore(app).get(key, io.github.excusemi.pulsesquared.sync.SyncVisitRunner.KEY_LAST_SYNC)?.value)
                    if (hub != null) add("plugins", com.google.gson.JsonArray().apply {
                        hub.runtime.ids().filter { io.github.excusemi.pulsesquared.plugins.PluginWatches.on(app, it, key) && hub.isOn(it) && runCatching { hub.runtime.plugin(it)?.isRuntime != true }.getOrDefault(true) }.forEach { add(it) }
                    })
                    add("userPlugins", com.google.gson.JsonArray().apply { jsInstances[key].orEmpty().forEach { add(it) } })
                    // How alert patterns play on it, from its model's vibrate flag: buzz, or beep (no vibration).
                    addProperty("alerts", io.github.excusemi.pulsesquared.notifications.AlertWay.of(
                        io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(app), key)).key)
                })
            }
        })
    }

    suspend fun collect(context: Context): JsonObject {
        val app = context.applicationContext
        val out = JsonObject()
        out.add("app", JsonObject().apply {
            addProperty("version", BuildConfig.VERSION_NAME); addProperty("versionCode", BuildConfig.VERSION_CODE)
            addProperty("android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"); addProperty("phone", "${Build.MANUFACTURER} ${Build.MODEL}")
            addProperty("device", LogUpload.deviceId(app)); addProperty("time", ZonedDateTime.now().toOffsetDateTime().toString()); addProperty("zone", java.time.ZoneId.systemDefault().id)
        })
        out.add("connection", part { connection(app) })
        out.add("watches", part { watches(app, io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.instancesByWatch()) })
        out.add("wake", part { wakeNow(app) })
        out.add("settings", part(SETTINGS_PART_MS) { settings(app) })
        out.add("plugins", part { plugins(app) })
        // How the watch can alert, app-wide: id, count (0 silent), what it plays during Do Not Disturb; the choice for that; the vibrate-only switch.
        out.add("buzzPatterns", part {
            JsonObject().apply {
                add("list", JsonArray().apply {
                    io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(app).all().forEach { p ->
                        add(JsonObject().apply { addProperty("id", p.id); addProperty("count", p.count); addProperty("dnd", p.dnd) })
                    }
                })
                addProperty("dndChoice", io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(app).dnd().key)
                addProperty("vibrateOnlyInDnd", io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(app).vibrateOnlyInDnd())
                addProperty("dndNow", io.github.excusemi.pulsesquared.notifications.PhoneDnd.mode())
                // The pattern of the features without a state of their own.
                val log = io.github.excusemi.pulsesquared.notifications.BuzzPattern::logId
                addProperty("insights", log(io.github.excusemi.pulsesquared.insights.InsightsSettings(app).pattern))
                runCatching { io.github.excusemi.pulsesquared.surf.SurfAlerts.store(app).let { st -> st.alert().spot?.let { st.prefs(it).pattern } } }.getOrNull()
                    ?.let { addProperty("surfAlert", log(it)) }
            }
        })
        // The last time sync: its source, round trip, lead, ack, answer age and the worst-case bound (TimeAccuracy).
        // How each routine's steps alert: the kept ids only.
        out.add("routineAlerts", part {
            JsonObject().apply {
                for (r in io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(app).all.value) add(r.id, JsonArray().apply {
                    for (s in r.steps) for ((k, v) in s.call.args) if (k in io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.PATTERN_FIELDS)
                        add("${s.call.key} $k ${v.texts.joinToString(",")}")
                })
            }
        })
        out.add("timeSync", part {
            val r = io.github.excusemi.pulsesquared.utils.LocalDataStorage.getLastTimeSync(app)
            JsonObject().apply {
                if (r != null) {
                    addProperty("at", java.time.Instant.ofEpochMilli(r.atMs).toString()); addProperty("source", r.source.key)
                    addProperty("roundTripMs", r.roundTripMs); addProperty("leadMs", r.leadMs); addProperty("ackMs", r.ackMs)
                    addProperty("onSecond", r.onSecond); addProperty("ageMs", r.ageMs)
                    addProperty("boundMs", io.github.excusemi.pulsesquared.time.TimeAccuracy.boundMs(r))
                }
                addProperty("fineStoredMs", io.github.excusemi.pulsesquared.utils.LocalDataStorage.getFineTimeAdjustment(app))
            }
        })
        // The last sync of each watch's link: what held it, its reads (and those answered without a request), writes, duration, link.
        out.add("linkSync", part {
            JsonObject().apply {
                io.github.excusemi.pulsesquared.session.Syncs.lastLinkSyncs().forEach { (key, b) ->
                    add(key, JsonObject().apply {
                        addProperty("at", java.time.Instant.ofEpochMilli(b.startedMs).toString()); addProperty("what", b.what)
                        addProperty("durationMs", b.durationMs); addProperty("reads", b.reads); addProperty("saved", b.saved)
                        addProperty("writes", b.writes); addProperty("intervalMs", b.intervalMs)
                    })
                }
            }
        })
        out.add("permissions", part { permissions(app) })
        out.add("autoface", part {
            val st = io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.store(app)
            val g = com.google.gson.Gson()
            JsonObject().apply {
                // The face's own settings of before: kept one release after the move into the routine, not read.
                add("oldSettings", g.toJsonTree(st.load()))
                addProperty("oldSettingsNote", "kept from before the routine \"Watch face\", not read; see routines")
                addProperty("routine_on", io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.isOn(app))
                addProperty("routine", io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.routine(app)?.name)
                add("state", g.toJsonTree(st.state))
                add("watch", g.toJsonTree(st.watch))
                add("pending", st.pending?.let { g.toJsonTree(it) } ?: JsonNull.INSTANCE)
                addProperty("pinnedUntil", io.github.excusemi.pulsesquared.watchface.FacePin.until.value)
            }
        })
        fun shownWatch() = io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(app)
        out.add("battery", part {
            val watch = shownWatch()
            JsonObject().apply {
                addProperty("watch", watch.ifBlank { null })
                // Which Battery page this watch gets (level kept by light, or drain) and why.
                add("view", com.google.gson.Gson().toJsonTree(io.github.excusemi.pulsesquared.battery.WatchBattery.viewState(app, watch)))
                add("days", JsonArray().apply {
                    io.github.excusemi.pulsesquared.battery.WatchBattery.days(app, watch).takeLast(7).forEach { add(com.google.gson.Gson().toJsonTree(it)) }
                })
            }
        })
        // The place for sunrise and sunset: no coordinate, no place name.
        out.add("almanac", part {
            val s = io.github.excusemi.pulsesquared.almanac.AlmanacPlace.status(app, shownWatch())
            JsonObject().apply {
                addProperty("source", s.source.name.lowercase())
                addProperty("ageMin", s.fixAtMs?.let { (System.currentTimeMillis() - it) / 60_000 })
                addProperty("lastSent", s.writtenAtMs)
                addProperty("confirmed", s.write?.let { it == io.github.excusemi.pulsesquared.almanac.AlmanacWrite.CONFIRMED })
            }
        })
        out.add("phoneDistance", part { io.github.excusemi.pulsesquared.runlocation.PhoneDistance.stateJson() })
        // Watches that ask not to be changed (0x28 b8 bit 04): the app's settings writes and time adjustment wait.
        out.add("watchBusyGate", part { watchBusyGate(io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared) })
        // The LifeLog reads the watch asked for (0x28 b9 bit 01) and the second reads after a long gap.
        out.add("lifeLogTriggers", part { io.github.excusemi.pulsesquared.ui.health.LifeLogTriggers.stateJson() })
        // The "When" rules per watch and feature: the rule, the value now and why.
        out.add("rules", part { io.github.excusemi.pulsesquared.conditions.WhenRunner.stateJson(app) })
        // The value rules of the shown watch per feature: the rules, and which holds now and why (face, light, sound).
        out.add("valueRules", part {
            val c = io.github.excusemi.pulsesquared.conditions
                .LiveConditions.now(app)
            val watch = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(app)
            fun <T> one(r: io.github.excusemi.pulsesquared.conditions.ValueRules<T>, name: (T) -> String, extra: JsonObject.() -> Unit = {}) = JsonObject().apply {
                addProperty("rules", io.github.excusemi.pulsesquared.conditions.ValueRulesEval.describe(r, name))
                addProperty("now", io.github.excusemi.pulsesquared.conditions.ValueRulesEval.logText(io.github.excusemi.pulsesquared.conditions.ValueRulesEval.pick(r, c), name, r))
                extra()
            }
            JsonObject().apply {
                addProperty("watch", watch)
                add("face", runCatching { one(io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.rules(app, watch), io.github.excusemi.pulsesquared.autoface.AutoFaceRunner::faceName) }.getOrElse { JsonPrimitive(it.toString()) })
                // Auto light is the While routine "Watch light" now: every routine of the watch, with what it holds and did.
                add("routines", runCatching { io.github.excusemi.pulsesquared.routines.WhileRemote.json(app, watch) }.getOrElse { JsonPrimitive(it.toString()) })
                add("sound", runCatching {
                    val ws = io.github.excusemi.pulsesquared.watch.AppStores.watchStore(app)
                    val sound = io.github.excusemi.pulsesquared.conditions.WatchSound
                    one(sound.rules(ws, watch), sound::name) { add("state", com.google.gson.Gson().toJsonTree(sound.state(ws, watch))) }
                }.getOrElse { JsonPrimitive(it.toString()) })
            }
        })
        // The triggers fired (last per id, field names only) and the ones refused.
        out.add("triggers", part { io.github.excusemi.pulsesquared.providers.core.LiveTriggers.stateJson() })
        // Watch content: each slot of the shown watch, its owner and why, who could fill it, its last write and why.
        out.add("content", part {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.stateJson() }
        })
        // The providers' facts for When rules: value (unknown when stale), what was said, age and validity.
        out.add("facts", part { io.github.excusemi.pulsesquared.providers.core.LiveFacts.stateJson() })
        // The plugins' calendars (data role): id, plugin, name, event count, last publish, used (its plugin runs). No titles.
        out.add("pluginCalendars", part {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.providers.plugin.LivePluginProviders.current?.calendars?.stateJson() } ?: JsonPrimitive("off")
        })
        // ntfy per subscription (host, masked topic, sign-in kind, instant, last error; never a secret) and the streams.
        out.add("ntfy", part {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.stateJson(app) }
        })
        // Remote help's wake topic: the host it listens on (never the topic).
        out.add("remoteWake", part { io.github.excusemi.pulsesquared.remotehelp.RemoteWake.stateJson() })
        // Email per account (host, port, preset, rules, instant, last poll and error; never the user or password).
        out.add("email", part {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.stateJson(app) }
        })
        out.add("calendars", part {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.calendarStateJson() } ?: JsonPrimitive("off")
        })
        out.add("upload", part {
            JsonObject().apply {
                // The Troubleshooting switches, and which server (built in or the Advanced override; never the token).
                val sharing = LogUpload.sharing(app)
                addProperty("logs", sharing.log); addProperty("last", LogUpload.status.value?.let { "${it.first} ${java.time.Instant.ofEpochMilli(it.second)}" })
                addProperty("watchData", sharing.data); addProperty("watchDataLast", WatchData.status.value?.let { "${it.first} ${java.time.Instant.ofEpochMilli(it.second)}" })
                addProperty("remoteHelp", sharing.remote)
                addProperty("server", if (LogUpload.overrideAddress(app).isNotBlank()) "override" else "built-in")
            }
        })
        out.add("worldTime", part { io.github.excusemi.pulsesquared.worldtime.WorldTime.state(app) })
        out.add("update", part {
            JsonObject().apply {
                addProperty("status", io.github.excusemi.pulsesquared.update.Updater.status.value)
                addProperty("ready", io.github.excusemi.pulsesquared.update.Updater.ready.value)
            }
        })
        return out
    }

    /** Each held watch: since when, the last b8 seen, what waits; the bound after which it is let go. */
    internal fun watchBusyGate(gate: io.github.excusemi.pulsesquared.catalog.WatchBusyGate): JsonObject = JsonObject().apply {
        addProperty("maxHoldMin", io.github.excusemi.pulsesquared.catalog.WatchBusyGate.MAX_HOLD_MS / 60_000)
        add("held", JsonObject().apply {
            gate.state().forEach { (watch, h) ->
                add(watch, JsonObject().apply {
                    addProperty("address", h.address)
                    addProperty("since", java.time.Instant.ofEpochMilli(gate.wallAt(h.since)).toString())
                    addProperty("lastSeen", java.time.Instant.ofEpochMilli(gate.wallAt(h.lastSeenAt)).toString())
                    addProperty("b8", "%02X".format(h.b8))
                    add("waits", JsonArray().apply { h.waits.sorted().forEach { add(it) } })
                })
            }
        })
    }

    /** A part that fails says why instead of taking the whole state with it. */
    /** A part that takes longer than this is left out with a note; the settings part has its own, longer one (it reads the watch). */
    const val PART_MS = 20_000L
    const val SETTINGS_PART_MS = 100_000L

    private val parts = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * One part of the state. A part that fails or does not come within [limitMs] says so in its place: one part that
     * hangs (a read that never ends, a blocked store) no longer keeps the whole state, and the command's result, back.
     * It runs on its own, so a part that blocks its thread is left behind too.
     */
    suspend fun part(limitMs: Long = PART_MS, make: suspend () -> JsonElement): JsonElement {
        val job = parts.async { runCatching { make() }.getOrElse { JsonPrimitive("failed: ${it.javaClass.simpleName}: ${it.message}") } }
        return withTimeoutOrNull(limitMs) { job.await() } ?: JsonPrimitive("no answer within ${limitMs / 1000} s").also { job.cancel() }
    }

    private fun connection(app: Context): JsonObject = JsonObject().apply {
        val manager = EntryPointAccessors.fromApplication(app, io.github.excusemi.pulsesquared.di.SessionManagerEntryPoint::class.java).sessionManager()
        // The focused session (the one the screens show), as before.
        val session = manager.sessionState.value
        val focused = manager.currentSession.value?.let(manager::addressOfSession)
        addProperty("phase", session.phase.toString()); addProperty("link", session.link.name)
        addProperty("watch", session.watch.name.ifBlank { null })
        addProperty("model", io.github.excusemi.pulsesquared.data.repository.Watches.nameOf(focused).ifBlank { null })
        addProperty("focused", focused)
        addProperty("connected", SmartAlarmRunner.live); addProperty("current", SmartAlarmRunner.watchKey(app).ifBlank { null })
        // Every watch's own session (several watches): its phase, link, role, button and cause, whichever is focused.
        add("sessions", sessions(manager))
    }

    /** Each watch's session by address: one entry per watch with a session (with one watch at a time, the active one). */
    internal fun sessions(manager: io.github.excusemi.pulsesquared.session.SessionManager): JsonObject = JsonObject().apply {
        val all = manager.sessions.value.ifEmpty {
            manager.currentSession.value?.let { s -> manager.addressOfSession(s)?.let { mapOf(it to s) } }.orEmpty()
        }
        all.forEach { (address, s) ->
            val st = s.state.value
            add(address, JsonObject().apply {
                addProperty("name", st.watch.name.ifBlank { null })
                addProperty("phase", st.phase.toString())
                addProperty("link", st.link.name)
                addProperty("button", st.button?.name)
                addProperty("cause", st.cause.name)
                addProperty("role", io.github.excusemi.pulsesquared.session.WatchRoles.of(address).name.lowercase())
                addProperty("live", address in io.github.excusemi.pulsesquared.watch.PerWatch.live())
                addProperty("visiting", address in io.github.excusemi.pulsesquared.watch.PerWatch.visitingFlow.value)
                addProperty("focused", s === manager.currentSession.value)
            })
        }
    }

    private fun wakeNow(app: Context): JsonObject {
        val now = ZonedDateTime.now()
        val i = WakeUpRuntime.inputs(app, now)
        val occ = WakePlanner.occurrences(now, i.alarms, i.oneOffs, i.free, i.appts, days = 7).take(12)
        val near = WakePlanner.occurrences(now.minus(WatchAlarmMapper.BACKUP), i.alarms, i.oneOffs, i.free, i.appts, days = 3)
        val store = WakeUpStore(app)
        val want = WakeUpRuntime.watchWant(store, now, near, i.alarms.isNotEmpty())
        return wake(i.alarms, i.oneOffs, occ, SmartAlarmRunner.state(app), want).apply {
            addProperty("state", WakeUpRuntime.controller(app).state.value.toString())
            addProperty("awake", store.awake?.toString())
            addProperty("skips", io.github.excusemi.pulsesquared.wakeup.AlarmSkip.encode(store.skips()))
            addProperty("free", i.free.toString()); addProperty("appointments", i.appts.size)
            addProperty("phoneSettings", store.load().let { it.copy(sound = it.sound?.let { "set" }, soundFile = it.soundFile?.let { "set" }, soundFolder = it.soundFolder?.let { "set" }) }.toString())
            add("lastMornings", JsonArray().apply { store.history().takeLast(5).forEach { r -> add("${r.alarm} up ${r.up ?: "-"}") } })
        }
    }

    /** Every catalog setting: phone ones always, the watch's when it is connected (read once per code, as the screens do). */
    private suspend fun settings(app: Context): JsonObject {
        val e = EntryPointAccessors.fromApplication(app, SmartAlarmRunner.WatchEntry::class.java)
        val connected = SmartAlarmRunner.live != null
        val caps = io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(e.features())
        val wanted = SettingsCatalog.ALL.filter { s -> s.source is Source.Phone || (connected && io.github.excusemi.pulsesquared.catalog.available(s, caps)) }
        val values = withTimeoutOrNull(90_000) { e.catalog().read(wanted) }
        return JsonObject().apply {
            addProperty("watchRead", connected && values != null)
            val logShared = io.github.excusemi.pulsesquared.logupload.LogUpload.sharing(app).log
            add("values", JsonObject().apply { SettingsCatalog.ALL.forEach { s ->
                if (s in wanted) { if (RemotePrivacy.settingShown(s.id, logShared)) add(s.id, value(values?.get(s.id))) else addProperty(s.id, RemotePrivacy.NOT_SHARED) }
            } })
            if (!connected) addProperty("note", "watch not connected: only the phone's settings")
        }
    }

    private fun plugins(app: Context): JsonArray = JsonArray().apply {
        val hub = WakeUpRuntime.hub(app) ?: return@apply
        val paused = hub.paused.value
        hub.runtime.ids().sorted().forEach { id ->
            add(JsonObject().apply {
                addProperty("id", id); addProperty("name", hub.nameOf(id)); addProperty("on", hub.isOn(id))
                addProperty("state", hub.describe(hub.runtime.state(id))); addProperty("paused", id in paused)
                add("missing", JsonArray().apply { hub.missingPermissions(id).forEach { add(it.toString()) } })
            })
        }
        // The JS plugins live in the runtime: their own lines, with whether plugin_on may turn them on (approved once).
        io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.userPluginStates().forEach { p ->
            add(JsonObject().apply {
                addProperty("id", p.id); addProperty("name", p.name); addProperty("on", p.on); addProperty("js", true)
                addProperty("state", p.note ?: if (p.running) "on" else "off"); addProperty("approved", p.seen)
            })
        }
    }

    private fun permissions(app: Context): JsonObject = JsonObject().apply {
        addProperty("exactAlarm", WakeUpRuntime.canSchedule(app))
        addProperty("fullScreenIntent", if (Build.VERSION.SDK_INT >= 34) app.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() else true)
        addProperty("notifications", androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled())
        addProperty("ignoresBatteryOptimisation", app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName))
        addProperty("activityRecognition", Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(app, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED)
        addProperty("stepsProof", WakeUpRuntime.canCountSteps(app))
        // A phone call on the watch: its ringing, its number, the name from the contacts.
        listOf("phoneState" to Manifest.permission.READ_PHONE_STATE, "callLog" to Manifest.permission.READ_CALL_LOG, "contacts" to Manifest.permission.READ_CONTACTS)
            .forEach { (name, p) -> addProperty(name, ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED) }
        // Every row of the Permissions page, the same list: GRANTED, MISSING (needed by something on) or NOT_NEEDED.
        val rows = io.github.excusemi.pulsesquared.permissions.AppPermissions.read(app)
        add("page", JsonObject().apply { rows.forEach { addProperty(it.permission.name, it.state.name) } })
        addProperty("attention", io.github.excusemi.pulsesquared.permissions.AppPermissions.attention(rows))
    }
}
