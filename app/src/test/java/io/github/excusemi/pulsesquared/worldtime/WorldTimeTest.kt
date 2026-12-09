package io.github.excusemi.pulsesquared.worldtime

import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.WorldCity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The world time picker's parts: the zones and their names, the slots, the picks in the setting queue. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorldTimeTest {
    /** The phone's city names in two languages, as ICU has them for these zones. */
    private val zones = WorldZones { zone, locale ->
        when {
            locale.language == "nl" && zone == "Europe/Brussels" -> "Brussel"
            locale.language == "nl" && zone == "Europe/Paris" -> "Parijs"
            zone == "Europe/Brussels" -> "Brussels"
            else -> null
        }
    }
    private val nl = Locale.forLanguageTag("nl")

    @Test fun theZonesAreTheRegionsAndUtcWithReadableNames() {
        val all = zones.all(Locale.ENGLISH)
        assertTrue(all.any { it.zone == "Asia/Tokyo" && it.city == "Tokyo" && it.region == "Asia" })
        assertTrue(all.any { it.zone == "America/Argentina/Buenos_Aires" && it.city == "Buenos Aires" })
        assertTrue(all.any { it.zone == "UTC" })
        assertTrue("no Etc or legacy ids", all.filter { !it.alias }.none { it.zone.startsWith("Etc/") || it.zone.startsWith("US/") || it.zone == "CET" })
        assertEquals("by city", all.map { WorldZones.fold(it.city) }.sorted(), all.map { WorldZones.fold(it.city) })
        assertEquals("one row each", all.size, all.map { it.key }.toSet().size)
    }

    @Test fun aZoneWithItsCasioCityCarriesItsNumberAndCasioOnlyCitiesAreThere() {
        val all = zones.all(Locale.ENGLISH)
        val tokyo = all.first { it.zone == "Asia/Tokyo" && !it.alias }
        assertEquals(281, tokyo.cityNumber)
        assertEquals(WorldCity(1, "Tokyo", "Asia/Tokyo", 281), tokyo.pick(1))
        val osaka = all.single { it.city == "Osaka" }
        assertEquals("Asia/Tokyo", osaka.zone)
        assertEquals(211, osaka.cityNumber)
        assertTrue(osaka.alias)
        assertEquals(WorldCity(2, "Osaka", "Asia/Tokyo", 211), osaka.pick(2))
        assertTrue(all.any { it.city == "San Francisco" && it.zone == "America/Los_Angeles" })
        assertTrue("Baker Island has no region zone", all.any { it.city == "Baker Island" && it.zone == "Etc/GMT+12" })
        assertNull("a zone without a Casio city", all.first { it.zone == "Antarctica/Troll" }.cityNumber)
        // A zone whose Casio city has another name: the zone without a number, the city as its own row.
        assertNull(all.first { it.zone == "America/Jamaica" && !it.alias }.cityNumber)
        assertTrue(all.any { it.city == "Kingston" && it.zone == "America/Jamaica" })
    }

    @Test fun searchFindsCasioCitiesByName() {
        val all = zones.all(nl)
        assertEquals("Osaka", zones.search(all, "osaka").first().city)
        assertEquals("America/Los_Angeles", zones.search(all, "san fran").first().zone)
        assertTrue(zones.search(all, "milan").any { it.zone == "Europe/Rome" && it.cityNumber == 187 })
    }

    @Test fun searchFindsByOffset() {
        val all = zones.all(Locale.ENGLISH)
        val summer = Instant.parse("2026-07-15T12:00:00Z")
        val india = zones.search(all, "+5:30", summer)
        assertTrue(india.isNotEmpty() && india.all { it.zone in setOf("Asia/Kolkata", "Asia/Calcutta", "Asia/Colombo") })
        assertTrue(zones.search(all, "UTC+9", summer).any { it.zone == "Asia/Tokyo" })
        assertTrue(zones.search(all, "utc+9", summer).any { it.city == "Osaka" })
        // In the summer Brussels is UTC+2 now, UTC+1 by its standard time: both find it, at the offset of now first.
        val one = zones.search(all, "GMT+1", summer)
        assertTrue(one.any { it.zone == "Europe/Brussels" })
        assertTrue(one.indexOfFirst { it.zone == "Africa/Lagos" } < one.indexOfFirst { it.zone == "Europe/Brussels" })
        assertTrue(zones.search(all, "UTC+2", summer).any { it.zone == "Europe/Brussels" })
        assertTrue(zones.search(all, "−3:30", Instant.parse("2026-01-15T12:00:00Z")).any { it.zone == "America/St_Johns" })
        assertEquals(19800, WorldZones.offsetOf("+0530"))
        assertEquals(-10800, WorldZones.offsetOf("gmt -3"))
        assertNull(WorldZones.offsetOf("UTC"))
        assertNull(WorldZones.offsetOf("+25"))
        assertNull(WorldZones.offsetOf("tokyo"))
    }

    @Test fun casioNamesReadWell() {
        assertEquals("San Francisco", WorldZones.cityName("SAN FRANCISCO"))
        assertEquals("Nuku'alofa", WorldZones.cityName("NUKU'ALOFA"))
        assertEquals("N'Djamena", WorldZones.cityName("N'DJAMENA"))
        assertEquals("St. John's", WorldZones.cityName("ST. JOHN'S"))
        assertEquals("Fort-de-France", WorldZones.cityName("FORT-DE-FRANCE"))
        assertEquals("Dar es Salaam", WorldZones.cityName("DAR ES SALAAM"))
        assertEquals("Washington DC", WorldZones.cityName("WASHINGTON DC"))
        assertEquals("La Paz", WorldZones.cityName("LA PAZ"))
    }

    @Test fun aWaitingCasioCityShowsByItsName() {
        val ui = WorldTimeUi(slots = 2, waiting = listOf(WorldCity(1, "Osaka", "Asia/Tokyo", 211), WorldCity(2, "Tokyo", "Asia/Tokyo", 281)))
        assertEquals(listOf("Osaka", "Tokyo"), ui.rows(zones, Locale.ENGLISH).map { it.name })
        assertEquals("Asia/Tokyo", zones.zoneOfWatchName("OSAKA"))
        assertEquals("1 Osaka (Asia/Tokyo, city 211)", WorldTime.describe(ui.waiting.take(1)))
    }

    @Test fun inDutchTheCityIsDutchAndTheWatchGetsTheEnglishName() {
        val brussels = zones.all(nl).first { it.zone == "Europe/Brussels" }
        assertEquals("Brussel", brussels.city)
        assertEquals("Brussels", brussels.english)
    }

    @Test fun searchFindsByEitherLanguageIdAndWithoutAccents() {
        val all = zones.all(nl)
        assertEquals("Europe/Paris", zones.search(all, "parijs").first().zone)
        assertEquals("Europe/Paris", zones.search(all, "Paris").first().zone)
        assertEquals("Europe/Brussels", zones.search(all, "brussels").first().zone)
        assertTrue(zones.search(all, "sao paulo").any { it.zone == "America/Sao_Paulo" })
        assertTrue(zones.search(all, "ho chi").any { it.zone == "Asia/Ho_Chi_Minh" })
        assertTrue(zones.search(all, "zzzz").isEmpty())
        assertEquals(all, zones.search(all, "  "))
    }

    @Test fun aWatchNameHasItsZone() {
        assertEquals("Asia/Tokyo", zones.zoneOfWatchName("TOKYO"))
        assertEquals("Europe/Amsterdam", zones.zoneOfWatchName("AMSTERDAM"))
        assertEquals("America/St_Johns", zones.zoneOfWatchName("ST.JOHN'S"))
        assertNull(zones.zoneOfWatchName("NOWHERE"))
    }

    @Test fun theOffset() {
        val winter = Instant.parse("2026-01-15T12:00:00Z")
        assertEquals("UTC+9", WorldZones.offsetText("Asia/Tokyo", winter))
        assertEquals("UTC−3:30", WorldZones.offsetText("America/St_Johns", winter))
        assertEquals("UTC", WorldZones.offsetText("UTC", winter))
    }

    @Test fun picksMergeOnePerSlotAndRoundTrip() {
        val a = WorldTime.merge(emptyList(), WorldCity(2, "Paris", "Europe/Paris"))
        val b = WorldTime.merge(a, WorldCity(1, "Tokyo", "Asia/Tokyo"))
        val c = WorldTime.merge(b, WorldCity(2, "Brussels", "Europe/Brussels"))
        assertEquals(listOf(WorldCity(1, "Tokyo", "Asia/Tokyo"), WorldCity(2, "Brussels", "Europe/Brussels")), c)
        assertEquals(c, WorldTime.decode(WorldTime.encode(c)))
        assertNull(WorldTime.decode("not json"))
        assertEquals("1 Tokyo (Asia/Tokyo), 2 Brussels (Europe/Brussels)", WorldTime.describe(c))
    }

    @Test fun theDriversAnswerForTheQueue() {
        val id = org.avmedia.gshockapi.driver.Keys.WORLD_CITY_SET.id
        assertEquals(WriteOutcome.Done, WorldTime.outcomeOf(DriverResult.Ok(Unit)))
        // No answer or no write result: the link, kept for the next connection.
        val link = WorldTime.outcomeOf(DriverResult.Failed(id, "no answer to 1D 00")) as WriteOutcome.Failed
        assertTrue(SettingReasons.onLink(link.reason))
        assertTrue(SettingReasons.onLink((WorldTime.outcomeOf(DriverResult.Unconfirmed(id)) as WriteOutcome.Failed).reason))
        // Read back otherwise, or not possible on this watch: dropped.
        val kept = WorldTime.outcomeOf(DriverResult.Failed(id, "The watch did not keep the world city.")) as WriteOutcome.Failed
        assertEquals(SettingReasons.NOT_KEPT, kept.reason)
        assertTrue(!SettingReasons.onLink((WorldTime.outcomeOf(DriverResult.Unsupported(id, "no")) as WriteOutcome.Failed).reason))
    }

    @Test fun theSlotsOfTheModels() {
        assertEquals(5, WorldTime.slots("CASIO GW-B5600"))
        assertEquals(1, WorldTime.slots("CASIO GA-B2100"))
        assertEquals(0, WorldTime.slots("CASIO GW-BX5600"))
        assertEquals(1, WorldTime.slots("CASIO DW-H5600"))
        assertEquals(1, WorldTime.slots("CASIO GBX-H5600"))
        assertEquals(0, WorldTime.slots("CASIO GBD-H2000"))
        assertEquals(0, WorldTime.slots(""))
        // Not checked on a watch yet: the H5600 family; checked: the GW-B5600.
        assertTrue(!WorldTime.checked("CASIO GBX-H5600"))
        assertTrue(WorldTime.checked("CASIO GW-B5600"))
    }

    @Test fun theRowsShowTheWatchsCitiesAndTheWaitingPicksOverThem() {
        val ui = WorldTimeUi(slots = 3, names = listOf("TOKYO", "", "NEW YORK"), waiting = listOf(WorldCity(3, "Brussels", "Europe/Brussels")))
        val rows = ui.rows(zones, Locale.ENGLISH)
        assertEquals(listOf(
            WorldTimeUi.Row(1, "Tokyo", "Asia/Tokyo", false),
            WorldTimeUi.Row(2, null, null, false),
            WorldTimeUi.Row(3, "Brussels", "Europe/Brussels", true),
        ), rows)
        assertTrue("kept, not read now", ui.stale)
        assertTrue(!ui.copy(fresh = true).stale)
        assertTrue("never read is not stale", !ui.copy(names = null).stale)
        assertEquals("never read: empty rows", listOf(null, null, null), WorldTimeUi(slots = 3).rows(zones, Locale.ENGLISH).map { it.name })
    }

    @Test fun theWatchSettingsLineNamesTheCities() {
        val ui = WorldTimeUi(slots = 3, names = listOf("TOKYO", "", "NEW YORK"))
        assertEquals("Tokyo, New York", ui.citiesLine(zones, Locale.ENGLISH))
        assertEquals("Tokyo, New York, Brussels",
            WorldTimeUi(slots = 3, names = listOf("TOKYO", "NEW YORK", ""), waiting = listOf(WorldCity(3, "Brussels", "Europe/Brussels"))).citiesLine(zones, Locale.ENGLISH))
        assertEquals("none set", "", WorldTimeUi(slots = 1, names = listOf("")).citiesLine(zones, Locale.ENGLISH))
        assertEquals("never read", null, WorldTimeUi(slots = 1).citiesLine(zones, Locale.ENGLISH))
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    /** The picks wait in the setting queue while the watch is away (they survive a restart), and go out at its next connection. */
    @Test fun aPickWhileTheWatchIsAwayWaitsAndGoesOutAtTheConnection() = runTest {
        val kv = Mem()
        var connected = false
        val written = mutableListOf<List<WorldCity>>()
        fun queue() = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { emptyMap() }, write = { _, _ -> WriteOutcome.Done },
            watch = { WatchKeys.of("AA:AA:AA:AA:AA:07") }, connected = { connected }, busy = { false }, scope = backgroundScope, log = {}, refused = {},
        ).also { q -> q.register(WorldTime.QUEUE_ID, SettingQueue.Value { v -> written += WorldTime.decode(v as String)!!; WriteOutcome.Done }) }
        val q = queue()
        val first = WorldTime.merge(emptyList(), WorldCity(1, "Tokyo", "Asia/Tokyo"))
        assertEquals(WriteOutcome.Waiting, q.changeValue(WorldTime.QUEUE_ID, WorldTime.encode(first), null))
        val both = WorldTime.merge(WorldTime.decode(q.of()[WorldTime.QUEUE_ID]!!.value as String)!!, WorldCity(2, "Paris", "Europe/Paris"))
        assertEquals(WriteOutcome.Waiting, q.changeValue(WorldTime.QUEUE_ID, WorldTime.encode(both), null))
        assertEquals(emptyList<List<WorldCity>>(), written)
        // The app restarts: the picks are still there; the watch comes.
        val again = queue()
        connected = true
        again.send()
        runCurrent()
        assertEquals(listOf(both), written)
        assertTrue(again.of().isEmpty())
        // Connected: written at once.
        assertEquals(WriteOutcome.Done, again.changeValue(WorldTime.QUEUE_ID, WorldTime.encode(first), null))
        assertEquals(first, written.last())
    }
}
