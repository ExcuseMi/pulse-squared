package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import timber.log.Timber

/**
 * Where a calendar comes from: the phone's own (Android's calendar provider), an ICS link the person added, or a
 * plugin that publishes it (the app's data side, never in the runtime's own list for JS plugins).
 */
enum class CalendarSource(val json: String) { PHONE("phone"), LINK("link"), PLUGIN("plugin") }

/**
 * A calendar plugins may see ([JsCalendar.LIST]): [id] is `phone:<n>` or `link:<id>` (a plugin's: `plugin:<plugin>.<id>`
 * or `js:<plugin>.<id>`). [work]: the person marked it as work. [plugin]: the name of the plugin that publishes it.
 */
data class CalendarInfo(val id: String, val name: String, val source: CalendarSource, val work: Boolean = false, val plugin: String? = null)

/** One event as plugins get it: times in epoch milliseconds (an all-day event: from local midnight, [end] excluded), [reminders] minutes before. */
data class CalEvent(
    val id: String, val calendarId: String, val calendar: String, val title: String, val start: Long, val end: Long,
    val allDay: Boolean, val location: String, val reminders: List<Int>,
    /** Its calendar is marked as work: no reminder in the weekend or on holiday. */
    val work: Boolean = false,
    /** A to-do of a link (VTODO): [start] = [end] = its due moment. */
    val todo: Boolean = false,
    /** The person said no to it (the phone's calendar says so): the wake-up alarm does not count it. */
    val declined: Boolean = false,
)

/** A stretch of time when work is quiet: the weekend or a holiday; [key] names it (one per weekend or holiday), for a line once per window. */
data class QuietWindow(val holiday: Boolean, val key: String)

/** Whether work is quiet at a time (epoch ms): the app answers from the weekend and holiday mode. Null: it is not. */
fun interface WorkQuietness {
    fun at(epochMs: Long): QuietWindow?
}

/** The calendars the person shared with plugins, as the services read them. */
interface SharedCalendars {
    fun calendars(): List<CalendarInfo>

    /** The events overlapping [from, to) (epoch ms) of the calendars named by [filter] (id or name, any case; null: all), oldest first. */
    fun events(from: Long, to: Long, filter: Set<String>? = null): List<CalEvent>
}

/** A phone calendar as the Calendars page lists it. */
data class PhoneCalendar(val id: String, val name: String, val account: String)

/** The phone's calendar provider; a fake in tests. */
interface PhoneCalendarSource {
    fun hasPermission(): Boolean

    /** Every calendar the phone has (needs the permission, else empty). */
    fun calendars(): List<PhoneCalendar>

    /** The events of the calendars [ids] overlapping [from, to), with their own reminder minutes; [zone] is where an all-day event starts. */
    fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId): List<CalEvent>
}

/** An ICS link as stored: its address is a secret (it may carry a token), the rest is shown. */
data class CalendarLink(
    val id: String, val name: String, val url: String?, val fetchedAt: Long?, val error: String?,
    /** The server's ETag and Last-Modified of the copy kept: the next fetch asks only for a change (a 304 has no body). */
    val etag: String? = null, val lastModified: String? = null,
)

/**
 * The runtime's calendar settings, in its own storage ([PluginStorage]): enabled phone calendars and the links. Every
 * call holds the store's lock: the page, the plugins' requests and the refresh run on different threads.
 */
class CalendarStore(private val storage: PluginStorage, private val cacheDir: File?) {
    private val gson = Gson()
    private val memory = mutableMapOf<String, String>()

    @Synchronized fun enabledPhone(): Set<String> = storage.get(PHONE_KEY)?.let { runCatching { gson.fromJson(it, Array<String>::class.java).toSet() }.getOrNull() }.orEmpty()

    /** The calendars marked as work: `phone:<n>` and `link:<id>`. */
    @Synchronized fun work(): Set<String> = storage.get(WORK_KEY)?.let { runCatching { gson.fromJson(it, Array<String>::class.java).toSet() }.getOrNull() }.orEmpty()

    @Synchronized fun setWork(ids: Set<String>) { if (ids.isEmpty()) storage.delete(WORK_KEY) else storage.put(WORK_KEY, gson.toJson(ids.sorted())) }

