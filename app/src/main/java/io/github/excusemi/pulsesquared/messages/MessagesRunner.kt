package io.github.excusemi.pulsesquared.messages

import android.content.Context
import android.location.Geocoder
import android.os.Build
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Messages page's ways to send ([MessageChannels] owner "messages"): ntfy (the ntfy settings' server and token), Home
 * Assistant notify (its connection), SMS (this phone, with the SEND_SMS permission), Telegram and Nextcloud Talk (their
 * accounts in [SECRETS]) and a web link. Each is there to choose; one that is not set up says where to set it up.
 */
object MessagesRunner {
    const val OWNER = "messages"
    /** The accounts' preference file: never in a backup or an export; Remote help may restore a value (its `secrets`), never read one. */
    const val SECRETS = "message_secrets"

    /** The network; tests give a fake. */
    @Volatile var transport: HttpTransport = OkHttpTransport()

    /** How long a location may be old to fill {near} and {distance}. */
    const val FRESH_MS = 5 * 60 * 1000L

    fun store(context: Context) = MessagesStore(PrefsKeyValueStore(context.applicationContext, SECRETS))

    fun install(context: Context) {
        val c = context.applicationContext
        MessageChannels.register(OWNER) { channels(c) }
    }

    fun channels(c: Context): List<MessageChannel> {
        val settings = { runCatching { store(c).get() }.getOrDefault(MessagesSettings()) }
        val net = { transport }
        return listOf(
            HttpChannel(ChannelKind.NTFY.id, c.getString(R.string.msg_way_ntfy), "ntfy", ChannelKind.NTFY, { true }, null, net, { to, m ->
                val subs = runCatching { io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.store(c).subscriptions() }.getOrDefault(emptyList())
                val (server, headers) = NtfySend.target(to, subs)
                NtfySend.request(server, headers, to, m.subject, m.text)
            }),
            HaNotifyChannel(c.getString(R.string.msg_way_ha), { haReady(c) }) { p -> haNotify(c, p) },
            SmsChannel(c.getString(R.string.msg_way_sms), AndroidSmsPort(c)),
            HttpChannel(ChannelKind.TELEGRAM.id, c.getString(R.string.msg_way_telegram), "Telegram", ChannelKind.TELEGRAM, { settings().telegramReady },
                ChannelSetup.Messages, net, { to, m -> settings().telegramToken?.let { TelegramSend.request(it, to, m.text) } }, TelegramSend::result),
            HttpChannel(ChannelKind.NCTALK.id, c.getString(R.string.msg_way_talk), "Nextcloud Talk", ChannelKind.NCTALK, { settings().talkReady },
                ChannelSetup.Messages, net, { to, m ->
                    val s = settings()
                    val server = TalkSend.server(s.talkServer)
                    if (server == null || s.talkUser.isNullOrBlank() || s.talkPassword.isNullOrBlank()) null
                    else TalkSend.request(server, s.talkUser, s.talkPassword, to, m.text)
                }, TalkSend::result),
            HttpChannel(ChannelKind.WEB.id, c.getString(R.string.msg_way_web), "web link", ChannelKind.WEB, { true }, null, net, { to, m ->
                WebSend.request(to, m.options[MessageStep.METHOD] ?: WebSend.POST, m.options[MessageStep.BODY], m.text)
            }),
        )
    }

    /** Telegram's chats the bot has seen (after the person wrote to it): "Find my chat". Blocking. */
    fun findChats(c: Context): Result<List<TelegramSend.Chat>> {
        val token = store(c).get().telegramToken ?: return Result.failure(IllegalStateException("no token"))
        val r = transport.send(TelegramSend.updates(token))
        return if (r.ok) Result.success(TelegramSend.chats(r.body)) else Result.failure(IllegalStateException(
            if (r.code == 401 || r.code == 404) "token" else if (r.code == 0) "network" else "HTTP ${r.code}"))
    }

