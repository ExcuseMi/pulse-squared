package io.github.excusemi.pulsesquared.conditions

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * The "When" rules that switch a watch setting, per watch ([WhenStore]): each check takes the live snapshot of the
 * watch ([LiveConditions]), asks [RuleRunner] and writes a switch to the connected watch, or keeps it in the setting
 * queue for a watch that is away (written at its next connection). Checks every 15 minutes ([WhenWorker]), at each
 * time-window edge while the app runs, when the watch connects and when a phone fact changes. The person's change of
 * the setting holds until the rule's value changes; while a rule is on, a plugin may not write the setting.
 */
object WhenRunner {
    /** The watch setting each feature switches (catalog id = coded key). */
    val TARGETS: Map<WhenFeature, String> = linkedMapOf(WhenFeature.STEP_REMINDER to "step_reminder", WhenFeature.HOURLY_SIGNAL to "hourly_signal")

    const val ACTOR = "Automatically"
    /** The reason on the app's own writes: a change with it is never the person's. */
    const val REASON = "when rule"

    fun featureOf(key: String): WhenFeature? = TARGETS.entries.firstOrNull { it.value == key }?.key

    /** The settings a rule that is on switches on [watch] (the hourly signal by its rule): no While routine sets these. */
    fun ownedKeys(context: Context, watch: String): Set<String> =
        TARGETS.filter { (f, _) -> runCatching { on(context, watch, f) }.getOrDefault(false) }.values.toSet()

    /** The feature's name in the App log. */
    fun label(f: WhenFeature): String = f.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

    @Volatile private var app: Context? = null
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timer: Job? = null
    private val actor = Actor.app(ACTOR)

    fun store(context: Context) = WhenStore(AppStores.watchStore(context.applicationContext))

    /** The step reminder's value rules of [watch] ([StepReminderRules]). */
    fun stepReminderRules(context: Context, watch: String): ValueRules<Boolean> =
        StepReminderRules.rules(AppStores.watchStore(context.applicationContext), watch) { AppLog.log(LogSource.App, it) }

    /** Whether the rules of [f] run on [watch]: the step reminder's value rules, else the feature's "When" switch. */
    fun on(context: Context, watch: String, f: WhenFeature): Boolean {
        // Moved into its routine ("Step reminder", "Hourly signal"): the routine sets it now, this rule never again.
        movedAs(f)?.let { if (moved(context, watch, it)) return false }
        return if (f == WhenFeature.STEP_REMINDER) StepReminderRules.active(stepReminderRules(context, watch)) else store(context).choice(watch, f).on
    }

    /** The routine a feature of these rules moved into, else null. */
    private fun movedAs(f: WhenFeature): String? = when (f) {
        WhenFeature.STEP_REMINDER -> io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.STEP.id
        WhenFeature.HOURLY_SIGNAL -> io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.HOURLY.id
        else -> null
    }

    /** Whether [what] moved into its routine on [watch] ([io.github.excusemi.pulsesquared.routines.WhileStore.movedAway]). */
    fun moved(context: Context, watch: String, what: String): Boolean =
        runCatching { io.github.excusemi.pulsesquared.routines.WhileStore(AppStores.watchStore(context.applicationContext)).movedAway(watch, what) }.getOrDefault(false)

    private fun soundDue(context: Context, ws: io.github.excusemi.pulsesquared.watch.WatchStore, watch: String): Boolean =
        WatchSound.due(ws, watch) && !moved(context, watch, io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.SOUND.id)

    private fun catalog(context: Context): CatalogStore = EntryPointAccessors.fromApplication(context.applicationContext, SmartAlarmRunner.WatchEntry::class.java).catalog()

    /** The watches the rules may be on for: every paired one and the one the app shows. */
    fun watches(context: Context): List<String> =
        runCatching {
            // Never a watch the app does not support (its routines do not run), also as the last one shown.
            val (ok, other) = LocalDataStorage.getDeviceAddresses(context).partition { io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(context, it) }
            val others = other.map(WatchIds::of).toSet()
            (ok.map(WatchIds::of) + CurrentWatch.keyOrLast(context)).filter { it.isNotBlank() && it !in others }.distinct()
        }.getOrDefault(emptyList())

    private fun anyOn(context: Context): Boolean = runCatching {
        val ws = AppStores.watchStore(context)
        watches(context).any { w -> TARGETS.keys.any { on(context, w, it) } || soundDue(context, ws, w) }
    }.getOrDefault(false)