    @Synchronized fun setEnabledPhone(ids: Set<String>) { if (ids.isEmpty()) storage.delete(PHONE_KEY) else storage.put(PHONE_KEY, gson.toJson(ids.sorted())) }

    @Synchronized fun links(): List<CalendarLink> = ids().mapNotNull { id ->
        val meta = storage.get(metaKey(id))?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: return@mapNotNull null
        CalendarLink(
            id, meta.get("name")?.asString.orEmpty(), storage.get(urlKey(id)),
            meta.get("at")?.takeIf { !it.isJsonNull }?.asLong, meta.get("error")?.takeIf { !it.isJsonNull }?.asString,
            meta.get("etag")?.takeIf { !it.isJsonNull }?.asString, meta.get("lm")?.takeIf { !it.isJsonNull }?.asString,
        )
    }

    @Synchronized fun add(name: String, url: String): CalendarLink {
        val id = "l" + java.lang.Long.toString(System.nanoTime() and 0xFFFFFFFFFFL, 36)
        storage.put(urlKey(id), url)
        val link = CalendarLink(id, name, url, null, null)
        storage.put(metaKey(id), metaJson(link))
        storage.put(INDEX_KEY, gson.toJson(ids() + id))
        return link
    }

    /**
     * Changes a link in place: its id stays, so its reminders, Work mark and kept copy stay too. [url] null keeps the
     * address; a new address drops the error and the copy's validators (the next fetch takes the whole body).
     */
    @Synchronized fun update(id: String, name: String, url: String?): CalendarLink? {
        val link = links().firstOrNull { it.id == id } ?: return null
        val changed = url != null && url != link.url
        if (url != null) storage.put(urlKey(id), url)
        val next = if (changed) link.copy(name = name, url = url, error = null, etag = null, lastModified = null) else link.copy(name = name)
        storage.put(metaKey(id), metaJson(next))
        return next
    }

    /**
     * Sets the address of link [id] (Remote help restoring one left out of an export or a backup); the fetch validators
     * of the address before go with it. Null when there is no such link.
     */
    @Synchronized fun setUrl(id: String, url: String): CalendarLink? {
        val link = links().firstOrNull { it.id == id } ?: return null
        storage.put(urlKey(id), url)
        val next = link.copy(url = url, error = null, etag = null, lastModified = null)
        storage.put(metaKey(id), metaJson(next))
        return next
    }

    @Synchronized fun remove(id: String) {
        storage.delete(urlKey(id)); storage.delete(metaKey(id))
        storage.put(INDEX_KEY, gson.toJson(ids() - id))
        if (ids().isEmpty()) storage.delete(INDEX_KEY)
        setWork(work() - "link:$id")
        memory.remove(id)
        cacheFile(id)?.delete()
    }

    /**
     * Notes the result of a fetch: [body] kept (a failed fetch keeps the earlier body), [error] shown. A new body keeps
     * its [etag] and [lastModified]; an unchanged one (no body, no error) keeps the ones it had.
     */
    @Synchronized fun fetched(id: String, at: Long, body: String?, error: String?, etag: String? = null, lastModified: String? = null) {
        val link = links().firstOrNull { it.id == id } ?: return
        if (body != null) { memory[id] = body; cacheFile(id)?.let { f -> runCatching { f.parentFile?.mkdirs(); f.writeText(body) } } }
        val kept = if (body != null) link.copy(etag = etag, lastModified = lastModified) else link
        storage.put(metaKey(id), metaJson(kept.copy(fetchedAt = if (error == null) at else link.fetchedAt, error = error)))
    }