    /** The Nextcloud Talk user's conversations: "Pick a conversation". Blocking. */
    fun findTalkRooms(c: Context): TalkSend.Rooms {
        val s = store(c).get()
        val server = TalkSend.server(s.talkServer)
        if (server == null || s.talkUser.isNullOrBlank() || s.talkPassword.isNullOrBlank()) return TalkSend.Rooms(emptyList(), TalkSend.RoomsProblem.LOGIN)
        val reply = transport.send(TalkSend.rooms(server, s.talkUser, s.talkPassword))
        return TalkSend.rooms(reply).also { r ->
            if (r.problem == TalkSend.RoomsProblem.NOT_TALK) io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Nextcloud Talk: the conversation list is not Talk's answer: ${TalkSend.notTalkWhy(reply)}")
            else io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Nextcloud Talk: conversation list, ${r.rooms.size} conversations" + (r.problem?.let { " ($it)" } ?: ""))
        }
    }

    private fun haPlugin(c: Context) = runCatching {
        val hub = c.appEntry().pluginHub()
        hub.runtime.plugin(HaNotifyChannel.HA_PLUGIN)?.takeIf { hub.runtime.state(HaNotifyChannel.HA_PLUGIN) == io.github.excusemi.pulsesquared.plugins.PluginState.Active }
    }.getOrNull()

    private fun haReady(c: Context): Boolean = haPlugin(c) != null

    private suspend fun haNotify(c: Context, p: Map<String, String>): Pair<Boolean, String>? {
        val plugin = haPlugin(c) ?: return null
        val r = withTimeoutOrNull(io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS) {
            plugin.runAction(HaNotifyChannel.ACTION, p, io.github.excusemi.pulsesquared.plugin.api.ActionContext(null, "Send a message", "send_message"))
        } ?: return false to "not reached in time"
        return when (r) {
            is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok -> true to r.value.toString()
            is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Failed -> false to r.message
        }
    }

    /** While driving the location may be only this old: a minute at speed is a kilometre or more. */
    const val DRIVING_FRESH_MS = 60 * 1000L

    /** How old a location may be: [FRESH_MS], [DRIVING_FRESH_MS] while driving. */
    fun freshFor(drivingNow: Boolean): Long = if (drivingNow) DRIVING_FRESH_MS else FRESH_MS

