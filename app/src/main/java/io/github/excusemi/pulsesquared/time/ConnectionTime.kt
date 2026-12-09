package io.github.excusemi.pulsesquared.time

/** Why the time goes to the watch when the person asks in the app (the App log's words). */
object TimeReasons {
    const val TIME_PAGE = "the person asked (the Time page)"
}

/**
 * Why the time goes to the watch at the end of a connection's setup of [kind] (the `0x10` answer's byte 8), as the
 * watch's own app does; null: not sent. The watch asks (3, its automatic time adjustment), the person asks (0 and 1,
 * the connect press), the phone's zone or its offset (daylight saving time) changed since the last sync of this watch
 * ([zone], [last]: "Europe/Brussels|3600"), or no time was sent to this watch yet. Every other connection (the action
 * button, find phone, the always-connected links) sends none. The kinds 13 and 14 never ask this: the watch asks
 * itself there (`39 02`) and is answered. Pure.
 */
fun connectionTimeReason(kind: Int?, zone: String, last: Pair<String, Long>?): String? = when {
    kind == 3 -> "the watch asked (its automatic time adjustment)"
    kind == 0 || kind == 1 -> "the person asked (the watch's connect press)"
    last == null -> "no time was sent to this watch yet"
    last.first != zone -> "the phone's time zone or DST offset changed (${last.first} to $zone)"
    else -> null
}

/**
 * The library asks at the end of each connection's setup whether the time goes ([connectionTimeReason]): one App
 * log line per link, the send with its reason or the skip.
 */
object ConnectionTime {
    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /** The decision for the watch [address] (the link's key) and [kind]; [lastZone] its last sync's "zone|offset|ms". */
    fun decide(address: String, kind: Int?, lastZone: (String) -> String?, zone: String = io.github.excusemi.pulsesquared.ui.actions.zoneNow()): Boolean {
        val key = if (':' !in address) address else runCatching { io.github.excusemi.pulsesquared.watch.WatchIds.of(address) }.getOrDefault(address)
        val why = connectionTimeReason(kind, zone, io.github.excusemi.pulsesquared.ui.actions.parseLastZone(runCatching { lastZone(key) }.getOrNull()))
        log(if (why != null) "Time: sent at the connection, $why [$key]" else "Time: not sent at the connection, the watch did not ask [$key]")
        return why != null
    }

    /** At the app's start: the library asks [decide] at each setup. */
    fun install(context: android.content.Context) {
        val app = context.applicationContext
        org.avmedia.gshockapi.casio.TimeAtSetup.decide = { address, kind ->
            decide(address, kind, { key -> io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(app, "lastTimeZone_$key") })
        }
    }
}

