package io.github.excusemi.pulsesquared.almanac

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.services.PhoneFix
import io.github.excusemi.pulsesquared.services.PhonePosition
import io.github.excusemi.pulsesquared.services.PositionNeed
import io.github.excusemi.pulsesquared.services.PositionRules
import io.github.excusemi.pulsesquared.time.WatchTime
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.PhoneLocation
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.casio.WriteResult
import org.avmedia.gshockapi.io.AlmanacLocation
import org.avmedia.gshockapi.io.H5600SettingsIO

/**
 * The place for the sunrise and sunset of an H5600 family watch (0x24): every time sync writes one, as it writes the
 * home city's name and a name alone leaves the watch without coordinates (its sunrise shows --:--). One of the person's
 * places when chosen ([choose]); else, Automatic: the phone's position when the app may read it (the permission is never
 * asked for this by itself), else the city of the time zone ([ZoneCities]). The GBX-H5600 uses it while its own almanac
 * setting is LATEST POSITION; with SAME AS TIDE SETTINGS it takes its tide port's. Its row is on Watch settings, under
 * Time and functions. Checked on a GBX-H5600; on the DW-H5600 and GM-H5600 not yet.
 *
 * The time sync never waits for a position: it takes the newest one known, and an old one (or none) starts one cheap
 * request beside it ([refresh], GPS only on a phone set to it alone); a new place clearly elsewhere goes to the watch then. Only a sync the person asked for
 * ([personAsked]) looks further, with GPS after the network ([search]). A position found in another time zone does not count.
 */
object AlmanacPlace {
    /** The chosen place's id ([PhonePlaces]); none: Automatic. */
    const val PLACE_KEY = "almanac_place"
    /** Per watch: how the last write ended, of what ([AlmanacWritten]), and when. */
    const val WRITE_KEY = "almanac.write"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The place last confirmed by each watch (by its key) in this process: only in memory. */
    private val sent = ConcurrentHashMap<String, Pair<Double, Double>>()
    private val logged = ConcurrentHashMap<String, String>()
    private val asking = AtomicBoolean(false)

    /** The person's asks for a time sync per watch, until that sync is done; and the watches a sync asked a place for. */
    private val asked = ConcurrentHashMap<String, Long>()
    private val takes: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var cheap: Job? = null

    private val _searching = MutableStateFlow(false)
    /** A position is looked for after a time sync the person asked for. */
    val searching: StateFlow<Boolean> = _searching

    private val _version = MutableStateFlow(0)
    /** Counts the changes, for the page to read [status] again. */
    val version: StateFlow<Int> = _version

    /** The chosen place's id, also when it was removed since; null: Automatic. */
    fun chosenId(context: Context): String? = LocalDataStorage.get(context, PLACE_KEY, "")?.takeIf { it.isNotBlank() }

    private fun chosen(context: Context): Place? = chosenId(context)?.let { id -> PhonePlaces.of(context).all().firstOrNull { it.id == id } }

    /** Takes the place [id] from now on, or Automatic (null). It goes to the watch with the next time sync. */
    fun choose(context: Context, id: String?) {
        LocalDataStorage.put(context, PLACE_KEY, id.orEmpty())
        _version.update { it + 1 }
        refresh(context)
    }

    /** The place for the watch [watchName] in the time zone [zoneId], to about 1 km; null for a watch that takes none, or when there is none. */
    fun placeFor(context: Context, watchName: String, zoneId: String, has: (String) -> Boolean = ::hasAlmanac): AlmanacLocation.Place? {
        if (!has(watchName)) return null
        fun Pair<Double, Double>.from(s: AlmanacSource) = AlmanacLocation.Place(first, second, s.words)
        return chosen(context)?.let { (PhoneLocation.round(it.lat) to PhoneLocation.round(it.lon)).from(AlmanacSource.CHOSEN) }
            ?: PhonePosition.here(context)?.let { (PhoneLocation.round(it.lat) to PhoneLocation.round(it.lon)).from(AlmanacSource.PHONE) }
            ?: ZoneCities.of(zoneId)?.from(AlmanacSource.ZONE)
    }

