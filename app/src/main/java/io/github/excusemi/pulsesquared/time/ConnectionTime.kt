package io.github.excusemi.pulsesquared.time

/** Why the time goes to the watch when the person asks in the app (the App log's words). */
object TimeReasons {
    const val TIME_PAGE = "the person asked (the Time page)"
    const val FIRST = "no time was sent to this watch yet"
}

/**
 * Why the time goes to the watch at the end of a connection's setup of [kind] (the `0x10` answer's byte 8), as the
 * watch's own app does; null: not sent. The watch asks (3, its automatic time adjustment), the person asks (0 and 1,
 * the connect press; 9 and 10, the link right after pairing and the always-connect link: the watch's own app writes the
 * time there, and without it the watch sent no `47 01` and ended the link), the phone's zone or its offset (daylight
 * saving time) changed since the last sync of this watch ([zone], [last]: "Europe/Brussels|3600"), or no time was sent
 * to this watch yet. Every other connection (the action button, find phone) sends none. The kinds 13 and 14 never ask this: the watch asks
 * itself there (`39 02`) and is answered ([NightTime.WATCH_ASKED]). Pure.
 */
fun connectionTimeReason(kind: Int?, zone: String, last: Pair<String, Long>?): String? = connectionTimeCause(kind, zone, last)?.second

/**
 * [connectionTimeReason] with its [NightTime.Cause]. [ownRelink]: the app made this link itself after ending the
 * last one ([io.github.excusemi.pulsesquared.session.BusyRelink]): kind 0 or 1 there is no connect press. Pure.
 */
fun connectionTimeCause(kind: Int?, zone: String, last: Pair<String, Long>?, ownRelink: Boolean = false): Pair<NightTime.Cause, String>? = when {
    kind == 3 -> NightTime.Cause.WATCH_ASKED to "the watch asked (its automatic time adjustment)"
    (kind == 0 || kind == 1) && !ownRelink -> NightTime.Cause.PERSON_ASKED to "the person asked (the watch's connect press)"
    kind == 9 || kind == 10 -> NightTime.Cause.PERSON_ASKED to "the person asked (the always-connect link, kind $kind)"
    last == null -> NightTime.Cause.NOT_SENT_YET to TimeReasons.FIRST
    last.first != zone -> NightTime.Cause.ZONE_CHANGED to "the phone's time zone or DST offset changed (${last.first} to $zone)"
    else -> null
}

/**
 * The quiet night's rule for every time sync ([io.github.excusemi.pulsesquared.utils.NightGuard]): inside it the time
 * goes only when the watch asks (its automatic time adjustment, `39 02`), when the phone's zone or DST offset changed,
 * or when the person asks (the connect press, the action button, the Time page: their own act). "No time was sent to
 * this watch yet" waits until the night is read; it goes then ([takeHeld], the quiet night's end). Every time path asks
 * here: [ConnectionTime.decide] (the library's end of setup), the library's `39 02`, the automatic adjustment action
 * and the Time page.
 */
object NightTime {
    enum class Cause(val heldAtNight: Boolean) {
        WATCH_ASKED(false), PERSON_ASKED(false), ZONE_CHANGED(false), NOT_SENT_YET(true),
        /** The phone's clock was set or its zone changed ([PhoneClock]): waits until the night is read, as a first sync does. */
        CLOCK_SET(true),
    }

    /** Why the watch with key [it] is quiet now; null when it is not. The app's night guard by default. */
    @Volatile var quiet: (String?) -> String? = { runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(it) }.getOrNull() }

    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /** Watch keys whose time waits for the night's read, with why it goes. */
    private val held = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Whether a time sync of [cause] for the watch [watch] (key) may go now. In the quiet night one App line either way:
     * "allowed" with its cause, or held until the night is read.
     */
    fun allows(cause: Cause, watch: String, why: String): Boolean {
        val night = quiet(watch.ifBlank { null }) ?: return true
        if (!cause.heldAtNight) {
            log("Time: allowed in the quiet night, $why [$watch]")
            return true
        }
        if (held.putIfAbsent(watch, why) == null) log("Time: not sent, quiet night: $why, it goes once the night is read ($night) [$watch]")
        return false
    }

    /** The quiet night of [watch] is over: true once when its time was held ([allows]); the caller sends it. */
    fun takeHeld(watch: String): Boolean = takeHeldWhy(watch) != null

    /** [takeHeld] with why the held time goes (the first held cause); null: nothing was held. */
    fun takeHeldWhy(watch: String): String? = held.remove(watch)

    /** For tests. */
    fun reset() {
        held.clear()
        quiet = { runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(it) }.getOrNull() }
        log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
    }
}

