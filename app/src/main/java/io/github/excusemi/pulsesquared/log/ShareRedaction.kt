package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.EventRedaction

/**
 * The App log as it may leave the phone (the share sheet, and the testing build's upload): only the app's own lines,
 * masked ([mask]). Pure.
 */
object ShareRedaction {
    private val STAMP = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}""")

    /** The time stamp ("2026-11-27 21:04:11.123") a logcat line starts with; null for a line that has none. */
    fun stampOf(line: String): String? = line.take(23).takeIf { STAMP.matches(it) }

    /** The app's own lines of [all] (a stamp and a known source), in their order. */
    fun ownLines(all: List<String>): List<String> = all.filter { stampOf(it) != null && Logcat.parse(it)?.source != null }

    /** [line] without [secrets], anything secret-looking, and the personal data of [UploadRedaction]. */
    fun mask(line: String, secrets: List<String> = emptyList()): String =
        UploadRedaction.text(EventRedaction.text(secrets.map { it.trim() }.filter { it.isNotEmpty() }
            .fold(line) { t, secret -> t.replace(secret, EventRedaction.MARK) }))

    /** The lines the share sheet may hand on: the app's own ([ownLines]), masked ([mask]). */
    fun shareable(all: List<String>, secrets: List<String> = emptyList()): List<String> = ownLines(all).map { mask(it, secrets) }
}

/**
 * Personal data that never leaves the phone in an upload (the App log lines and the watch data lines; on top of
 * [io.github.excusemi.pulsesquared.events.EventRedaction]'s secrets). The App log on the phone keeps them. Pure.
 */
object UploadRedaction {
    private const val HEX = "[0-9A-F]{2}"

    private val RULES: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        // A watch's Bluetooth address: the last two bytes stay, so two watches can still be told apart.
        Regex("""\b(?:[0-9A-Fa-f]{2}:){4}([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2})\b""") to { m -> "xx:xx:xx:xx:${m.groupValues[1]}" },
        // A server's host in a web address (Home Assistant, MQTT, a calendar link): the scheme stays.
        Regex("""(?i)\b([a-z][a-z0-9+.\-]*://)[^\s/:?#"']+""") to { m -> "${m.groupValues[1]}[host]" },
        Regex("""(?i)(resolve host )"?[^\s":]+"?""") to { m -> "${m.groupValues[1]}[host]" },
        // An IP address (a local Home Assistant).
        Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""") to { _ -> "[ip]" },
        // Watch frames with a place or the body profile: the home location (24), the cities (1E, 1F), the profile (45).
        // The code and its first byte stay, the rest goes.
        Regex("""((?:rx|tx|answer:|received:|written:?|bulk)\s+(?:24|1E|1F|45) $HEX)((?: $HEX)+)""") to { m -> "${m.groupValues[1]} [personal]" },
        // Which apps sent a phone notification.
        Regex("""(Phone notification from ).+?(: (?:to |sent|skipped|not delivered))""") to { m -> "${m.groupValues[1]}[app]${m.groupValues[2]}" },
        Regex("""(Notification from ).+?( sent to the watch| skipped)""") to { m -> "${m.groupValues[1]}[app]${m.groupValues[2]}" },
        Regex("""(: )[^:]+(: quiet for the (?:weekend|holiday))""") to { m -> "${m.groupValues[1]}[app]${m.groupValues[2]}" },
        // The person's places.
        Regex("""(position checked \(\d+ m\): ).+$""") to { m -> "${m.groupValues[1]}[places]" },
        Regex("""(: )(Arrived at |Left )(?!home$).+$""") to { m -> "${m.groupValues[1]}${m.groupValues[2]}[place]" },
        Regex("""(Phone events: (?:driving true to false \(arrived at |in a vehicle again after the arrival at |hold ended \([^)]*\): the arrival at |the phone left |.*the drive ended at the arrival at ))(?!home\b)[^,):]+""") to { m -> "${m.groupValues[1]}[place]" },
        Regex("""(Surf alert: no forecast for ).+?( \(|$)""") to { m -> "${m.groupValues[1]}[place]${m.groupValues[2]}" },
        Regex("""(Surf alert sent to the watch for \S+ at ).+?(: )""") to { m -> "${m.groupValues[1]}[place]${m.groupValues[2]}" },
        Regex("""(tide port sent \().+?(\))""") to { m -> "${m.groupValues[1]}[place]${m.groupValues[2]}" },
        // Calendar names (a Google calendar is named after its account) and the places of their arrival windows.
        Regex("""(Calendar reminders \([^,()]+, ).+?(\): )""") to { m -> "${m.groupValues[1]}[calendar]${m.groupValues[2]}" },
        Regex("""(Calendar reminders \().+?(\): moved to Sources)""") to { m -> "${m.groupValues[1]}[calendar]${m.groupValues[2]}" },
        Regex("""(Fact app:calendar/in_event:)(?!(?:link|phone|plugin):)[^:]+(?=: )""") to { m -> "${m.groupValues[1]}[calendar]" },
        Regex("""(the settings of before moved to each calendar: ).+$""") to { m -> "${m.groupValues[1]}[calendars]" },
        Regex("""(\[calendar\]\): (?:arrived at|at|not at) ).+?( at \d| already| \()""") to { m -> "${m.groupValues[1]}[place]${m.groupValues[2]}" },
        // Any e-mail address. Tried only where a name starts and taken whole (possessive): a long line stays linear.
        Regex("""(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]++@[A-Za-z0-9-]++(?:\.[A-Za-z0-9-]++)*+(?<=\.[A-Za-z]{2,63})""") to { _ -> "[e-mail]" },
    )

    fun text(s: String): String = RULES.fold(s) { acc, (re, to) -> re.replace(acc, to) }
}