    /** The watch [watchName] takes a place for its sunrise and sunset (the H5600 family). */
    fun hasAlmanac(watchName: String): Boolean =
        org.avmedia.gshockapi.driver.Keys.ALMANAC_LOCATION in org.avmedia.gshockapi.driver.Drivers.capabilities(watchName)

    /** What the page, the App log and the help state say for the watch with key [watch]. */
    fun status(context: Context, watch: String): AlmanacStatus {
        val chosen = chosen(context)
        val zone = TimeZone.getDefault().id
        return AlmanacRules.status(chosenId(context), chosen?.name, if (chosen != null) null else PhonePosition.here(context)?.let { it.timeMs ?: 0 },
            zone, ZoneCities.name(zone), last(context, watch))
    }

    private fun last(context: Context, watch: String): AlmanacWritten? = AppStores.watchStore(context).get(watch, WRITE_KEY)?.let { v ->
        val how = AlmanacWrite.entries.firstOrNull { it.name == v.value.substringBefore(' ') } ?: return null
        AlmanacWritten(how, v.value.substringAfter(' '), v.atMs)
    }

    /**
     * Asks for a fresh position when the newest known one is not young, as location is set on the phone: the network
     * when it is on, and then never GPS. With GPS alone it is asked only for an [automaticSync], within the limits of
     * [AlmanacRules.gpsNow]. One request at a time; none with a chosen place, without the permission, with location off or
     * when Android gives none now.
     */
    fun refresh(context: Context, automaticSync: Boolean = false): Job? {
        val app = context.applicationContext
        if (_searching.value || chosen(app) != null || !PhonePosition.granted(app) || !PhonePosition.on(app) || young(app)) return null
        val network = PhonePosition.network(app)
        if (!network && !(automaticSync && AlmanacRules.gpsNow(PhonePosition.here(app)?.ageMs(), PhonePosition.gpsFailedAgoMs(app)))) return null
        if (!PhonePosition.findable(app) || !PhonePosition.mayAskNow(app)) return null
        if (!asking.compareAndSet(false, true)) return null
        return scope.launch { find(app, PositionNeed.CHEAP, if (network) null else AlmanacRules.SEARCH_MS, asker = null) }
            // Not a finally: a job cancelled before it starts runs none.
            .also { cheap = it; it.invokeOnCompletion { asking.set(false) } }
    }

    /** One request for a position, one App log line: which source, found or not, how long, and whether the place went to a watch. */
    private suspend fun find(app: Context, need: PositionNeed, totalMs: Long?, asker: String?) {
        val asked = mutableListOf<String>()
        val found = PhonePosition.fresh(app, need, totalMs = totalMs) { provider, ms, ok ->
            asked += "${if (provider == PositionRules.GPS) "GPS" else "the network"} ${if (ok) "found it" else "gave nothing"} in ${(ms + 500) / 1000} s"
        }
        // Another place chosen meanwhile: nothing goes.
        val sentNow = found != null && chosen(app) == null && sendWhereElsewhere(app, place(found), asker)
        log("a position asked ${if (asker != null) "after your time sync" else "by itself"}: ${asked.joinToString(", ")}" + if (sentNow) "; sent to the watch" else "")
        _version.update { it + 1 }
    }

    private fun young(app: Context) = (PhonePosition.here(app)?.ageMs() ?: Long.MAX_VALUE) < AlmanacRules.YOUNG_MS

    private fun place(fix: PhoneFix) = AlmanacLocation.Place(PhoneLocation.round(fix.lat), PhoneLocation.round(fix.lon), AlmanacSource.PHONE.words)

    /** The person asked for a time sync of [watch] (its key), in the app or on the watch: a position may be looked for after it. */
    fun personAsked(watch: String) { asked[watch] = System.currentTimeMillis() }

    /** The time reached [watch]: after a sync the person asked for, [search]. The time itself never waits for a position. */
    fun timeSent(context: Context, watch: String): Job? {
        val at = asked.remove(watch) ?: return null
        return if (System.currentTimeMillis() - at < AlmanacRules.ASKED_MS && watch in takes) search(context, watch) else null
    }