/**
 * The library asks at the end of each connection's setup whether the time goes ([connectionTimeReason]): one App
 * log line per link, the send with its reason or the skip. The quiet night's rule ([NightTime]) is asked too.
 */
object ConnectionTime {
    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /** The decision for the watch [address] (the link's key) and [kind]; [lastZone] its last sync's "zone|offset|ms". */
    fun decide(address: String, kind: Int?, lastZone: (String) -> String?, zone: String = io.github.excusemi.pulsesquared.ui.actions.zoneNow()): Boolean {
        val key = keyOf(address)
        if (measuring(key)) return false
        val own = runCatching { io.github.excusemi.pulsesquared.session.BusyRelink.ownRelink(key) }.getOrDefault(false)
        val cause = connectionTimeCause(kind, zone, io.github.excusemi.pulsesquared.ui.actions.parseLastZone(runCatching { lastZone(key) }.getOrNull()), own)
        if (cause == null) {
            log("Time: not sent at the connection, " + (if (own) "the app's own relink after a busy watch" else "the watch did not ask") + " [$key]")
            return false
        }
        if (!NightTime.allows(cause.first, key, cause.second)) return false
        log("Time: sent at the connection, ${cause.second} [$key]")
        // The connect press; the links of 9 and 10 come by themselves.
        if (cause.first == NightTime.Cause.PERSON_ASKED && (kind == 0 || kind == 1)) io.github.excusemi.pulsesquared.almanac.AlmanacPlace.personAsked(key)
        return true
    }

    /**
     * The watch is in a measurement or exercise screen (0x28 b8 bit 04): no time goes to it, as the watch's own app
     * leaves the time adjustment out then. One line.
     */
    fun measuring(key: String, gate: io.github.excusemi.pulsesquared.catalog.WatchBusyGate = io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared): Boolean {
        if (!gate.measuring(key)) return false
        log("Time: not sent, ${org.avmedia.gshockapi.io.WatchQuiet.BUSY} [$key]")
        return true
    }

    /**
     * Whether a `39 02` is TIME ADJUSTMENT pressed on the watch. Its automatic one starts half a minute past the hour, or,
     * missed, in the setup of the next link (seen in the logs of a GBX-H5600); one at another [minute] on a [live] link is
     * the person's. The press itself was not in those logs. Pure.
     */
    fun byPerson(live: Boolean, minute: Int): Boolean = live && minute >= 2

    private fun keyOf(address: String): String =
        if (':' !in address) address else runCatching { io.github.excusemi.pulsesquared.watch.WatchIds.of(address) }.getOrDefault(address)

    /** At the app's start: the library asks [decide] at each setup, and the quiet night's rule when the watch asks (`39 02`). */
    fun install(context: android.content.Context) {
        val app = context.applicationContext
        org.avmedia.gshockapi.casio.TimeAtSetup.decide = { address, kind ->
            decide(address, kind, { key -> io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(app, "lastTimeZone_$key") })
        }
        org.avmedia.gshockapi.casio.TimeAtSetup.watchAsks = { address, live ->
            val key = keyOf(address)
            // In a link's setup it is seldom, and always so after a reset of the watch.
            if (!live) io.github.excusemi.pulsesquared.watchreset.WatchResets.timeAsked(key)
            (!measuring(key) && NightTime.allows(NightTime.Cause.WATCH_ASKED, key, "the watch asked (39 02)")).also {
                if (it && byPerson(live, java.time.LocalTime.now().minute)) io.github.excusemi.pulsesquared.almanac.AlmanacPlace.personAsked(key)
            }
        }
    }
}
