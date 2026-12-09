package io.github.excusemi.pulsesquared.history

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Nights stored before version 7 of the history hold the watch's times as it keeps them, in UTC (the decoder did not
 * turn them into the phone's clock, so in Belgium in winter "fell asleep" showed an hour early). This moves a stored
 * night's fell-asleep, wake-up and stage times to the wall clock of [zone]; dates, totals and anything that is not a
 * readable time stay as they are. Pure.
 */
object NightZone {
    fun toLocal(n: NightRow, zone: ZoneId): NightRow = n.copy(
        fellAsleep = n.fellAsleep?.let { time(it, zone) },
        wokeUp = n.wokeUp?.let { time(it, zone) },
        stages = n.stages?.let { stages(it, zone) },
    )

    /** One ISO time moved from UTC to [zone], written as [HistoryMapper] writes it. */
    fun time(iso: String, zone: ZoneId): String {
        val t = runCatching { LocalDateTime.parse(iso) }.getOrNull() ?: return iso
        return t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    }

    /** Each "ISO time,stage" line with its time moved; a line that cannot be read is kept as it is. */
    fun stages(lines: String, zone: ZoneId): String = lines.lines().joinToString("\n") { line ->
        val comma = line.indexOf(',')
        if (comma < 0) line else time(line.substring(0, comma), zone) + line.substring(comma)
    }
}