    /**
     * Looks for the phone's position when the newest known one is not young: the network, then GPS, each when it is on in
     * Android's location setting, at most [AlmanacRules.SEARCH_MS]. The place goes to [watch] again when it is more than
     * about 1 km from the one sent and the watch is still linked, else with the next time sync. One App log line.
     */
    internal fun search(context: Context, watch: String): Job? {
        val app = context.applicationContext
        if (chosen(app) != null || !PhonePosition.granted(app) || young(app)) return null
        val not = when {
            !PhonePosition.on(app) -> "location is off"
            !PhonePosition.findable(app) -> "the precise location is not allowed and the phone has no network location"
            !PhonePosition.mayAskNow(app) -> "Android gives none in the background"
            else -> null
        }
        if (not != null) { log("no new position looked for, $not"); return null }
        if (!_searching.compareAndSet(false, true)) return null
        cheap?.cancel()
        return scope.launch { find(app, PositionNeed.SEARCH, AlmanacRules.SEARCH_MS, asker = watch) }
            .also { it.invokeOnCompletion { _searching.value = false } }
    }

    private fun log(line: String) = AppLog.log(LogSource.App, "Place for sunrise and sunset: $line")

    /**
     * Sends [place] once to each linked watch that has none or one clearly elsewhere; in the quiet night it waits for the
     * next time sync. The [asker] (the watch whose sync the person asked for) gets it at night too, from about 1 km. True:
     * sent to one.
     */
    private suspend fun sendWhereElsewhere(app: Context, place: AlmanacLocation.Place, asker: String? = null): Boolean {
        var any = false
        for (address in PerWatch.live()) {
            val watch = WatchIds.of(address)
            val over = if (watch == asker) AlmanacRules.MOVED_M else AlmanacRules.ELSEWHERE_M
            if (!AlmanacRules.sendsAgain(sent[watch], place.latitude to place.longitude, over) || (watch != asker && NightGuard.holdsNow(watch) != null)) continue
            runCatching {
                PerWatch.onWatch(address) {
                    if (H5600SettingsIO.isSupported()) { written(app, watch, place, H5600SettingsIO.setHomeLocation(place.latitude, place.longitude)); any = true }
                }
            }.onFailure { log("not sent again (${it.javaClass.simpleName})") }
        }
        return any
    }

    /** A write of [place] to the watch with key [watch] ended. */
    internal fun written(context: Context, watch: String, place: AlmanacLocation.Place, result: WriteResult) {
        val how = if (result.ok) AlmanacWrite.CONFIRMED else if (result.status != null) AlmanacWrite.REFUSED else AlmanacWrite.NO_RESULT
        if (result.ok) sent[watch] = place.latitude to place.longitude
        val source = AlmanacSource.entries.firstOrNull { it.words == place.from } ?: AlmanacSource.NONE
        AppStores.watchStore(context).put(watch, WRITE_KEY, "${how.name} ${AlmanacRules.used(source, chosenId(context), TimeZone.getDefault().id)}")
        report(context, watch)
        _version.update { it + 1 }
    }

    /** The state as one App log line, when it is another than the last one. */
    private fun report(context: Context, watch: String) {
        val words = AlmanacRules.words(status(context, watch))
        if (logged.put(watch, words) != words) AppLog.log(LogSource.App, words)
    }

    /** At the app's start: the library asks for the place at each time sync, and tells how its write ended. */
    fun install(context: Context) {
        val app = context.applicationContext
        AlmanacLocation.provider = { name, zone ->
            runCatching {
                placeFor(app, name, zone).also { place ->
                    if (hasAlmanac(name)) {
                        if (place == null) takes += WatchTime.keyOf("")
                        refresh(app, automaticSync = true)
                        // With a place the write's end reports.
                        if (place == null) report(app, WatchTime.keyOf(""))
                    }
                }
            }.getOrNull()
        }
        AlmanacLocation.onWritten = { link, place, result -> runCatching { WatchTime.keyOf(link).let { takes += it; written(app, it, place, result) } } }
    }
}