    /** At the app's start: the job, the facts and the person's changes it follows, and the warning on a JS plugin's page. */
    fun install(context: Context) {
        val c = context.applicationContext
        app = c
        WhenWorker.schedule(c, anyOn(c))
        JsRuntimePlugin.addSettingOwner(SettingOwner { keys -> conflict(c, keys) })
        scope.launch {
            Events.live.collect { e ->
                runCatching {
                    // A phone fact (WhenFacts) changes a rule's value: each one checks at once.
                    when {
                        e.kind == EventKind.WATCH_SETTING_CHANGED -> seen(c, e)
                        e.kind in WhenFacts.KINDS -> check(c)
                        else -> Unit
                    }
                }.onFailure { Timber.w(it, "Automatically: an event was not followed") }
            }
        }
        // A provider's facts (debounced: a burst is one check).
        scope.launch {
            WhenFacts.changes.collect { e -> if (e.kind == EventKind.CONDITION_CHANGED) runCatching { check(c) }.onFailure { Timber.w(it, "Automatically: a fact was not followed") } }
        }
        tick(c)
        scope.launch { runCatching { logRules(c) } }
    }

    /**
     * The person's choice for [f] on [watch]: kept, logged and checked at once. A new rule starts afresh.
     * [ruleScope]: the rule of one calendar (a gate feature), [scopeName] its name for the log.
     */
    fun choose(context: Context, watch: String, f: WhenFeature, choice: WhenChoice, ruleScope: String? = null, scopeName: String? = null,
        /** The choice of a rule never set, as its page shows it (a phone app's own rule: off); null: the feature's default. */
        fallback: WhenChoice? = null) {
        val c = context.applicationContext
        val st = store(c)
        val before = fallback?.let { st.saved(watch, f, ruleScope) ?: it } ?: st.choice(watch, f, ruleScope)
        if (before == choice) return
        st.saveChoice(watch, f, choice, ruleScope)
        // A rule may now use a provider's fact (or no longer): the providers follow (the weather fetches only when used).
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
        // A gate's rule decides when the feature's message goes out: its own runner checks again.
        if (f.gate) {
            AppLog.log(LogSource.App, "${label(f)} ($watch${(scopeName ?: ruleScope)?.let { ", $it" } ?: ""}): sent when the rule ${choice.preset ?: "custom"} holds:${choice.rule(f)?.let(::describe) ?: "no rule"}")
            io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersRunner.changed(c, "rule")
            return
        }
        if (!choice.on || before.rule(f) != choice.rule(f)) st.clearState(watch, f)
        AppLog.log(LogSource.App, "${label(f)} ($watch): " + if (!choice.on) "automatically off, the setting stays as it is"
            else "automatically by ${choice.preset ?: "a custom rule"}: ${choice.rule(f)?.let(::describe) ?: "no rule"}")
        WhenWorker.schedule(c, anyOn(c))
        scope.launch { check(c) }
        tick(c)
    }

    /**
     * The step reminder's rules of [watch] changed ([r]): kept and logged, the state starts afresh so the watch gets
     * what they want now, then the job set and a check.
     */
    fun stepReminderChanged(context: Context, watch: String, r: ValueRules<Boolean>) {
        val c = context.applicationContext
        if (app == null) app = c
        StepReminderRules.save(AppStores.watchStore(c), watch, r)
        store(c).clearState(watch, WhenFeature.STEP_REMINDER)
        AppLog.log(LogSource.App, "Step reminder ($watch): " + if (StepReminderRules.active(r)) "rules ${StepReminderRules.describe(r)}"
            else "no rules, set by hand (${StepReminderRules.name(r.otherwise)})")
        WhenWorker.schedule(c, anyOn(c))
        scope.launch { check(c) }
        tick(c)
    }

    /** The watch sound rules were turned on or changed: the job set and a check now. */
    fun soundChanged(context: Context) {
        val c = context.applicationContext
        if (app == null) app = c
        WhenWorker.schedule(c, anyOn(c))
        scope.launch { check(c) }
    }

    /** A rule's conditions in plain English for the App log. */
    fun describe(r: Rule): String = if (r.empty) "no conditions"
        else r.groups.filter { it.isNotEmpty() }.joinToString("; or ") { Reason(ReasonKind.MET, it).logText(true).removePrefix("on: ") }

    /** After a connection: the watch gets what its rules want now. */
    suspend fun connected(context: Context) = check(context)