    /** The last body fetched for [id]; null when never fetched. */
    @Synchronized fun body(id: String): String? = memory[id] ?: cacheFile(id)?.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }?.also { memory[id] = it }

    private fun ids(): List<String> = storage.get(INDEX_KEY)?.let { runCatching { gson.fromJson(it, Array<String>::class.java).toList() }.getOrNull() }.orEmpty()
    private fun metaJson(l: CalendarLink) = JsonObject().apply {
        addProperty("name", l.name); l.fetchedAt?.let { addProperty("at", it) }; l.error?.let { addProperty("error", it) }
        l.etag?.let { addProperty("etag", it) }; l.lastModified?.let { addProperty("lm", it) }
    }.toString()
    private fun cacheFile(id: String): File? = cacheDir?.let { File(it, "$id.ics") }

    companion object {
        const val PHONE_KEY = "calendar.phone.enabled"
        const val INDEX_KEY = "calendar.links"
        const val WORK_KEY = "calendar.work"
        // The address of a link may hold a secret token: its key names a secret, so Export data leaves it out (ExportRules).
        fun urlKey(id: String) = "calendar.link.$id.secret_url"
        fun metaKey(id: String) = "calendar.link.$id.meta"
    }
}

/** An ICS link address: webcal turned into https; null when it is not an https/webcal address. */
object CalendarUrl {
    fun normalize(input: String): String? {
        var s = input.trim()
        val lower = s.lowercase()
        s = when {
            lower.startsWith("webcals://") -> "https://" + s.substring(10)
            lower.startsWith("webcal://") -> "https://" + s.substring(9)
            else -> s
        }
        if (!s.lowercase().startsWith("https://")) return null
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        return s.takeIf { !uri.host.isNullOrBlank() }
    }
}

/** The ETag and Last-Modified of the copy kept, sent as If-None-Match and If-Modified-Since. */
data class IcsValidators(val etag: String?, val lastModified: String?)

/** A conditional fetch's answer: a new body with its validators, or the kept copy still holds (304, no body). */
sealed class IcsResult {
    data class Body(val text: String, val etag: String? = null, val lastModified: String? = null) : IcsResult()
    data object NotModified : IcsResult()
}

/** Fetching an ICS link: https only, at most [Ics.MAX_BYTES], a few seconds. A fake in tests. */
fun interface IcsFetcher {
    /** The body, or an [IcsFetchError] with a reason code: `http:<status>`, `too_large`, `not_calendar`, `offline`, `not_an_address` (the Calendars page words them). */
    fun fetch(url: String): String

    /** As [fetch], asking only for a change of the copy [kept] describes (null: the whole body). */
    fun fetchIf(url: String, kept: IcsValidators?): IcsResult = IcsResult.Body(fetch(url))
}

class IcsFetchError(message: String) : Exception(message)

/**
 * Fetching over HTTP: [connectMs] to connect, [readMs] per read, and [totalMs] for the whole fetch, checked between
 * reads (a body that is complete is kept), so a server that trickles its answer ends with `too_slow` instead of
 * holding the fetch lock for minutes.
 */
open class IcsHttpFetcher(
    private val connectMs: Int = 10_000,
    private val readMs: Int = 10_000,
    private val totalMs: Long = 20_000L,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : IcsFetcher {
    override fun fetch(url: String): String = (fetchIf(url, null) as IcsResult.Body).text

    override fun fetchIf(url: String, kept: IcsValidators?): IcsResult {
        val deadline = now() + totalMs
        fun inTime() { if (now() > deadline) throw IcsFetchError("too_slow") }
        val c = try { URL(url).openConnection() as HttpURLConnection } catch (e: Exception) { throw IcsFetchError("not_an_address") }
        try {
            c.connectTimeout = connectMs; c.readTimeout = readMs
            c.setRequestProperty("User-Agent", "Pulse Squared"); c.setRequestProperty("Accept", "text/calendar, text/plain, */*")
            kept?.etag?.let { c.setRequestProperty("If-None-Match", it) }
            kept?.lastModified?.let { c.setRequestProperty("If-Modified-Since", it) }
            val code = try { c.responseCode } catch (e: java.io.IOException) { throw IcsFetchError("offline") }
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && kept != null) return IcsResult.NotModified
            if (code !in 200..299) throw IcsFetchError("http:$code")
            val declared = c.contentLengthLong
            if (declared > Ics.MAX_BYTES) throw IcsFetchError("too_large")
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > Ics.MAX_BYTES) throw IcsFetchError("too_large")
                    // A body that is complete (its end of stream, or its declared length) is kept past the deadline.
                    if (declared >= 0 && out.size() >= declared) break
                    inTime()
                }
            }
            val text = out.toString(Charsets.UTF_8)
            if (!text.contains("BEGIN:VCALENDAR", ignoreCase = true)) throw IcsFetchError("not_calendar")
            return IcsResult.Body(text, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
        } catch (e: IcsFetchError) { throw e
        } catch (e: java.io.IOException) { throw IcsFetchError("offline") } finally { c.disconnect() }
    }
}

