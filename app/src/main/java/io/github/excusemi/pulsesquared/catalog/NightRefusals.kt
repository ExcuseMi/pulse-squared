package io.github.excusemi.pulsesquared.catalog

import android.content.Context
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch

/**
 * The automatic writes the night guard ([NightGuard]) refuses: inside the night window an automatic write of a watch
 * setting or content is not written, not kept and never written later. Each setting says it once per night
 * ([refused]). A routine's change of them is held instead and sent once after the night read
 * ([SettingQueue.holdUntilNightRead]). The person's own change goes.
 */
object NightRefusals {
    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /** "watch/id" to the night it was said for, so each setting says it once per night. */
    private val said = ConcurrentHashMap<String, String>()

    /** "Night guard: auto_light not written, the night window (<why>)", once per setting and night. */
    fun refused(watch: String, id: String, why: String) {
        val night = runCatching { NightGuard.nightNow(watch.ifBlank { null }) }.getOrNull() ?: "?"
        if (said.put("$watch/$id", night) == night) return
        log("Night guard: $id not written, the night window ($why)${if (watch.isBlank()) "" else " [$watch]"}")
    }

    /** Each of [ids] refused ([refused]). */
    fun refused(watch: String, ids: Collection<String>, why: String) = ids.filter { it in NightGuard.guarded }.forEach { refused(watch, it, why) }

    /** Whether the watch with key [watch] keeps a sleep record; true while its model is not known or no watch is named. */
    private fun keepsNights(app: Context, watch: String?): Boolean = runCatching {
        val key = watch?.ifBlank { null } ?: return true
        val live = io.github.excusemi.pulsesquared.watch.PerWatch.live().firstOrNull { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == key }
            ?.let { io.github.excusemi.pulsesquared.data.repository.Watches.of(it)?.info?.name }?.takeIf { it.isNotBlank() }
        val name = live ?: io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(app), key)["name"]
        if (name.isNullOrBlank()) true else io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(org.avmedia.gshockapi.driver.Keys.SLEEP, name)
    }.getOrDefault(true)

    /** For tests: nothing was said. */
    fun clear() = said.clear()

    // ---- The app ----

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    @Volatile private var started = false

    /** The first check after the app's start. */
    private const val FIRST_CHECK_MS = 20_000L

    /**
     * At the app's start: the guard covers every watch setting and lifts once the night is read, and every 2 minutes (and after each health read) the quiet night is checked.
     */
    fun install(context: Context) {
        val app = context.applicationContext
        // The night whose quiet night is over, per watch: kept across restarts so it never starts again that morning.
        // Set before the guard is on, so its first check reads the kept one.
        val local = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(app)
        NightGuard.overStore = Pair({ k: String -> local.get("quiet_night_over_$k") }, { k: String, v: String -> local.put("quiet_night_over_$k", v) })
        NightGuard.install { watch -> io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(app, watch) }
        // Only a watch that keeps a sleep record has a quiet night; an unknown model is taken as one that does.
        NightGuard.keepsNights = { watch -> keepsNights(app, watch) }
        // The automatic sleep hours start the watch's block early: the app's own night starts at the usual bedtime.
        val auto = io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Store.of(app)
        NightGuard.ownNight = { watch -> watch?.takeIf { it.isNotBlank() }?.let(auto::own) }
        // The phone's side of the quiet night: asleep since (it may start it before the window) and the wake-up.
        NightGuard.phoneAsleepSince = {
            val sleep = io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED
            if (io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow() != true) null
            else (io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.latest(sleep)?.takeIf { it.kind == sleep }?.createdAt
                ?: io.github.excusemi.pulsesquared.phoneevents.SleepKeep.saved()?.at)?.let(NightGuard::local)
        }
        NightGuard.phoneWokeAt = { io.github.excusemi.pulsesquared.utils.QuietNight.wokeAt()?.let(NightGuard::local) }
        // A quiet night over since the last check is said before the next write is judged, not up to 2 minutes later.
        NightGuard.catchUp = { watch -> io.github.excusemi.pulsesquared.utils.QuietNight.catchUp(app, watch) }
        if (started) return
        started = true
        scope.launch {
            // The first check soon after the start (the link is up by then), not 2 minutes later.
            kotlinx.coroutines.delay(FIRST_CHECK_MS)
            while (true) {
                // The automatic night window (off by default): in the afternoon, once a day.
                runCatching { io.github.excusemi.pulsesquared.nightwindow.AutoNightWindowRunner.tick(app) }.onFailure { timber.log.Timber.w(it, "Automatic night window: not checked") }
                // Asleep in the evening before the night window: it starts now; the set hours back after the night.
                runCatching { io.github.excusemi.pulsesquared.nightwindow.EarlyNightRunner.tick(app) }.onFailure { timber.log.Timber.w(it, "Early night: not checked") }
                // The quiet night's lines, the routines after it, the morning read: after a window moved above, so a
                // window that starts now is said in the same check.
                runCatching { io.github.excusemi.pulsesquared.utils.QuietNight.tick(app) }.onFailure { timber.log.Timber.w(it, "Quiet night: not checked") }
                // A zone with summer time but no Casio rule: the time right after its change.
                runCatching { io.github.excusemi.pulsesquared.time.DstFollow.tick(app) }.onFailure { timber.log.Timber.w(it, "Summer time follow: not checked") }
                kotlinx.coroutines.delay(2 * 60_000L)
            }
        }
        scope.launch {
            io.github.excusemi.pulsesquared.events.Events.live.collect { e ->
                // The phone's asleep or awake: the quiet night's line at once, not at the next 2-minute check.
                if (e.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED || e.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED) {
                    runCatching { io.github.excusemi.pulsesquared.utils.QuietNight.tick(app) }.onFailure { timber.log.Timber.w(it, "Quiet night: not checked") }
                    return@collect
                }
                if (e.kind != io.github.excusemi.pulsesquared.events.EventKind.WATCH_HEALTH_READ_DONE) return@collect
                // The night may be read: the routines check again.
                runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.check(app) }
                // The person's changes held for the quiet night go out once it is over.
                io.github.excusemi.pulsesquared.watch.PerWatch.live().forEach { io.github.excusemi.pulsesquared.utils.QuietNight.sendHeld(app, it) }
            }
        }
    }
}