    /** Every rule of every watch: the connected watches written, the others' switches kept for their next connection. */
    suspend fun check(context: Context) {
        val c = context.applicationContext
        if (app == null) app = c
        if (!anyOn(c)) return
        val done = java.util.Collections.synchronizedSet(HashSet<String>())
        PerWatch.eachLive {
            val w = CurrentWatch.key()
            if (w.isNotBlank() && SmartAlarmRunner.live != null) { done += w; checkWatch(c, w, live = true); checkSound(c, w) }
        }
        for (w in watches(c) - done) checkWatch(c, w, live = false)
    }

    private suspend fun checkWatch(c: Context, w: String, live: Boolean) = lock.withLock {
        val st = store(c)
        for ((f, id) in TARGETS) runCatching {
            val setting = SettingsCatalog.find(id) ?: return@runCatching
            val step = if (f == WhenFeature.STEP_REMINDER) {
                // Value rules: the first that holds, else Otherwise (the value set by hand).
                val rules = stepReminderRules(c, w)
                if (!StepReminderRules.active(rules)) return@runCatching
                val e = StepReminderRules.evaluation(ValueRulesEval.pick(rules, LiveConditions(c, w).snapshot()))
                RuleRunner.step(e, st.state(w, f), System.currentTimeMillis())
            } else {
                val choice = st.choice(w, f)
                if (!choice.on) return@runCatching
                val rule = choice.rule(f) ?: return@runCatching
                RuleRunner.step(rule, LiveConditions(c, w).snapshot(), st.state(w, f), System.currentTimeMillis())
            }
            // Inside the night window a write is refused, never kept: the state stays, so the check after the night decides again.
            if (step.write != null) io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(setOf(id), w)?.let { why ->
                io.github.excusemi.pulsesquared.catalog.NightRefusals.refused(w, id, why)
                return@runCatching
            }
            st.saveState(w, f, step.state)
            step.log?.let { AppLog.log(LogSource.App, "${label(f)} ($w): $it") }
            val v = step.write ?: return@runCatching
            val catalog = catalog(c)
            if (!live) {
                catalog.queue.keepFor(w, setting, v)
                AppLog.log(LogSource.App, "${label(f)} ($w): ${if (v) "on" else "off"} at the next connection, the watch is away")
                return@runCatching
            }
            val out = catalog.writeForApp(setting, v, actor, REASON)
            when {
                out == WriteOutcome.Done -> catalog.queue.clearFor(w, id)
                // The watch asks not to be changed: it waits in the queue and goes out when the watch allows it.
                out == WriteOutcome.Waiting -> Unit
                out is WriteOutcome.Failed && SettingReasons.onLink(out.reason) -> {
                    catalog.queue.keepFor(w, setting, v)
                    AppLog.log(LogSource.App, "${label(f)} ($w): not written (${out.reason}), kept for the next connection")
                }
                else -> AppLog.failure(LogSource.App, "${label(f)} ($w): the watch did not take ${if (v) "on" else "off"} (${(out as? WriteOutcome.Failed)?.reason})")
            }
        }.onFailure { Timber.w(it, "Automatically: ${f.name} not checked") }
    }

    /**
     * The watch's sound and vibration rules ([WatchSound]) on the connected watch [w]: read and written only when their
     * value changes; a write that fails keeps the state, so the next check tries again. A watch that is away waits.
     */
    private suspend fun checkSound(c: Context, w: String) = lock.withLock {
        runCatching {
            val ws = AppStores.watchStore(c)
            // Moved into the routine "Watch sound": the routine keeps it now.
            if (!soundDue(c, ws, w)) return@runCatching
            val catalog = catalog(c)
            val settings = WatchSound.SETTINGS.mapNotNull { SettingsCatalog.find(it) }
            WatchSound.check(ws, w, LiveConditions(c, w).snapshot(), object : SoundWatch {
                override suspend fun read() = catalog.read(settings)
                override fun waiting() = catalog.queue.of(w).filterKeys { it in WatchSound.SETTINGS }.mapValues { it.value.value }
                override suspend fun write(id: String, value: String) =
                    SettingsCatalog.find(id)?.let { catalog.writeForApp(it, value, actor, REASON) } ?: WriteOutcome.Failed(SettingReasons.UNKNOWN_SETTING)
                override fun written(id: String) = catalog.queue.clearFor(w, id)
            }, { AppLog.log(LogSource.App, it) }, { AppLog.failure(LogSource.App, it) })
        }.onFailure { Timber.w(it, "Automatically: watch sound not checked") }
    }