object UrlIcsFetcher : IcsHttpFetcher()

/**
 * The calendars shared with plugins: the phone calendars the person switched on and the ICS links, with the links
 * fetched every [REFRESH_MS] and when the app opens ([refreshDue]), each fetch conditional (an unchanged link is a 304
 * without a body), and only while something uses calendars ([inUse]). Nothing leaves the phone from here.
 *
 * Used from several threads at once (the page, plugins' requests, the wake-up, the alarm): the settings and the parsed
 * feeds are behind locks held for a moment, and fetching has a lock of its own ([fetching]) that readers never wait
 * for, so a slow server holds up no request. A lock and not a coroutine Mutex: these calls do not suspend.
 */
class CalendarHub(
    private val store: CalendarStore,
    private val phone: PhoneCalendarSource,
    private val fetcher: IcsFetcher = UrlIcsFetcher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : SharedCalendars {
    private val parsed = mutableMapOf<String, Pair<String, IcsFeed>>()

    /** One fetch at a time: a forced [refreshDue] waits for the running one, a due one skips while one runs. */
    private val fetching = java.util.concurrent.locks.ReentrantLock()
    private val settings = Any()

    /** A change of what is shared or fetched (the page reads it again). */
    @Volatile var onChange: () -> Unit = {}

    /** Whether a plugin or a feature of the app uses the calendars: while none does, [refreshDue] fetches nothing. */
    @Volatile var inUse: () -> Boolean = { true }

    /** The last "unused" state said in the App log (a line when it changes, not at every wake-up). */
    @Volatile private var saidUnused = false

    /** The fetch lines go under the runtime's tag; they name the link, never its address (it may hold a token). */
    private val log get() = Timber.tag(JsRuntimePlugin.RUNTIME_ID)

    fun hasPhonePermission(): Boolean = phone.hasPermission()

    /** The phone's calendars with whether each is shared; empty without the permission. */
    fun phoneCalendars(): List<Pair<PhoneCalendar, Boolean>> {
        val on = store.enabledPhone()
        return phone.calendars().map { it to (it.id in on) }
    }

    fun setPhone(id: String, on: Boolean) {
        synchronized(settings) { store.setEnabledPhone(if (on) store.enabledPhone() + id else store.enabledPhone() - id) }
        onChange()
    }

    /** The calendars marked as work (`phone:<n>`, `link:<id>`). */
    fun workIds(): Set<String> = store.work()

    fun setWork(calendarId: String, on: Boolean) {
        synchronized(settings) { store.setWork(if (on) store.work() + calendarId else store.work() - calendarId) }
        onChange()
    }

    fun links(): List<CalendarLink> = store.links()

    /** Adds a link and fetches it; the reason when the address is refused. */
    fun addLink(name: String, url: String): String? {
        val u = CalendarUrl.normalize(url) ?: return "not_https"
        val link = store.add(name.trim().ifEmpty { URI(u).host }, u)
        refresh(link)
        return null
    }

    /**
     * Changes link [id]'s name and address in place and fetches it; a blank [url] keeps the address there. The reason
     * when refused: "not_https", or "unknown" for a link that is gone.
     */
    fun editLink(id: String, name: String, url: String): String? {
        val u = if (url.isBlank()) null else CalendarUrl.normalize(url) ?: return "not_https"
        val old = store.links().firstOrNull { it.id == id } ?: return "unknown"
        val link = store.update(id, name.trim().ifEmpty { old.name }, u) ?: return "unknown"
        synchronized(parsed) { parsed.remove(id) }
        // The App log names the link, never its address.
        Timber.i("Calendar link ${link.name}: edited (${if (u != null && u != old.url) "new address" else "same address"})")
        refresh(link)
        return null
    }

    /** Sets the address of link [id] and fetches it (Remote help); the reason when refused: `not_https`, `no_link`. */
    fun setLinkAddress(id: String, url: String): String? {
        val u = CalendarUrl.normalize(url) ?: return "not_https"
        val link = store.setUrl(id, u) ?: return "no_link"
        synchronized(parsed) { parsed.remove(id) }
        refresh(link)
        return null
    }

    fun removeLink(id: String) { store.remove(id); synchronized(parsed) { parsed.remove(id) }; onChange() }

    /** Fetches [link] now; the result is kept (and its error shown). */
    fun refresh(link: CalendarLink) {
        fetching.lock()
        try {
            val url = link.url
            val started = clock()
            fun took() = " (${clock() - started} ms)"
            // The App log names the link and its result, never its address (it may hold a token).
            if (url == null) { store.fetched(link.id, clock(), null, "address_missing"); log.w(CalendarNotes.notFetched(link.name, "address_missing")) }
            else try {
                // Conditional only while the copy is kept (on disk or in memory): without it the whole body is needed.
                val kept = IcsValidators(link.etag, link.lastModified).takeIf { (it.etag != null || it.lastModified != null) && store.body(link.id) != null }
                when (val r = fetcher.fetchIf(url, kept)) {
                    IcsResult.NotModified -> {
                        store.fetched(link.id, clock(), null, null)
                        log.i(CalendarNotes.unchanged(link.name) + took())
                    }
                    is IcsResult.Body -> {
                        store.fetched(link.id, clock(), r.text, null, r.etag, r.lastModified)
                        val count = runCatching { feed(link.id, zone())?.size ?: 0 }
                        log.i(CalendarNotes.fetched(link.name, count.getOrNull(), count.exceptionOrNull()?.javaClass?.simpleName) + took())
                    }
                }
            } catch (e: IcsFetchError) {
                store.fetched(link.id, clock(), null, e.message ?: "failed")
                log.w(CalendarNotes.notFetched(link.name, e.message ?: "failed") + took())
            } catch (e: Exception) {
                store.fetched(link.id, clock(), null, "failed")
                log.w(CalendarNotes.notFetched(link.name, "failed: ${e.javaClass.simpleName}") + took())
            }
        } finally {
            fetching.unlock()
        }
        onChange()
    }

    /**
     * Fetches the links not fetched for [REFRESH_MS] while something uses them ([inUse]; [force]: always); true when
     * there are any links. A due refresh while a fetch runs returns at once: that fetch brings the links up to date.
     */
    fun refreshDue(force: Boolean = false): Boolean {
        if (force) fetching.lock()
        else if (!fetching.tryLock()) { log.i(CalendarNotes.BUSY); return store.links().isNotEmpty() }
        try {
            // Read under the lock: what a refresh before this one fetched is not due any more.
            val links = store.links()
            if (!force && links.isNotEmpty()) {
                val unused = !runCatching { inUse() }.getOrDefault(true)
                if (unused != saidUnused) { saidUnused = unused; if (unused) log.i(CalendarNotes.UNUSED) }
                if (unused) return true
            }
            links.filter { force || it.fetchedAt == null || clock() - it.fetchedAt >= REFRESH_MS || (it.error != null && clock() - it.fetchedAt >= RETRY_MS) }.forEach(::refresh)
            return links.isNotEmpty()
        } finally {
            fetching.unlock()
        }
    }

    override fun calendars(): List<CalendarInfo> {
        val enabled = enabledPhone()
        val work = store.work()
        return enabled.map { CalendarInfo("phone:${it.id}", it.name, CalendarSource.PHONE, "phone:${it.id}" in work) } +
            store.links().map { CalendarInfo("link:${it.id}", it.name, CalendarSource.LINK, "link:${it.id}" in work) }
    }

    private fun enabledPhone(): List<PhoneCalendar> {
        val on = store.enabledPhone()
        return if (on.isEmpty() || !phone.hasPermission()) emptyList() else phone.calendars().filter { it.id in on }
    }

    override fun events(from: Long, to: Long, filter: Set<String>?): List<CalEvent> {
        val z = zone()
        val want = filter?.map { it.lowercase() }?.toSet()
        fun wanted(info: CalendarInfo) = want == null || info.id.lowercase() in want || info.name.lowercase() in want
        val work = store.work()
        val out = mutableListOf<CalEvent>()
        // Each source on its own: one that cannot be read (the provider, a feed) gives nothing, the others their events.
        runCatching {
            val phones = enabledPhone().filter { wanted(CalendarInfo("phone:${it.id}", it.name, CalendarSource.PHONE)) }
            if (phones.isNotEmpty()) out += phone.events(phones.mapTo(HashSet()) { it.id }, phones.associate { it.id to it.name }, from, to, z)
        }
        for (l in store.links()) {
            if (!wanted(CalendarInfo("link:${l.id}", l.name, CalendarSource.LINK))) continue
            runCatching {
                feed(l.id, z)?.between(from, to, clock())?.map { i -> CalEvent("link:${l.id}:${i.id}", "link:${l.id}", l.name, i.title, i.start, i.end, i.allDay, i.location, emptyList(), todo = i.todo) }
            }.getOrNull()?.let { out += it }
        }
        return out.map { it.copy(work = it.calendarId in work) }.sortedBy { it.start }
    }

    /**
     * Remote help's view of the shared calendars: id, name, source, work, and for a link when it was fetched, its error
     * and its events in the next 24 hours. No address, no event titles.
     */
    fun stateJson(): JsonArray {
        val now = clock()
        val soon = runCatching { events(now, now + CalendarLead.HORIZON_MS, null) }.getOrNull()?.groupingBy { it.calendarId }?.eachCount()
        val links = store.links().associateBy { "link:${it.id}" }
        return JsonArray().also { a ->
            calendars().forEach { c ->
                a.add(JsonObject().apply {
                    addProperty("id", c.id); addProperty("name", c.name); addProperty("source", c.source.json); addProperty("work", c.work)
                    links[c.id]?.let { l ->
                        addProperty("fetchedAt", l.fetchedAt?.let { java.time.Instant.ofEpochMilli(it).toString() })
                        addProperty("error", l.error)
                        addProperty("next24h", soon?.get(c.id) ?: 0)
                    }
                })
            }
        }
    }

    private fun feed(id: String, zone: ZoneId): IcsFeed? {
        val body = store.body(id) ?: return null
        synchronized(parsed) { parsed[id] }?.takeIf { it.first === body }?.let { return it.second }
        // Parsed outside the lock (a large feed takes a moment); two readers at once parse twice, the last one stays.
        return Ics.parse(body, zone).also { synchronized(parsed) { parsed[id] = body to it } }
    }

    companion object {
        /** Hourly: each fetch is conditional, so an unchanged link costs a 304 without a body. */
        const val REFRESH_MS = 3_600_000L
        /** A link that failed is tried again after this, at the next wake-up or opening. */
        const val RETRY_MS = 30 * 60_000L
    }
}

/** `calendar.events` and `calendar.list` for JS plugins (permission `read:CALENDAR`): requests of the runtime, served from [SharedCalendars]. */
object JsCalendar {
    const val NAME = "calendar"
    const val EVENTS = "calendar.events"
    const val LIST = "calendar.list"
    const val KIND = "CALENDAR"
    /** The event a plugin receives some minutes before an event starts (a kind of the runtime, not of the activity log). */
    const val SOON = "CALENDAR_EVENT_SOON"
    const val MAX_DAYS = 62L
    const val MAX_WAITING = 4
    const val PER_MINUTE = 30
    const val PER_HOUR = 600
    /** The most events in one answer; a longer list is refused, not cut. */
    const val MAX_EVENTS = 2_000
    /** `calendarLeadMinutes` in the manifest: at most this many values, each 0 to [MAX_LEAD]. */
    const val MAX_LEADS = 3
    const val MAX_LEAD = 1440

    val PERMISSION = JsState.PREFIX + KIND

    private val gson = Gson()

    private fun time(e: com.google.gson.JsonElement?, end: Boolean, zone: ZoneId): Long? {
        if (e == null || e.isJsonNull || !e.isJsonPrimitive) return null
        val p = e.asJsonPrimitive
        if (p.isNumber) return p.asLong
        val t = p.asString
        return if (t.contains('T')) runCatching { LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        else runCatching { LocalDate.parse(t).let { if (end) it.plusDays(1) else it }.atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    /** [argsJson] of `calendar.events` as a request, else [JsRefused]; [allowed] is the permission check. */
    fun parse(name: String, argsJson: String, zone: ZoneId, allowed: () -> String?): CalendarRequest {
        allowed()?.let { throw JsRefused(it) }
        if (name == LIST) return CalendarRequest(false, 0, 0, null)
        val a = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("calendar.events: bad arguments")
        val from = time(a.get("from"), false, zone) ?: throw JsRefused("calendar.events: from as epoch milliseconds, \"YYYY-MM-DD\" or \"YYYY-MM-DDTHH:MM\"")
        val to = time(a.get("to"), true, zone) ?: throw JsRefused("calendar.events: to as epoch milliseconds, \"YYYY-MM-DD\" or \"YYYY-MM-DDTHH:MM\"")
        if (to <= from) throw JsRefused("calendar.events: to after from")
        if (to - from > MAX_DAYS * 86_400_000L) throw JsRefused("calendar.events: at most $MAX_DAYS days")
        // A name or an id each, or what a calendar setting gives: {id, name} (its id counts, so a renamed calendar stays).
        val calendars = a.get("calendars")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { c ->
            if (c.isJsonPrimitive) c.asString else (c as? JsonObject)?.get("id")?.takeIf { x -> x.isJsonPrimitive }?.asString
        }?.toSet()
        return CalendarRequest(true, from, to, calendars)
    }

    /** The answer to [r]: `{events: [...]}` or `{calendars: [...]}`; a [Served] that is not ok says why. */
    fun serve(r: CalendarRequest, source: SharedCalendars?): Served = try {
        answer(r, source)
    } catch (e: Exception) {
        Served(false, "calendar: could not be read", r.describe() + ": ${e.javaClass.simpleName}")
    }

    private fun answer(r: CalendarRequest, source: SharedCalendars?): Served {
        val src = source ?: return Served(false, "calendar: not available", "calendar: not available")
        return if (!r.events) Served(true, JsonObject().apply { add("calendars", calendarsJson(src.calendars())) }.toString(), "calendar.list")
        else {
            val events = src.events(r.from, r.to, r.calendars)
            if (events.size > MAX_EVENTS) Served(false, "calendar: more than $MAX_EVENTS events, ask for a shorter range", "calendar.events: too many")
            else Served(true, JsonObject().apply { add("events", eventsJson(events)) }.toString(), "calendar.events: ${events.size}")
        }
    }

    fun calendarsJson(list: List<CalendarInfo>): JsonArray = JsonArray().also { a ->
        list.forEach { c -> a.add(JsonObject().apply { addProperty("id", c.id); addProperty("name", c.name); addProperty("source", c.source.json); addProperty("work", c.work) }) }
    }

    fun eventJson(e: CalEvent): JsonObject = JsonObject().apply {
        addProperty("id", e.id); addProperty("calendar", e.calendar); addProperty("calendarId", e.calendarId); addProperty("title", e.title)
        addProperty("start", e.start); addProperty("end", e.end); addProperty("allDay", e.allDay); addProperty("location", e.location); addProperty("work", e.work)
        add("reminders", gson.toJsonTree(e.reminders))
    }

    fun eventsJson(list: List<CalEvent>): JsonArray = JsonArray().also { a -> list.forEach { a.add(eventJson(it)) } }

    /** The handler's event for [d]: the activity log's shape, with `payload: {event, leadMinutes}`. */
    fun soonJson(d: CalendarLead.Due, now: Long): String = JsonObject().apply {
        addProperty("id", "calendar:${d.key}"); addProperty("kind", SOON); addProperty("family", "PHONE")
        add("actor", JsonObject().apply { addProperty("type", "PHONE"); addProperty("id", "calendar"); addProperty("name", "Calendar") })
        add("fields", JsonObject().apply { addProperty("lead_minutes", d.lead); addProperty("title", d.event.title); addProperty("all_day", d.event.allDay) })
        addProperty("time", now)
        add("payload", JsonObject().apply { add("event", eventJson(d.event)); addProperty("leadMinutes", d.lead) })
    }.toString()

    /** A sample for a dry run. */
    fun sampleSoon(now: Long): String = soonJson(CalendarLead.Due(CalEvent("link:sample:1@${now + 600_000}", "link:sample", "Sample", "Sample event", now + 600_000, now + 3_600_000, false, "", emptyList()), 10, now), now)
}

/** One `calendar.events` / `calendar.list` request a plugin made, checked ([JsCalendar.parse]). */
data class CalendarRequest(val events: Boolean, val from: Long, val to: Long, val calendars: Set<String>?) {
    fun describe(): String = if (events) "calendar.events ${from}..${to}" + (calendars?.let { " in ${it.size} calendars" } ?: "") else "calendar.list"
}

/** The App log's calendar lines: names and counts, never a link's address or an event's title. Pure. */
object CalendarNotes {
    fun fetched(name: String, events: Int?, failure: String?): String =
        if (events != null) "Calendar link $name: fetched, $events events" else "Calendar link $name: fetched, could not be read ($failure)"

    fun notFetched(name: String, error: String) = "Calendar link $name: not fetched ($error)"

    fun unchanged(name: String) = "Calendar link $name: unchanged (304)"

    const val UNUSED = "Calendar links: not fetched, no feature or plugin uses calendars"

    const val BUSY = "Calendar links: a fetch is under way, not started again"

    /** [holiday]: why the held ones are held (null: none held). */
    fun due(plugin: String, due: Int, held: Int, holiday: Boolean?): String =
        "Calendar reminders: $due due for $plugin, $held held back" + (holiday?.let { if (it) " (holiday)" else " (weekend)" } ?: "")

    fun handed(plugin: String, d: CalendarLead.Due): String = "Calendar reminders: one handed to $plugin (${d.lead} min before, ${d.event.calendarId})"

    fun next(plugin: String, at: Long?, zone: ZoneId, events: Int, calendars: Int): String =
        if (at != null) "Calendar reminders: next at ${java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalTime().format(HH_MM)} ($plugin)"
        else "Calendar reminders: none in the next 24 hours ($events events seen in $calendars calendars)"

    private val HH_MM = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

    /** The next delivery per plugin as last logged: [changed] says whether a new one is worth a line. */
    class NextLog {
        @Volatile var last: Map<String, Long?> = emptyMap()
            private set

        /** True when [at] differs from what was last noted for [plugin] (or nothing was), and notes it. */
        @Synchronized fun changed(plugin: String, at: Long?): Boolean {
            if (plugin in last && last[plugin] == at) return false
            last = last + (plugin to at)
            return true
        }

        /** Forgets the plugins not in [running]. */
        @Synchronized fun keep(running: Set<String>) { last = last.filterKeys { it in running } }
    }
}

/**
 * When `CALENDAR_EVENT_SOON` is delivered: for each event starting in the next [HORIZON_MS], at its start minus each
 * lead the plugin declared (`calendarLeadMinutes`). A delivery the app is late for by up to [LATE_MS] (its wake-up
 * runs every 15 minutes) still happens, but a lead before an event that has started does not. Pure.
 */
object CalendarLead {
    const val HORIZON_MS = 24 * 3_600_000L
    const val LATE_MS = 20 * 60_000L

    data class Due(val event: CalEvent, val lead: Int, val fireAt: Long) {
        /** What makes this delivery one: it is made once. */
        val key: String get() = "${event.id}|$lead"
    }

    data class Plan(val due: List<Due>, val nextAt: Long?)

    /** The deliveries due at [now] (not in [done]) and the time of the next one, from [events] (any; those outside the 24 hours are skipped). */
    fun plan(events: List<CalEvent>, leads: List<Int>, now: Long, done: Set<String> = emptySet()): Plan {
        val due = mutableListOf<Due>()
        var next: Long? = null
        for (e in events) {
            if (e.start > now + HORIZON_MS || e.start < now - LATE_MS) continue
            for (lead in leads.distinct()) {
                val d = Due(e, lead, e.start - lead * 60_000L)
                if (d.key in done) continue
                when {
                    d.fireAt > now -> next = minOf(next ?: Long.MAX_VALUE, d.fireAt)
                    now - d.fireAt <= LATE_MS && (lead == 0 || now < e.start) -> due += d
                }
            }
        }
        return Plan(due.sortedBy { it.fireAt }, next)
    }
}
