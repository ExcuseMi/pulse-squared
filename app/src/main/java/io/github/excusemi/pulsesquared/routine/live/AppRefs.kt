package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import java.util.concurrent.ConcurrentHashMap

/**
 * The things routines refer to, as they are on this phone: the calendars (links, plugins and, later, the phone's),
 * the places (home and the areas), the installed apps, the ntfy topics, and the options plugins give for their
 * dynamic params ([Options]). Each kind is read when asked; nothing here is kept but the options.
 */
class AppRefs(private val c: Context) : RefResolver {
    override fun find(kind: String, id: String): Ref? = if (kind == RefKinds.APP) app(id) else all(kind).firstOrNull { it.id == id }

    /** An installed app by its package, with its name now; null when it is not installed. */
    private fun app(pkg: String): Ref? = runCatching {
        val pm = c.packageManager
        val info = pm.getApplicationInfo(pkg, 0)
        Ref(RefKinds.APP, pkg, pm.getApplicationLabel(info).toString())
    }.getOrNull()

    /**
     * The calendars are not ready until the JS runtime opened them, which comes after the routines at app start.
     * Should they never open (the runtime failed or is off), they count as ready after [CALENDAR_GRACE_MS] from the
     * start of the process, so a routine on a calendar is then checked as before (broken) rather than waiting forever.
     */
    override fun ready(kind: String): Boolean = kind != RefKinds.CALENDAR || calendarReady(
        runCatching { io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared() != null }.getOrDefault(false),
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime(),
    )

    override fun byLabel(kind: String, label: String): List<Ref> = all(kind).filter { it.label.trim().equals(label.trim(), ignoreCase = true) }

    /** Every one of [kind] there is now; the picker lists them. */
    fun all(kind: String): List<Ref> = runCatching {
        when {
            kind == RefKinds.CALENDAR -> io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared()?.calendars().orEmpty()
                .map { Ref(kind, it.id, it.name) }
            kind == RefKinds.PLACE -> io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(c).all().map { Ref(kind, it.id, it.name) }
            kind == RefKinds.APP -> io.github.excusemi.pulsesquared.notifications.InstalledApps.list(c).map { Ref(kind, it.packageName, it.label) }
            kind == RefKinds.NTFY -> io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.store(c).subscriptions()
                .map { Ref(kind, it.id, it.name?.takeIf { n -> n.isNotBlank() } ?: it.topic) }
            kind == RefKinds.EMAIL -> io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.store(c).accounts().map { Ref(kind, it.id, it.shown) }
            RefKinds.isOption(kind) -> Options.of(kind.removePrefix("option:")).map { Ref(kind, it.first, it.second) }
            else -> emptyList()
        }
    }.getOrDefault(emptyList())

    companion object {
        /** How long after the process start the calendars may still be opening. */
        const val CALENDAR_GRACE_MS = 2 * 60_000L

        fun calendarReady(open: Boolean, sinceStartMs: Long): Boolean = open || sinceStartMs >= CALENDAR_GRACE_MS
    }

    /**
     * The options plugins set for their dynamic params (`options.set`), by "<trigger key>/<param>"; kept in the
     * routines' state ([attach]) so a routine's pick is not gone before its plugin runs again after a restart.
     */
    object Options {
        private val all = ConcurrentHashMap<String, List<Pair<String, String>>>()
        @Volatile private var state: io.github.excusemi.pulsesquared.routine.engine.RoutineState? = null
        private const val PREFIX = "options:"

        fun attach(s: io.github.excusemi.pulsesquared.routine.engine.RoutineState) {
            state = s
            runCatching {
                s.values(PREFIX).forEach { (k, json) ->
                    all[k.removePrefix(PREFIX)] = com.google.gson.JsonParser.parseString(json).asJsonArray.map { e -> e.asJsonArray.let { it[0].asString to it[1].asString } }
                }
            }
        }

        fun set(path: String, list: List<Pair<String, String>>) {
            val clean = list.distinctBy { it.first }
            if (all[path] == clean) return
            all[path] = clean
            runCatching { state?.putValue(PREFIX + path, com.google.gson.JsonArray().apply { clean.forEach { (id, l) -> add(com.google.gson.JsonArray().apply { add(id); add(l) }) } }.toString()) }
        }
        fun of(path: String): List<Pair<String, String>> = all[path].orEmpty()
    }
}
