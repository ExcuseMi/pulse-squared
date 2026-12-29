package io.github.excusemi.pulsesquared.almanac

/**
 * Where the city of a time zone is ("Europe/Berlin"), from the IANA time zone database (public domain; bundled as
 * zone_cities.txt, about 1 km exact). None for a zone without a city (UTC). Android-free.
 */
object ZoneCities {
    private val all: Map<String, Pair<Double, Double>> by lazy {
        ZoneCities::class.java.getResourceAsStream("/io/github/excusemi/pulsesquared/almanac/zone_cities.txt")?.bufferedReader()?.useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(' ') }.associate { (id, lat, lon) -> id to (lat.toDouble() to lon.toDouble()) }
        }.orEmpty()
    }

    fun of(zoneId: String): Pair<Double, Double>? = all[zoneId]

    /** "New York" of "America/New_York"; null for a zone without a city. */
    fun name(zoneId: String): String? = zoneId.takeIf { it in all }?.substringAfterLast('/')?.replace('_', ' ')
}
