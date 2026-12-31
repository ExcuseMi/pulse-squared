package io.github.excusemi.pulsesquared.history

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * Each watch's [RestHr.Source], by watch id ([io.github.excusemi.pulsesquared.watch.WatchIds]): kept with the zones' profile values and
 * held in memory for the readers that have no context (the Today tile, the health variables).
 */
object RestHrSources {
    private const val PREFS = "heart_zones"
    private const val HAND = "rest_by_hand@"
    private const val TYPED = "rest_typed@"
    private const val BACK_ON = "rest_back_on@"
    /** When each watch's profile was last read: this phone's own, never taken from a backup. */
    const val READ_AT = "rest_read_at@"

    /** The keys kept per watch (prefix + watch id), in the zones' preferences: a backup's import rehomes them. */
    val KEY_PREFIXES = listOf(HAND, TYPED, BACK_ON, READ_AT)

    /** A known source's profile is read again after this long, with a LifeLog read ([readIfDue]). */
    const val PROFILE_MAX_AGE_MS = 6 * 60 * 60_000L

    /** After a failed profile read the watch is asked again after this long ([readIfDue]). */
    const val PROFILE_RETRY_MS = 60 * 60_000L

    /** The whole profile read (its wait for the link's setup and queue too) ends after this long: the store waits for it. */
    const val PROFILE_READ_LIMIT_MS = 5_000L

    private val held = ConcurrentHashMap<String, RestHr.Source>()

    /** When each watch's last profile read failed, while its failures last (in memory): the back-off of [readIfDue]. */
    private val failedAt = ConcurrentHashMap<String, Long>()

    /** The watches whose due profile read only the quiet night held: read after the store ([readAfterStore]). */
    private val nightSkipped = ConcurrentHashMap.newKeySet<String>()

    /** [put], [profileRead] and [afterRead] change a watch's source from the reads and the zones' event collector. */
    private val lock = Any()
    @Volatile private var prefs: SharedPreferences? = null

    /** Loads the kept values once, at app start. */
    fun install(context: Context) {
        val p = prefsOf(context)
        p.all.keys.filter { it.startsWith(HAND) || it.startsWith(TYPED) }.map { it.substringAfter('@') }.toSet()
            .forEach { w -> held[w] = read(p, w) }
    }

    /** The source of [watch]; [RestHr.Source.UNKNOWN] for a blank id or a watch whose profile was never read. */
    fun of(watch: String?): RestHr.Source = watch?.takeIf { it.isNotBlank() }?.let { w -> held[w] ?: prefs?.let { read(it, w) }?.also { held[w] = it } } ?: RestHr.Source.UNKNOWN

    fun of(context: Context, watch: String?): RestHr.Source {
        prefsOf(context)
        return of(watch)
    }

    /** The source of the watch whose read the screens show now ([io.github.excusemi.pulsesquared.ui.health.H5600Session.data]). */
    fun current(): RestHr.Source = of(runCatching { io.github.excusemi.pulsesquared.ui.health.H5600Session.watch() }.getOrNull())

    /** Keeps [s] for [watch]; true when it changed. */
    fun put(context: Context, watch: String, s: RestHr.Source): Boolean = synchronized(lock) {
        if (watch.isBlank()) return false
        val p = prefsOf(context)
        if (of(watch) == s) return false
        held[watch] = s
        p.edit().apply {
            if (s.byHand == null) remove(HAND + watch) else putBoolean(HAND + watch, s.byHand)
            if (s.typed == null) remove(TYPED + watch) else putInt(TYPED + watch, s.typed)
            if (s.backOn == null) remove(BACK_ON + watch) else putString(BACK_ON + watch, s.backOn)
        }.apply()
        return true
    }