    /**
     * The placeholders' values now: a location younger than [freshFor] or one quick current fix (10 s; without one a
     * last known under [FRESH_MS]); null without location access or a fix. {near}: a place of the person's, else the
     * town or district; {distance}: straight to the centre of the step's place [zoneId] (null: Home). One log line.
     */
    suspend fun placeholderValues(c: Context, zoneId: String? = null): Map<String, String>? {
        val say = { line: String -> io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line) }
        if (!io.github.excusemi.pulsesquared.services.PhonePosition.granted(c)) {
            say("Message placeholders: no location access, left out")
            return null
        }
        val driving = runCatching {
            io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.settings(c).state(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DRIVING).on &&
                io.github.excusemi.pulsesquared.phoneevents.PhoneStatus.of(io.github.excusemi.pulsesquared.events.Events.events.value, io.github.excusemi.pulsesquared.events.Events.context.value).driving == true
        }.getOrDefault(false)
        return values(c, io.github.excusemi.pulsesquared.watch.LastSeenAndroid.fix(c, freshFor(driving), staleOk = false, fallbackMs = FRESH_MS))(zoneId, say)
    }

    /** Where the phone is, for the preview: the placeholders' values to a place's id (null: Home), and the map link. */
    class Where(val values: (zoneId: String?) -> Map<String, String>?, val link: String?)

    /**
     * Where the phone is for the preview, read once: a last known position up to [MessageLocation.RECENT_MS] old, else
     * one current fix; null without location access or any. Nothing in the log.
     */
    suspend fun where(c: Context): Where? {
        val fix = io.github.excusemi.pulsesquared.watch.LastSeenAndroid.fix(c, MessageLocation.RECENT_MS, staleOk = false) ?: return null
        val values = values(c, fix)
        return Where({ zone -> values(zone, null) }, MapLink.of(fix.lat, fix.lon))
    }

    /** The placeholders' values at [fix], to a place's id: a send's and the preview's. */
    private suspend fun values(c: Context, fix: io.github.excusemi.pulsesquared.services.PhoneFix?): (String?, ((String) -> Unit)?) -> Map<String, String>? {
        val places = runCatching { PhonePlaces.of(c).all() }.getOrDefault(emptyList())
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val homeName = res.getString(R.string.msg_ph_home)
        val accuracy = fix?.accuracyM?.toDouble()
        val near = fix?.let { f ->
            // A coarse position (approximate location only) may be kilometres off: not matched to a small place of the person's.
            (if (coarse(accuracy)) null else MessagePlaceholders.near(f.lat, f.lon, places, homeName, null))
                ?: MessagePlaceholders.near(f.lat, f.lon, emptyList(), homeName, areaName(c, f.lat, f.lon))
        }
        val miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.value
        val locale = res.configuration.locales[0] ?: Locale.getDefault()
        return { zone, say -> placeholderValues(PlaceholderInputs(fix?.let { it.lat to it.lon }, zoneOf(places, zone), near, miles, locale, accuracy), say) }
    }

    /** The step's place [zoneId] among [places]; none kept, or one since removed: Home (null without one). */
    fun zoneOf(places: List<io.github.excusemi.pulsesquared.phoneevents.Place>, zoneId: String?): io.github.excusemi.pulsesquared.phoneevents.Place? =
        places.firstOrNull { it.id == zoneId } ?: places.firstOrNull { it.id == PhonePlaces.HOME_ID }

    /** What one reading of the placeholders is made from ([fix]: lat to lon, [accuracyM] its doubt; [zone]: the place {distance} is to), without Android. */
    data class PlaceholderInputs(
        val fix: Pair<Double, Double>?, val zone: io.github.excusemi.pulsesquared.phoneevents.Place?, val near: String?,
        val miles: Boolean = false, val locale: Locale = Locale.getDefault(), val accuracyM: Double? = null,
    )

    /** A position doubted by more than this (approximate location only) gives the distance in whole km and no place of the person's as {near}. */
    const val COARSE_M = 500.0

    fun coarse(accuracyM: Double?): Boolean = accuracyM != null && accuracyM > COARSE_M

    /**
     * The values from [i] (null: no fix), and one line to [log]: the distance (0.1 km) and to which place (Home, or
     * "a place" for another, never its name). Never the message's text or coordinates.
     */
    fun placeholderValues(i: PlaceholderInputs, log: ((String) -> Unit)?): Map<String, String>? {
        val fix = i.fix ?: run {
            log?.invoke("Message placeholders: no current location, left out")
            return null
        }
        val km = i.zone?.let { MessagePlaceholders.distanceKm(fix.first, fix.second, it.lat, it.lon) }
        val values = MessagePlaceholders.values(Whereabouts(i.near, km), i.miles, i.locale).let { v ->
            // A coarse position: no tenths it cannot give.
            if (km != null && coarse(i.accuracyM)) v + (MessagePlaceholders.DISTANCE to MessagePlaceholders.wholeDistanceText(km, i.miles)) else v
        }
        val to = if (i.zone?.id == PhonePlaces.HOME_ID) "Home" else "a place"
        log?.invoke(buildString {
            append("Message placeholders: ")
            if (km == null) append("no place set: no distance")
            else append(String.format(Locale.ROOT, "%.1f", km)).append(" km straight to ").append(to)
            if (i.accuracyM != null && coarse(i.accuracyM)) append(" (approximate location)")
        })
        return values
    }

    /** The town and district from Android's Geocoder; null without one or an answer in 10 s. */
    @Suppress("DEPRECATION")
    private suspend fun areaName(c: Context, lat: Double, lon: Double): AreaName? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(c, Locale.getDefault())
        val a = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        g.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<android.location.Address>) { if (cont.isActive) cont.resume(addresses.firstOrNull()) }
                            override fun onError(errorMessage: String?) { if (cont.isActive) cont.resume(null) }
                        })
                    }.onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
        } else runCatching { g.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
        return a?.let { AreaName(it.locality, it.subLocality) }
    }
}
