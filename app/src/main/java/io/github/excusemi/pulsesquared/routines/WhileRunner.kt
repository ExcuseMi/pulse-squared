package io.github.excusemi.pulsesquared.routines

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autolight.AutoLightControls
import io.github.excusemi.pulsesquared.autolight.AutoLightRunner
import io.github.excusemi.pulsesquared.autolight.Place
import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.SunAt
import io.github.excusemi.pulsesquared.conditions.WhenFacts
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.routine.live.RoutineWork
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.session.ScreenWatch
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The Android side of the While routines ([WhileResolver]): checks every routine that is on for the connected watch at
 * each change of a phone fact or a condition, at the next clock edge, every 15 minutes ([WhileWorker]) and when the
 * watch connects; writes only what differs through the catalog (its checks, the queue that waits for the watch).
 */
object WhileRunner {
    private val turns = SharedTurns()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("setting routines"))
    @Volatile private var timer: Job? = null
    /** What was said once per routine (a guard, a clash, a change by hand), so a check every minute says it once. */
    private val said = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun store(c: Context) = WhileStore(AppStores.watchStore(c.applicationContext))

    /** The label of a routine in the App log: the moved light keeps its own, so existing greps and Remote help stay valid. */
    fun label(r: WhileRoutine, watch: String): String = when (r.id) {
        WhileRoutine.LIGHT -> "Auto light after dark"
        WhileRoutine.FACE -> "Automatic watch face"
        // The heart rate sensor, the watch sound, the step reminder and the hourly signal keep theirs too.
        else -> SubjectRoutines.Subject.of(r.id)?.let { SubjectRoutines.label(it, watch) } ?: "Routine \"${r.name}\" [$watch]"
    }

    /** The watches the app knows (paired and the one shown). */
    fun watches(c: Context): List<String> =
        runCatching {
            // Never a watch the app does not support (its routines do not run), also as the last one shown.
            val (ok, other) = LocalDataStorage.getDeviceAddresses(c).partition { io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(c, it) }
            val others = other.map(WatchIds::of).toSet()
            (ok.map(WatchIds::of) + ScreenWatch.key()).filter { it.isNotBlank() && it !in others }.distinct()
        }.getOrDefault(emptyList())

    private fun anyOn(c: Context): Boolean = runCatching { watches(c).any { w -> store(c).all(w).any { it.on } } }.getOrDefault(false)

    /** At the app's start: the job, the facts it follows, and the warning on a JS plugin's page. */
    fun install(context: Context) {
        val c = context.applicationContext
        scope.launch {
            WhileWorker.schedule(c, anyOn(c))
            follow(c)
            tick(c)
        }
        JsRuntimePlugin.addSettingOwner(SettingOwner { keys ->
            runCatching {
                val owners = WhileRules.owners(store(c).all(ScreenWatch.key()))
                keys.firstNotNullOfOrNull { k -> (owners[k] ?: owners["classic_$k"])?.let { c.getString(R.string.wr_set_by, RoutineNames.shown(it, c.resources)) } }
            }.getOrNull()
        })
    }

    private var facts: Job? = null

    /** The facts are followed while a routine is on, on any watch. A check that runs when the last goes off is finished. */
    @Synchronized
    private fun follow(c: Context) {
        if (!anyOn(c)) { facts?.cancel(); facts = null; return }
        if (facts?.isActive == true) return
        facts = RoutineWork.track("setting routines", scope.launch {
            launch {
                Events.live.collect { e ->
                    if (e.kind in WhenFacts.KINDS || e.kind == EventKind.SLEEP_STARTED || e.kind == EventKind.SLEEP_STOPPED) withContext(NonCancellable) { runCatching { check(c) } }
                }
            }
            launch {
                WhenFacts.changes.collect { e -> if (e.kind == EventKind.CONDITION_CHANGED) withContext(NonCancellable) { runCatching { check(c) } } }
            }
            // Each health read, once it is in the history: "only when worn" follows the read that shows the watch worn (the
            // check at the link ran before the read's heart rate and steps were stored).
            io.github.excusemi.pulsesquared.ui.health.H5600Session.storedCount.drop(1).collect {
                withContext(NonCancellable) { runCatching { io.github.excusemi.pulsesquared.history.HistoryStore.settled(); check(c) } }
            }
        })
    }

    /**
     * A watch connected and its id is settled: one paired again brings its kept routines back, which no start or change
     * told. Does nothing while what runs fits them.
     */
    fun watchKnown(context: Context) {
        val c = context.applicationContext
        val on = anyOn(c)
        val fits = if (on) facts?.isActive == true && timer?.isActive == true else facts == null
        if (!fits) {
            WhileWorker.schedule(c, on)
            follow(c)
            tick(c)
        }
        io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.watchKnown(c)
    }

    /** The routines of [watch] changed (the person, a template): kept already; the job, the facts and a check follow. */
    fun changed(context: Context, watch: String, what: String) {
        val c = context.applicationContext
        AppLog.log(LogSource.App, what)
        said.keys.removeAll { it.startsWith("$watch/") }
        lastRead.keys.removeAll { it.startsWith("$watch/") }
        WhileWorker.schedule(c, anyOn(c))
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
        // The face's routine runs through the face's own runner (its facts, the pin, faces that cannot be shown now).
        runCatching { io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.routineChanged(c, watch) }
        follow(c)
        scope.launch { check(c) }
        tick(c)
    }

    /** A backup brought its routines and rules, on any watch: what they need starts now, not at the app's next start. */
    fun restored(context: Context) {
        val c = context.applicationContext
        said.clear()
        lastRead.clear()
        WhileWorker.schedule(c, anyOn(c))
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
        watches(c).forEach { w -> runCatching { io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.routineChanged(c, w) } }
        follow(c)
        scope.launch { check(c) }
        tick(c)
    }

    /** Tests: nothing runs any more, a step under way has ended. */
    internal fun resetForTest() { scope.coroutineContext.cancelChildren(); kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(5_000) { scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() } } }; facts = null; timer = null; said.clear(); lastRead.clear() }

    /**
     * One check of every connected watch's routines, started after this call. Safe to call often: those who ask while a
     * check waits for its turn share it ([SharedTurns]).
     */
    suspend fun check(context: Context): Unit = PerWatch.eachLive { address -> checkOne(context.applicationContext, address) }

    /** Per watch and routine: when its check last read the watch, in this process ([WhileResolver.readsWatch]). */
    private val lastRead = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun once(key: String, value: String, line: String) {
        if (said.put(key, value) != value) AppLog.log(LogSource.App, line)
    }

    private suspend fun checkOne(c: Context, address: String?): Unit = turns.run(address.orEmpty()) {
        runCatching {
            val watch = (address?.let(WatchIds::of) ?: ScreenWatch.key()).ifBlank { return@runCatching }
            val st = store(c)
            val all = st.all(watch)
            if (all.none { it.on }) return@runCatching
            // Routines run at night too ("while asleep" ones included): only the sleep-hours settings wait until the
            // night is read (the catalog holds them, [io.github.excusemi.pulsesquared.catalog.CatalogStore.writeAllForApp]).
            if (SmartAlarmRunner.live.isNullOrBlank()) {
                all.filter { it.on }.forEach { r -> once("$watch/${r.id}/guard", "NO_WATCH", "${label(r, watch)}: ${WhileGuard.NO_WATCH.log}") }
                return@runCatching
            }
            val entry = c.appEntry()
            // Inside this watch's work: its own capabilities, not those of the watch opened on screen.
            val caps = watchCapabilities(entry.features())
            val owners = WhileRules.owners(all)
            // A setting a "When" rule switches (the hourly signal): its rule keeps it, no routine writes it.
            val ruled = io.github.excusemi.pulsesquared.conditions.WhenRunner.ownedKeys(c, watch)
            val ctx = CondContext(capabilities = caps)
            all.filter { it.on }.forEach { r ->
                val label = label(r, watch)
                // One routine per setting: the first one keeps it; this one does nothing until that changes.
                r.sets.firstOrNull { owners[it]?.id != r.id }?.let { s ->
                    once("$watch/${r.id}/guard", "CLASH", "$label: off, ${SettingValue.logName(s)} is set by \"${owners[s]?.name}\" (one routine per setting)")
                    return@forEach
                }
                // The face and its item: by the face's own runner (its facts, the pin, faces not usable now). The
                // routine's other settings here, at the case the face's facts give.
                val face = FaceRoutine.isFace(r)
                val (kept, byRule) = WhileRules.runnerSets(r, ruled)
                if (kept.isEmpty() && byRule.isEmpty()) return@forEach
                val visible = { id: String -> SettingsCatalog.find(id)?.takeIf { Present.of(it, ctx).visible } }
                byRule.mapNotNull(visible).takeIf { it.isNotEmpty() }?.let { left ->
                    once("$watch/${r.id}/ruled", left.joinToString { it.id }, "$label: ${left.joinToString { SettingValue.logName(it.id) }} is set by its rule (Automatically), left out")
                }
                val settings = kept.mapNotNull(visible)
                // The face's runner does the face: nothing else here is no "nothing is done".
                if (face && settings.isEmpty()) return@forEach
                val guard = (if (settings.isEmpty()) WhileGuard.NO_SETTING else null) ?: WhileResolver.unfinished(r) ?: placeGuard(c, r) ?: wornGuard(c, r, caps)
                if (guard != null) {
                    // The moved light keeps its words of before.
                    val words = if (guard == WhileGuard.NO_SETTING && r.id == WhileRoutine.LIGHT) "this watch has no auto light setting, nothing is done" else guard.log
                    once("$watch/${r.id}/guard", guard.name, "$label: $words")
                    return@forEach
                }
                said.remove("$watch/${r.id}/guard")
                val snap = if (face) io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.snapshot(c, watch) else snapshot(c, watch)
                runOne(c, entry, watch, r, settings.map { it.id }.toSet(), snap) { wornGuard(c, r, caps) }
            }
        }.onFailure { Timber.w(it, "While routines: check failed") }.isSuccess
    }

    private fun placeGuard(c: Context, r: WhileRoutine): WhileGuard? {
        if (!r.needsPlace) return null
        return when (AutoLightRunner.place(c)) {
            Place.NoPermission -> WhileGuard.NO_PERMISSION
            Place.Unknown -> WhileGuard.NO_LOCATION
            is Place.At -> null
        }
    }

    private fun wornGuard(c: Context, r: WhileRoutine, caps: Set<String>): WhileGuard? =
        if (r.onlyWorn && AutoLightRunner.worn(c, caps) == false) WhileGuard.NOT_WORN else null

    /** The snapshot a routine's cases are read at: the live one, with the sun at the phone's place and Sleep's asleep. */
    fun snapshot(c: Context, watch: String): ConditionsSnapshot {
        val base = runCatching { LiveConditions(c, watch).snapshot() }.getOrElse { ConditionsSnapshot(java.time.LocalDateTime.now()) }
        val sun = (AutoLightRunner.place(c) as? Place.At)?.let { SunAt(it.lat, it.lon) }
        return base.copy(nowMs = System.currentTimeMillis(), sun = sun, asleep = AutoLightRunner.asleep(c), worn = null)
    }

    private suspend fun runOne(c: Context, entry: io.github.excusemi.pulsesquared.di.AppEntryPoint, watch: String, full: WhileRoutine, here: Set<String>, snap: ConditionsSnapshot, worn: () -> WhileGuard?) {
        // The settings this watch has: the others are left out of the check.
        val r = full.copy(sets = full.sets.filter { it in here })
        val st = store(c)
        val last = st.state(watch, r.id)
        val label = label(r, watch)
        val settings = r.sets.mapNotNull(SettingsCatalog::find)
        val catalog = entry.catalog()
        val pick = WhileResolver.pick(r, snap)
        // The case stays and its values are set: the watch is read for it once an hour, and not in the quiet night.
        val readKey = WhileResolver.readKey(watch, r.id, runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.of(PerWatch.acting())?.linkNumber }.getOrNull())
        val nowMs = System.currentTimeMillis()
        val waitingNow = runCatching { catalog.queue.of(watch) }.getOrDefault(emptyMap()).mapValues { SettingValue.encode(it.value.value) }
        if (!WhileResolver.readsWatch(r, pick, last, waitingNow, io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(watch), lastRead[readKey], nowMs)) {
            once("$watch/${r.id}/read", WhileResolver.caseKey(r, pick), "$label: the case stays and its values are set, the watch is read for it once an hour and not in the quiet night")
            return
        }
        lastRead[readKey] = nowMs
        val held = catalog.read(settings).mapValues { (_, v) -> v?.let(SettingValue::encode) }
        // Turned off, changed or removed while the watch was read: this check is of a routine that is no more; a changed one has its own.
        if (st.all(watch).none { it == full }) return
        val decided = WhileResolver.decide(r, pick, held, last)
        // Kept by hand until tomorrow ([HandKeep]): not written; counted as set, so after that it waits for the next case.
        val handKept = decided.writes.keys.filter { HandKeep.kept(c, watch, it) }
        val d = if (handKept.isEmpty()) decided else decided.copy(writes = decided.writes - handKept.toSet())
        if (handKept.isNotEmpty()) once("$watch/${r.id}/handkeep", "${d.key}:$handKept", "$label: ${handKept.joinToString { SettingValue.logName(it) }} kept by hand until tomorrow, not written")
        // Taken off while the watch was read (a health read just before it says so): nothing is written or kept, and the
        // old values of before a reset stay waiting, as when it was off already; worn again, the next check does it.
        if (d.writes.isNotEmpty()) worn()?.let { guard ->
            once("$watch/${r.id}/guard", guard.name, "$label: ${guard.log}")
            return
        }
        if (d.caseChanged) AppLog.log(LogSource.App, "$label: " + WhileResolver.logText(r, pick))
        // A newer case already applies and the watch has its value: an older waiting change of another value (an earlier
        // case's, held for the quiet night) would undo it when it goes out later, so it is dropped.
        val queued = runCatching { catalog.queue.of(watch) }.getOrDefault(emptyMap()).mapValues { SettingValue.encode(it.value.value) }
        WhileResolver.staleWaiting(d, held, queued).takeIf { it.isNotEmpty() }?.let { stale ->
            stale.forEach { catalog.queue.clearFor(watch, it) }
            AppLog.log(LogSource.App, "$label: waiting change dropped, a newer case already applies: " +
                stale.joinToString { "${SettingValue.logName(it)} ${queued[it]} not sent (watch: ${held[it]})" })
        }
        if (d.left.isNotEmpty() && d.writes.isEmpty() && d.caseChanged && pick.otherwise)
            AppLog.log(LogSource.App, "$label: otherwise left as it is (${d.left.joinToString { SettingValue.logName(it) }}), no case holds, nothing written")
        // The case that holds now wants these, whether they are written or the watch has them already: the old value of
        // before a reset of the watch was another case's, so it is not put back.
        d.target.filter { (k, v) -> (d.caseChanged || !last.written[k].equals(v, ignoreCase = true)) && !HandKeep.kept(c, watch, k) }.keys
            .takeIf { it.isNotEmpty() }?.let { io.github.excusemi.pulsesquared.watchreset.WatchResets.own(watch, it) }
        val (byReset, byHand) = d.held.partition { io.github.excusemi.pulsesquared.watchreset.WatchResets.pending(watch, it) }
        if (byHand.isNotEmpty()) once("$watch/${r.id}/hand", "${d.key}:$byHand", "$label: ${byHand.joinToString { SettingValue.logName(it) }} changed by hand, kept until the case changes")
        if (byReset.isNotEmpty()) once("$watch/${r.id}/reset", "${d.key}:$byReset", "$label: ${byReset.joinToString { SettingValue.logName(it) }} reset on the watch, waits for your answer about the reset or the next case")
        // Not set now: failed, refused for now (the pin, the slot's owner) or waiting for the watch (also a sleep-hours
        // setting held until the night is read). None counts as set, so the next check tries again; each is said once per case.
        val failed = LinkedHashSet<String>()
        val notNow = LinkedHashMap<String, String>()
        val waiting = LinkedHashSet<String>()
        // A value the setting does not take (kept before its values narrowed): never written, said once with why.
        val invalid = LinkedHashMap<String, String>()
        val toWrite = ArrayList<Pair<io.github.excusemi.pulsesquared.catalog.CatalogSetting, Any>>()
        d.writes.forEach { (id, raw) ->
            val s = SettingsCatalog.find(id)
            val v = s?.let { SettingValue.decode(it, raw) }
            if (s != null && v == null) SettingValue.problem(s, raw)?.let { invalid[id] = "$raw $it"; return@forEach }
            if (s == null || v == null) { failed += id; return@forEach }
            refusedNow(id, watch)?.let { notNow[id] = it; return@forEach }
            toWrite += s to v
        }
        // As the app itself, by the routine: Activity names it, the queue applies. Settings of one packet (auto light
        // and light duration in 0x13) go out as one write. In the quiet night the sleep-hours settings (0x13, the heart
        // rate measurement) are held until the night is read and sent once after it; the others are written ("night
        // write allowed").
        if (toWrite.isNotEmpty()) catalog.writeAllForApp(toWrite, Actor.routine(r.name), "$label: ${WhileResolver.why(pick)}", holdAtNight = true).forEach { (id, out) ->
            when (out) {
                WriteOutcome.Done -> Unit
                WriteOutcome.Waiting -> waiting += id
                is WriteOutcome.Failed -> failed += id
            }
        }
        if (failed.isNotEmpty()) once("$watch/${r.id}/failed", "${d.key}:$failed", "$label: ${failed.joinToString { SettingValue.logName(it) }} not written, tried again at the next check")
        if (notNow.isNotEmpty()) once("$watch/${r.id}/notnow", "${d.key}:${notNow.keys}",
            "$label: " + notNow.entries.joinToString("; ") { (k, why) -> "${SettingValue.logName(k)} not written now, $why" })
        if (waiting.isNotEmpty()) once("$watch/${r.id}/waiting", "${d.key}:$waiting", "$label: ${waiting.joinToString { SettingValue.logName(it) }} waits for the watch")
        if (invalid.isNotEmpty()) once("$watch/${r.id}/invalid", "${d.key}:$invalid",
            "$label: " + invalid.entries.joinToString("; ") { (k, why) -> "${SettingValue.logName(k)} not written, $why; change it in the routine" })
        val notDone = failed + notNow.keys + waiting + invalid.keys
        val done = d.writes.filterKeys { it !in notDone }
        val line = nowLine(c, r, pick)
        if (done.isNotEmpty()) {
            AppLog.log(LogSource.App, "$label set ${SettingValue.group(done)} (${WhileResolver.why(pick)})")
            say(c, r, done, pick)
        }
        val fresh = done.isNotEmpty() || d.caseChanged || last.line.isBlank()
        // "Last" on the page is the last change: a check that sets nothing keeps its time.
        st.saveState(watch, r.id, WhileResolver.after(d, last, notDone, if (fresh || last.at == 0L) System.currentTimeMillis() else last.at, if (fresh) line else last.line,
            if (fresh) WhileSaid.of(r, pick) else last.said))
    }

    /**
     * Why [id] is not written now, before any request (so Activity gets none at each check): the face pinned, or the
     * Custom face's item filled by another (On the watch). Null: written now.
     */
    private fun refusedNow(id: String, watch: String): String? {
        if (id !in io.github.excusemi.pulsesquared.watchface.FacePin.KEYS) return null
        if (io.github.excusemi.pulsesquared.watchface.FacePin.holds(io.github.excusemi.pulsesquared.watchface.FacePin.until.value, System.currentTimeMillis()))
            return "the watch face is pinned; written when the pin ends"
        val slot = if (id == FaceRoutine.ITEM) io.github.excusemi.pulsesquared.providers.core.ContentSlot.CUSTOM_ITEM else io.github.excusemi.pulsesquared.providers.core.ContentSlot.FACE
        return runCatching {
            io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.writer.directRefusal(
                io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.AUTOFACE, watch, slot)
        }.getOrNull()
    }

    /** "Light on, long (dark)": the values of the case that holds, for the routine's page. */
    private fun nowLine(c: Context, r: WhileRoutine, p: io.github.excusemi.pulsesquared.conditions.Pick<Map<String, String>>): String =
        WhileResolver.describeValues(r, p.index) + " (" + WhileResolver.why(p) + ")"

    /** The Recent line of a change, by the routine (the moved light keeps its lines). */
    private fun say(c: Context, r: WhileRoutine, done: Map<String, String>, p: io.github.excusemi.pulsesquared.conditions.Pick<Map<String, String>>) {
        val text = sayText(c, r, done, p)
        val log = runCatching { sayText(io.github.excusemi.pulsesquared.i18n.AppLanguage.english(c), r, done, p) }.getOrDefault(text)
        Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.routine(r.name), mapOf(EventText.MESSAGE to EventField(text), EventText.LOG to EventField(log)))
    }

    private fun sayText(c: Context, r: WhileRoutine, done: Map<String, String>, p: io.github.excusemi.pulsesquared.conditions.Pick<Map<String, String>>): String {
        val light = done.entries.firstOrNull { it.key.endsWith("auto_light") }
        return if (r.id == WhileRoutine.LIGHT && light != null) c.getString(when {
            light.value == "on" -> R.string.autolight_line_on
            p.held.any { it is io.github.excusemi.pulsesquared.conditions.Condition.Asleep } -> R.string.autolight_line_off_asleep
            else -> R.string.autolight_line_off
        }) else c.getString(R.string.wr_recent_set, RoutineNames.shown(r, c.resources), io.github.excusemi.pulsesquared.ui.routines.RoutineWords(c).titles(done.keys))
    }

    /** Checks again at the next clock edge of any routine's cases (the sun and the rest: every 15 minutes, and at each change). */
    @Synchronized
    private fun tick(c: Context) {
        timer?.cancel()
        if (!anyOn(c)) return
        timer = RoutineWork.track("setting routines clock", scope.launch {
            while (true) {
                val now = java.time.LocalDateTime.now()
                val next = runCatching {
                    val spans = runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.current() }.getOrNull()
                    watches(c).flatMap { w -> store(c).all(w).filter { it.on } }.mapNotNull { WhileResolver.nextEdge(it, now, spans) }.minOrNull()
                }.getOrNull()
                val ms = next?.let { java.time.Duration.between(now, it).toMillis() } ?: WhileWorker.EVERY_MS
                delay(ms.coerceIn(30_000L, WhileWorker.EVERY_MS))
                check(c)
                if (!anyOn(c)) break
            }
        })
    }
}

/** [WhileRunner.check] every 15 minutes (Android's shortest), only while a routine is on. */
class WhileWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WhileRunner.check(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "while-routines"
        const val EVERY_MS = 15 * 60_000L

        fun schedule(context: Context, on: Boolean) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                if (!on) { wm.cancelUniqueWork(NAME); return }
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<WhileWorker>(15, TimeUnit.MINUTES).build())
            }.onFailure { Timber.w(it, "While routines: job could not be set") }
        }
    }
}