    /** A profile read (0x4F) of [watch]: whether its resting heart rate is set by hand, and the number. Logged when it changes, without the number. */
    fun profileRead(context: Context, watch: String, byHand: Boolean, rest: Int?): Unit = synchronized(lock) {
        val before = of(context, watch)
        val after = RestHr.profileRead(before, byHand, rest)
        if (!put(context, watch, after) || before.byHand == after.byHand) return
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, "Resting heart rate [$watch]: the watch's profile value is " +
            if (byHand) "set by hand, its day values are not kept" else "measured by the watch" + (after.typed?.let { ", a day value that is the number typed before is not kept until another one comes" }.orEmpty()))
    }

    /** A read of [watch] that carried the day values [rests]: the typed number is forgotten once another value came. */
    fun afterRead(context: Context, watch: String, rests: List<Pair<java.time.LocalDate?, Int?>>): Unit = synchronized(lock) {
        val before = of(context, watch)
        val after = RestHr.afterRead(before, rests)
        if (put(context, watch, after) && before.typed != null && after.typed == null)
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, "Resting heart rate [$watch]: the watch measures again, its day values are kept")
    }

    private fun prefsOf(context: Context): SharedPreferences =
        prefs ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }

    private fun read(p: SharedPreferences, w: String): RestHr.Source = RestHr.Source(
        byHand = if (p.contains(HAND + w)) p.getBoolean(HAND + w, false) else null,
        typed = if (p.contains(TYPED + w)) p.getInt(TYPED + w, 0).takeIf { it > 0 } else null,
        backOn = p.getString(BACK_ON + w, null),
    )

    /** Whether [watch]'s profile (0x4F) is read with its LifeLog read: its source is unknown, or its last read is [PROFILE_MAX_AGE_MS] old. Pure. */
    fun due(source: RestHr.Source, readAt: Long?, now: Long): Boolean =
        source.byHand == null || readAt == null || now - readAt >= PROFILE_MAX_AGE_MS || now < readAt

    /**
     * The profile (0x4F) of [watch] read on its link by [read] when [due], before its LifeLog read is stored: the read
     * then stores its resting heart rate as the profile allows. Not while [holds] (the watch's busy gate) or [night] (its
     * quiet night: read after the store, [readAfterStore]). The whole read ends after [limitMs]. A failed read keeps what
     * was known and sets no read time; the watch is asked again [PROFILE_RETRY_MS] after it. The first failure of a run
     * is logged with its reason, and the read that works again.
     */
    suspend fun readIfDue(
        context: Context, watch: String, holds: () -> Boolean, night: () -> Boolean = { false },
        read: suspend () -> org.avmedia.gshockapi.io.LinkRawSettings.Reply,
        now: Long = System.currentTimeMillis(), limitMs: Long = PROFILE_READ_LIMIT_MS,
    ) {
        if (watch.isBlank()) return
        val p = prefsOf(context)
        val at = p.getLong(READ_AT + watch, 0L).takeIf { it > 0L }
        if (!due(of(watch), at, now)) return
        val failed = failedAt[watch]
        if (failed != null && now - failed in 0 until PROFILE_RETRY_MS) return
        val log = { line: String -> io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, "Resting heart rate [$watch]: $line") }
        if (holds()) return
        if (night()) { nightSkipped += watch; return }
        nightSkipped -= watch
        val reply = try {
            kotlinx.coroutines.withTimeoutOrNull(limitMs) { read() }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            org.avmedia.gshockapi.io.LinkRawSettings.Reply(null, e.message ?: e.javaClass.simpleName)
        }
        val profile = reply?.frame?.let { RestHr.profileOf(it) }
        if (profile == null) {
            if (failedAt.put(watch, now) == null) {
                val why = reply?.failure ?: if (reply == null) "no answer within ${limitMs / 1000} s" else "not a profile frame"
                log("profile (0x4F) read failed ($why), asked again in ${PROFILE_RETRY_MS / 60_000} min")
            }
            return
        }
        if (failedAt.remove(watch) != null) log("profile (0x4F) read works again")
        p.edit().putLong(READ_AT + watch, now).apply()
        profileRead(context, watch, profile.first, profile.second)
    }

    /** The seams of [readOnLinkIfDue]: the watch's busy gate, its quiet night, its connection and its link's profile read. */
    internal object Link {
        @Volatile var busy: (watch: String) -> Boolean = { io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.holds(it) }
        @Volatile var night: (watch: String) -> Boolean = { io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(it) }
        @Volatile var connected: (address: String) -> Boolean = { io.github.excusemi.pulsesquared.data.repository.Watches.connected(it) }
        @Volatile var read: (address: String) -> (suspend () -> org.avmedia.gshockapi.io.LinkRawSettings.Reply)? = { a ->
            io.github.excusemi.pulsesquared.data.repository.Watches.of(a)?.let { link ->
                { link.readSetting(io.github.excusemi.pulsesquared.watchvalues.RawSettings.requestFor(org.avmedia.gshockapi.io.PhysicalSettingsCodec.CODE), PROFILE_READ_TIMEOUT_MS) }
            }
        }
    }

    /**
     * [readIfDue] on the link of the watch whose work runs ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]), when it is [watch] and
     * connected: held while the watch is busy ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate], 0x28 b8 bit 04 or a busy
     * answer, which the library's read also refuses) or its quiet night holds ([io.github.excusemi.pulsesquared.utils.QuietNight]).
     */
    suspend fun readOnLinkIfDue(context: Context, watch: String, now: Long = System.currentTimeMillis()) {
        // The watch whose work runs here (its read's own link); none: nothing is asked.
        val address = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: return
        if (io.github.excusemi.pulsesquared.watch.WatchIds.of(address) != watch) return
        if (!Link.connected(address)) return
        val read = Link.read(address) ?: return
        readIfDue(context, watch, holds = { Link.busy(watch) }, night = { Link.night(watch) }, read = read, now = now)
    }

    /**
     * After a LifeLog read of [watch] was stored: its due profile read that only the quiet night held, now that the read
     * may have ended the night ([io.github.excusemi.pulsesquared.hrsensor.HrSensor.stored]); same gates as [readOnLinkIfDue].
     */
    suspend fun readAfterStore(context: Context, watch: String, now: Long = System.currentTimeMillis()) {
        if (nightSkipped.remove(watch)) readOnLinkIfDue(context, watch, now)
    }

    /** The wait for the answer within [PROFILE_READ_LIMIT_MS]. */
    private const val PROFILE_READ_TIMEOUT_MS = 3_000L

    /** The kept values were replaced (a backup's import): what is held is read again from them; each watch's profile is asked again. */
    fun reload(context: Context) {
        held.clear()
        failedAt.clear()
        val p = prefsOf(context)
        p.all.keys.filter { it.startsWith(READ_AT) }.takeIf { it.isNotEmpty() }?.let { keys -> p.edit().apply { keys.forEach(::remove) }.commit() }
        install(context)
    }

    /** Forgets what is held in memory (tests). */
    internal fun clearHeld() { held.clear(); failedAt.clear(); nightSkipped.clear(); prefs = null }
}
