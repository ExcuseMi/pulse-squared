package io.github.excusemi.pulsesquared.messages

import android.content.Context
import android.location.Geocoder
import android.os.Build
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import java.time.LocalTime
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
    /** The accounts' preference file: never in a backup, an export or Remote help. */
    const val SECRETS = "message_secrets"

    /** The network; tests give a fake. */
    @Volatile var transport: HttpTransport = OkHttpTransport()

    /** How long a location may be old to fill {near}, {distance} and {eta}. */
    const val FRESH_MS = 5 * 60 * 1000L

    /** The step's preview takes a location up to this old (the last known one) rather than asking for a new fix. */
    const val PREVIEW_MS = 6 * 60 * 60 * 1000L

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

    /**
     * The placeholders' values now: a location younger than [FRESH_MS] or one quick current fix (10 s); null without
     * location access or a fix. {near}: a place of the person's, else the town or district; {distance}: straight to Home;
     * {eta}: by driving or walking speed.
     */
    suspend fun placeholderValues(c: Context, freshMs: Long = FRESH_MS, staleOk: Boolean = false, travel: Travel = Travel.AUTO): Map<String, String>? {
        if (!io.github.excusemi.pulsesquared.watch.LastSeenAndroid.granted(c)) return null
        val fix = io.github.excusemi.pulsesquared.watch.LastSeenAndroid.fix(c, freshMs, staleOk = staleOk) ?: return null
        val places = runCatching { PhonePlaces.of(c).all() }.getOrDefault(emptyList())
        val homeName = c.getString(R.string.msg_ph_home)
        var near = MessagePlaceholders.near(fix.lat, fix.lon, places, homeName, null)
        if (near == null) near = MessagePlaceholders.near(fix.lat, fix.lon, emptyList(), homeName, areaName(c, fix.lat, fix.lon))
        val home = places.firstOrNull { it.id == PhonePlaces.HOME_ID }
        val km = home?.let { MessagePlaceholders.distanceKm(fix.lat, fix.lon, it.lat, it.lon) }
        val driving = runCatching {
            io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.settings(c).state(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DRIVING).on &&
                io.github.excusemi.pulsesquared.phoneevents.PhoneStatus.of(io.github.excusemi.pulsesquared.events.Events.events.value).driving == true
        }.getOrDefault(false)
        val locale = c.resources.configuration.locales[0] ?: Locale.getDefault()
        val miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.value
        val dayStart = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val mode = Travel.resolve(travel, driving, io.github.excusemi.pulsesquared.events.Events.events.value, dayStart)
        return MessagePlaceholders.values(Whereabouts(near, km, driving, mode), LocalTime.now(), miles, io.github.excusemi.pulsesquared.utils.AppClock.hour24(c), locale)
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
