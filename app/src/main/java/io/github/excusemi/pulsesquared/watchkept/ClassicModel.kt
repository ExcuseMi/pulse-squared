package io.github.excusemi.pulsesquared.watchkept

import java.time.Instant
import java.time.ZoneId

/** The world city names as the app shows them. Pure. */
object ClassicModel {
    /** "Tokyo" for "TOKYO", "St. John's" kept as the watch writes it but in title case. */
    fun cityName(name: String): String = name.trim().lowercase().split(' ').joinToString(" ") { w ->
        w.replaceFirstChar { it.titlecase() }
    }
}

/** The world city names a Casio watch keeps, with their time zones (the library's table of selectable cities). */
object WorldCityZones {
    private val ZONES = mapOf(
        "BAKER_ISLAND" to "Etc/GMT+12", "PAGO_PAGO" to "Pacific/Pago_Pago", "HONOLULU" to "Pacific/Honolulu",
        "MARQUESAS_ISLANDS" to "Pacific/Marquesas", "ANCHORAGE" to "America/Anchorage", "LOS_ANGELES" to "America/Los_Angeles",
        "DENVER" to "America/Denver", "CHICAGO" to "America/Chicago", "NEW_YORK" to "America/New_York", "HALIFAX" to "America/Halifax",
        "ST.JOHN'S" to "America/St_Johns", "RIO_DE_JANEIRO" to "America/Sao_Paulo", "F.DE_NORONHA" to "America/Noronha",
        "PRAIA" to "Atlantic/Cape_Verde", "UTC" to "UTC", "LONDON" to "Europe/London", "PARIS" to "Europe/Paris",
        "ATHENS" to "Europe/Athens", "JEDDAH" to "Asia/Riyadh", "TEHRAN" to "Asia/Tehran", "DUBAI" to "Asia/Dubai",
        "KABUL" to "Asia/Kabul", "KARACHI" to "Asia/Karachi", "DELHI" to "Asia/Kolkata", "KATHMANDU" to "Asia/Kathmandu",
        "DHAKA" to "Asia/Dhaka", "YANGON" to "Asia/Yangon", "BANGKOK" to "Asia/Bangkok", "HONG_KONG" to "Asia/Hong_Kong",
        "PYONGYANG" to "Asia/Pyongyang", "EUCLA" to "Australia/Eucla", "TOKYO" to "Asia/Tokyo", "ADELAIDE" to "Australia/Adelaide",
        "SYDNEY" to "Australia/Sydney", "LORD_HOWE_ISLAND" to "Australia/Lord_Howe", "NOUMEA" to "Pacific/Noumea",
        "WELLINGTON" to "Pacific/Auckland", "CHATHAM_ISLANDS" to "Pacific/Chatham", "NUKUALOFA" to "Pacific/Tongatapu",
        "KIRITIMATI" to "Pacific/Kiritimati", "JERUSALEM" to "Asia/Jerusalem", "CASABLANCA" to "Africa/Casablanca",
        "BEIRUT" to "Asia/Beirut", "NORFOLK_ISLAND" to "Pacific/Norfolk", "EASTER_ISLAND" to "Pacific/Easter",
        "HAVANA" to "America/Havana", "SANTIAGO" to "America/Santiago", "ASUNCION" to "America/Asuncion",
        "PONTA_DELGADA" to "Atlantic/Azores", "MADRID" to "Europe/Madrid", "SHANGHAI" to "Asia/Shanghai",
        "HO_CHI_MINH" to "Asia/Ho_Chi_Minh",
    )

    /** The zone of [name] as the watch writes it ("TOKYO", "St.John's"); null for one not known. Keys have "_" for a space. */
    fun zoneOf(name: String): ZoneId? {
        val key = name.trim().uppercase().replace(Regex("\\s+"), "_")
        val id = ZONES[key] ?: ZONES[key.replace("._", ".")] ?: return null
        return runCatching { ZoneId.of(id) }.getOrNull()
    }
}

/** "06:31" today, "Mon 06:31" within the week, "3 Nov" before: when a kept value was read. */
object ReadAt {
    fun text(atMs: Long, nowMs: Long, zone: ZoneId, locale: java.util.Locale, hour24: Boolean): String {
        val at = Instant.ofEpochMilli(atMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, hour24, locale)
        val d = at.toLocalDate()
        return when {
            d == today -> time
            d.isAfter(today.minusDays(7)) -> at.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY)).trimEnd('.') + " " + time
            else -> at.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH)).trimEnd('.')
        }
    }
}