    /** A change of a rule's setting that the rule did not make: the person's, which holds until the rule's value changes. */
    private fun seen(c: Context, e: Event) {
        if (e.reason == REASON) return
        if (e.fields[EventText.CHANGE]?.value == EventText.Change.FIRST.name) return
        val w = e.watch?.takeIf { it.isNotBlank() } ?: return
        for ((f, id) in TARGETS) {
            val v = e.fields[id]?.value as? Boolean ?: continue
            val st = store(c)
            if (!on(c, w, f)) continue
            val waiting = runCatching { catalog(c).queue.of(w)[id]?.value as? Boolean }.getOrNull()
            val before = st.state(w, f)
            // The step reminder set by hand while no rule holds: the person's value is Otherwise from now on.
            if (f == WhenFeature.STEP_REMINDER && (waiting == null || waiting == v)) {
                val rules = stepReminderRules(c, w)
                val pick = runCatching { ValueRulesEval.pick(rules, LiveConditions(c, w).snapshot()) }.getOrNull()
                if (pick != null && pick.otherwise) {
                    if (rules.otherwise != v) {
                        StepReminderRules.save(AppStores.watchStore(c), w, rules.copy(otherwise = v))
                        AppLog.log(LogSource.App, "${label(f)} ($w): set ${if (v) "on" else "off"} by hand while no rule holds, Otherwise is ${if (v) "on" else "off"} now")
                    }
                    st.saveState(w, f, before.copy(value = v, switchedAt = e.createdAt, hold = null, waitUntil = null))
                    continue
                }
            }
            val held = RuleRunner.manual(before, v, waiting, e.createdAt) ?: continue
            st.saveState(w, f, held)
            AppLog.log(LogSource.App, "${label(f)} ($w): your change to ${if (v) "on" else "off"} holds until the rule changes (now ${before.reason ?: "not checked yet"})")
        }
    }

    /**
     * A JS plugin's write of [keys] to [watch]: the reason it is refused while a rule owns one of them (logged), else
     * null.
     */
    fun refusal(watch: String, keys: Collection<String>): String? {
        val c = app ?: return null
        val owned = keys.mapNotNull(::featureOf).filter { f ->
            runCatching { RuleRunner.refusesPlugin(RuleRunner.owner(on(c, watch, f), emptyList())) }.getOrDefault(false)
        }
        if (owned.isEmpty()) return null
        val names = owned.joinToString(" and ") { label(it).lowercase() }
        AppLog.log(LogSource.App, "Automatically: a plugin's write of ${keys.joinToString()} to $watch refused, the $names is set by its rule")
        return "the $names is set by its rule (Automatically) in the app"
    }

    /** The warning on a JS plugin's page that may write a setting a rule owns on some watch. */
    private fun conflict(c: Context, keys: Set<String>): String? = runCatching {
        val owned = keys.mapNotNull(::featureOf).filter { f -> watches(c).any { on(c, it, f) } }
        if (owned.isEmpty()) null else c.getString(io.github.excusemi.pulsesquared.R.string.when_conflict, owned.joinToString { label(it).lowercase() })
    }.getOrNull()

    /**
     * Remote help's "rules" part: per watch, each feature whose rule was ever set, with its rule, whether it is on,
     * who owns the setting, the value now and why, a hold of the person's change, a switch waiting for the dwell or
     * for the watch.
     */
    fun stateJson(context: Context): com.google.gson.JsonObject = com.google.gson.JsonObject().apply {
        val c = context.applicationContext
        val st = store(c)
        val queue = runCatching { catalog(c).queue }.getOrNull()
        for (w in watches(c)) {
            val features = com.google.gson.JsonObject()
            for ((f, id) in TARGETS) {
                val state = st.state(w, f)
                val writers = runCatching { JsRuntimePlugin.settingWriters(setOf(id)) }.getOrDefault(emptyList())
                if (f == WhenFeature.STEP_REMINDER) {
                    val rules = stepReminderRules(c, w)
                    val on = StepReminderRules.active(rules)
                    if (!on && state == RuleState()) continue
                    features.add(f.name.lowercase(), ruleJson(f, WhenChoice(on = on), state, RuleRunner.owner(on, writers), queue?.of(w)?.get(id)?.value).apply {
                        addProperty("rule", "value rules")
                        addProperty("conditions", StepReminderRules.describe(rules))
                    })
                    continue
                }
                val choice = st.choice(w, f)
                if (choice == WhenChoice() && state == RuleState()) continue
                features.add(f.name.lowercase(), ruleJson(f, choice, state, RuleRunner.owner(choice.on, writers), queue?.of(w)?.get(id)?.value))
            }
            if (features.size() > 0) add(w, features)
        }
    }

