package io.github.excusemi.pulsesquared.worldtime

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.avmedia.gshockapi.driver.CasioCities
import org.avmedia.gshockapi.driver.WorldCity
import org.avmedia.gshockapi.driver.WorldCityFrames

/**
 * One time zone to pick: its IANA id, the city in the reader's language ("Brussel"), the city as the watch shows it
 * (English, "BRUSSELS") and the zone's region ("Europe"). [cityNumber] is the watch's own number for the city
 * ([CasioCities], the watch's city list) when the pick is one of its cities: the zone's own city, or a city of its own
 * that shares a zone ("Osaka" of Asia/Tokyo), then [alias] is true.
 */
data class ZoneChoice(val zone: String, val city: String, val english: String, val region: String, val cityNumber: Int? = null, val alias: Boolean = false) {
    /** One per row of the list: a zone can have more than one city. */
    val key: String get() = "$zone#${cityNumber ?: ""}"

    /** What is written for [slot]. */
    fun pick(slot: Int): WorldCity = WorldCity(slot, english, zone, cityNumber)
}

/**
 * The time zones a world city can be set to: the phone's IANA zones of a region (Europe/..., America/...) and UTC,
 * each with a readable city name, and the cities of the watch's own city list that are not a zone's own ("Osaka",
 * "San Francisco"). The names come from [names] (the phone's ICU city names in a language, null where it has none),
 * else from the zone id ("Ho_Chi_Minh" is "Ho Chi Minh").
 */