    /** One feature's rule as Remote help shows it. Pure. */
    fun ruleJson(f: WhenFeature, choice: WhenChoice, state: RuleState, owner: Owner, waiting: Any?): com.google.gson.JsonObject = com.google.gson.JsonObject().apply {
        addProperty("setting", TARGETS[f])
        addProperty("on", choice.on)
        addProperty("rule", choice.preset ?: "custom")
        addProperty("conditions", choice.rule(f)?.let(::describe))
        addProperty("owner", owner.name.lowercase())
        addProperty("value", state.value)
        addProperty("ruleValue", state.evaluated)
        addProperty("reason", state.reason)
        addProperty("switchedAt", state.switchedAt?.let { java.time.Instant.ofEpochMilli(it).toString() })
        add("hold", state.hold?.let { h ->
            com.google.gson.JsonObject().apply {
                addProperty("value", h.value); addProperty("ruleValueThen", h.ruleValue); addProperty("at", java.time.Instant.ofEpochMilli(h.at).toString())
            }
        } ?: com.google.gson.JsonNull.INSTANCE)
        addProperty("dwellUntil", state.waitUntil?.let { java.time.Instant.ofEpochMilli(it).toString() })
        add("waitingForWatch", when (waiting) { is Boolean -> com.google.gson.JsonPrimitive(waiting); else -> com.google.gson.JsonNull.INSTANCE })
    }

    /** One App log line of the rules that are on (at the start), so a value can be explained from the log. */
    private fun logRules(c: Context) {
        val st = store(c)
        val on = watches(c).flatMap { w ->
            TARGETS.keys.mapNotNull { f ->
                if (!on(c, w, f)) return@mapNotNull null
                val by = if (f == WhenFeature.STEP_REMINDER) "rules" else st.choice(w, f).preset ?: "custom"
                val s = st.state(w, f)
                "${label(f).lowercase()} ($w) by $by: ${s.value?.let { if (it) "on" else "off" } ?: "not set yet"}" +
                    (s.reason?.let { ", $it" } ?: "") + (if (s.hold != null) ", your change holds" else "")
            }
        }
        if (on.isNotEmpty()) AppLog.log(LogSource.App, "Automatically: " + on.joinToString("; "))
    }

    /** While the app runs: a check at the next time-window edge or dwell end (at most 15 minutes away). */
    private fun tick(c: Context) {
        timer?.cancel()
        if (!anyOn(c)) return
        timer = scope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                val next = runCatching { nextCheck(c, now) }.getOrNull() ?: (now + WhenWorker.EVERY_MS)
                delay((next - now).coerceIn(30_000L, WhenWorker.EVERY_MS))
                check(c)
                if (!anyOn(c)) break
            }
        }
    }

    private fun nextCheck(c: Context, now: Long): Long? {
        val st = store(c)
        val local = java.time.LocalDateTime.now()
        return watches(c).flatMap { w ->
            TARGETS.keys.mapNotNull { f ->
                val next = if (f == WhenFeature.STEP_REMINDER) {
                    val rules = stepReminderRules(c, w)
                    if (!StepReminderRules.active(rules)) return@mapNotNull null
                    ValueRulesEval.nextEdge(rules, local)
                } else {
                    val choice = st.choice(w, f)
                    if (!choice.on) return@mapNotNull null
                    choice.rule(f)?.let { RuleRunner.nextEdge(it, local) }
                }
                val edge = next?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
                listOfNotNull(edge, st.state(w, f).waitUntil).filter { it > now }.minOrNull()
            }
        }.minOrNull()
    }
}

/** [WhenRunner.check] every 15 minutes (Android's shortest), only while a rule is on. */
class WhenWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WhenRunner.check(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "when-rules"
        const val EVERY_MS = 15 * 60_000L

        fun schedule(context: Context, on: Boolean) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                if (!on) { wm.cancelUniqueWork(NAME); return }
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<WhenWorker>(15, TimeUnit.MINUTES).build())
            }.onFailure { Timber.w(it, "When rules job could not be set") }
        }
    }
}