class WorldZones(
    private val cityTable: List<WorldCityFrames.TableCity> = CasioCities.ALL,
    private val names: (zone: String, locale: Locale) -> String? = ::icuCity,
) {
    private val cache = ConcurrentHashMap<String, List<ZoneChoice>>()
    private val byZone by lazy { cityTable.groupBy { it.zone } }

    /** Every zone and Casio city to pick, by city name in [locale]. */
    fun all(locale: Locale): List<ZoneChoice> = cache.getOrPut(locale.toLanguageTag()) {
        val zones = ids().map { choice(it, locale) }
        val taken = zones.mapNotNull { it.cityNumber }.toSet()
        val aliases = cityTable.filter { it.number !in taken && it.number != 0 }.map { c ->
            val name = cityName(c.name)
            ZoneChoice(c.zone, name, name, c.zone.substringBefore('/'), c.number, alias = true)
        }
        (zones + aliases).sortedWith(compareBy({ fold(it.city) }, { it.zone }))
    }

    /** [zone] with its city in [locale]; the Casio number when the zone's own Casio city has its English name. */
    fun choice(zone: String, locale: Locale): ZoneChoice {
        val english = city(zone, Locale.ENGLISH)
        val own = ownCity(zone)?.takeIf { WorldCityFrames.watchName(english) == it.name }
        return ZoneChoice(zone, city(zone, locale), english, if (zone == UTC) UTC else zone.substringBefore('/'), own?.number)
    }

    /** The Casio city that is [zone]'s own ([CasioCities.mainOf]); null when the table has none there. */
    private fun ownCity(zone: String): WorldCityFrames.TableCity? =
        byZone[zone]?.let { CasioCities.mainOf(zone, it) } ?: if (zone == UTC) cityTable.firstOrNull { it.number == 0 } else null

    /** The city of [zone] in [locale]. */
    fun city(zone: String, locale: Locale): String =
        if (zone == UTC) UTC else names(zone, locale)?.takeIf { it.isNotBlank() } ?: fromId(zone)

    /** The city of a pick: a Casio city by its own name ("Osaka"), unless it is the zone's city; else the zone's city in [locale]. */
    fun city(pick: WorldCity, locale: Locale): String {
        val c = pick.number?.let { n -> cityTable.firstOrNull { it.number == n && it.zone == pick.zone } }
        return if (c != null && c.number != 0 && WorldCityFrames.watchName(city(pick.zone, Locale.ENGLISH)) != c.name) cityName(c.name) else city(pick.zone, locale)
    }

    /**
     * The zones whose city (in the reader's language or English), region or id has [query]; accents and case do not
     * count. An offset ("+5:30", "UTC+9", "GMT-3") finds the zones at that offset at [now] or by their standard time,
     * those at it now first.
     */
    fun search(all: List<ZoneChoice>, query: String, now: Instant = Instant.now()): List<ZoneChoice> {
        offsetOf(query)?.let { s ->
            val at = all.mapNotNull { c ->
                val rules = runCatching { ZoneId.of(c.zone).rules }.getOrNull() ?: return@mapNotNull null
                when (s) {
                    rules.getOffset(now).totalSeconds -> c to 0
                    rules.getStandardOffset(now).totalSeconds -> c to 1
                    else -> null
                }
            }
            return at.sortedBy { it.second }.map { it.first }
        }
        val q = fold(query).trim()
        if (q.isEmpty()) return all
        val words = q.split(Regex("\\s+"))
        fun hay(c: ZoneChoice) = fold("${c.city} ${c.english} ${c.zone.replace('_', ' ').replace('/', ' ')}")
        val hits = all.filter { c -> hay(c).let { h -> words.all { it in h } } }
        // A city that starts with the query first.
        return hits.sortedBy { c -> if (fold(c.city).startsWith(q) || fold(c.english).startsWith(q)) 0 else 1 }
    }

    /** The zone of a city as the watch writes it ("TOKYO", "AMSTERDAM"): its known zone, else the zone whose English city it is. */
    fun zoneOfWatchName(name: String): String? {
        io.github.excusemi.pulsesquared.watchkept.WorldCityZones.zoneOf(name)?.let { return it.id }
        val key = fold(name).replace(Regex("[^a-z0-9]"), "")
        if (key.isEmpty()) return null
        return all(Locale.ENGLISH).firstOrNull { fold(it.english).replace(Regex("[^a-z0-9]"), "") == key }?.zone
    }

    companion object {
        const val UTC = "UTC"

        private val OFFSET = Regex("^(?:utc|gmt)?\\s*([+\\-−])\\s*(\\d{1,2})(?:[:.h]?(\\d{2}))?$")

        /** The offset in seconds a query names ("+5:30", "UTC+9", "gmt-3", "−03:30"); null when it is no offset. */
        fun offsetOf(query: String): Int? {
            val m = OFFSET.find(fold(query).trim()) ?: return null
            val h = m.groupValues[2].toInt()
            val min = m.groupValues[3].ifEmpty { "0" }.toInt()
            if (h > 14 || min >= 60) return null
            val s = h * 3600 + min * 60
            return if (m.groupValues[1] == "+") s else -s
        }

        /** "SAN FRANCISCO" as "San Francisco", "NUKU'ALOFA" as "Nuku'alofa", "WASHINGTON DC" as "Washington DC". */
        fun cityName(watch: String): String = Regex("[A-Z]+").replace(watch.uppercase()) { m ->
            val w = m.value
            val start = m.range.first
            // "NUKU'ALOFA" goes on in lower case; "N'DJAMENA" (one letter before) does not.
            val after = start > 2 && watch[start - 1] == '\'' && watch[start - 2].isLetter() && watch[start - 3].isLetter()
            when {
                after -> w.lowercase()
                w == "DC" -> w
                w in SMALL && start > 0 -> w.lowercase()
                else -> "${w.first()}${w.drop(1).lowercase()}"
            }
        }

        private val SMALL = setOf("DE", "DA", "DO", "DU", "ES", "LA", "OF")
        private val REGIONS = setOf("Africa", "America", "Antarctica", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")

        /** The IANA zones of a region, and UTC. */
        fun ids(): List<String> = (ZoneId.getAvailableZoneIds().filter { id ->
            id.substringBefore('/') in REGIONS && id.contains('/') && runCatching { ZoneId.of(id) }.isSuccess
        } + UTC).distinct()

        /** "America/Argentina/Buenos_Aires" is "Buenos Aires". */
        fun fromId(zone: String): String = zone.substringAfterLast('/').replace('_', ' ')

        /** Lower case without accents, for search. */
        fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

        /** The phone's city name of [zone] in [locale] (ICU's exemplar city); null where it has none or ICU is missing. */
        fun icuCity(zone: String, locale: Locale): String? = runCatching {
            android.icu.text.TimeZoneNames.getInstance(android.icu.util.ULocale.forLocale(locale)).getExemplarLocationName(zone)
        }.getOrNull()

        /** "UTC+9", "UTC−3:30", "UTC" for the zone's offset at [now]. */
        fun offsetText(zone: String, now: Instant): String {
            val s = runCatching { ZoneId.of(zone).rules.getOffset(now).totalSeconds }.getOrDefault(0)
            if (s == 0) return UTC
            val sign = if (s < 0) "−" else "+"
            val a = Math.abs(s)
            val h = a / 3600
            val m = a % 3600 / 60
            return "UTC$sign$h" + if (m != 0) ":%02d".format(m) else ""
        }

        val shared: WorldZones by lazy { WorldZones() }
    }
}
