package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.deliverNotification
import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.toAppNotification
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.Glance
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.ui.watchhealth.hasSettingsDriver
import io.github.excusemi.pulsesquared.watchvalues.SettingType
import io.github.excusemi.pulsesquared.watchvalues.WatchSetting
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.NotificationType
import io.github.excusemi.pulsesquared.data.repository.Watches
import org.avmedia.gshockapi.casio.NotificationSender

/** As [showNotification], for the app's own feature [kind]: its lines as the watch shows them best ([Glance]). */
internal suspend fun PluginHub.sendNotification(watch: WatchId, n: WatchNotification,
    pattern: io.github.excusemi.pulsesquared.notifications.BuzzPattern, kind: Glance.Kind): WriteResult {
    val address = addressOf(watch) ?: return CommandScheduler.NOT_CONNECTED
    // Notifications to the watch paused (Watch controls): dropped, also those not passing the source pipeline.
    if (io.github.excusemi.pulsesquared.notifications.NotificationPause.held(kind.name.lowercase())) {
        return PluginResult.Failed(FailReason.DECLINED, "notifications to the watch are paused")
    }
    return deliverNotification(
        connected = runCatching { api.isConnectedTo(address) }.getOrDefault(false),
        shows = runCatching { api.supportsAppNotifications(address) }.getOrDefault(false),
        send = {
            val note = toAppNotification(n, kind, context.getString(R.string.app_name)) { m -> context.getString(R.string.calrem_watch_in_min, m) }
            // The watch's own list on its own link.
            io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(address)?.send(note, pattern, what = kind.name.lowercase())
                ?: org.avmedia.gshockapi.casio.NotificationSender.Outcome.WRITE_FAILED
        },
    )
}

/** A buzz as the watch gets it: a call alert, [title] on its first line (all the watch's list shows) and [text] on its second. */
internal fun buzzNote(context: android.content.Context, id: Int, title: String, text: String): org.avmedia.gshockapi.AppNotification =
    io.github.excusemi.pulsesquared.notifications.Glance.own(org.avmedia.gshockapi.NotificationType.PHONE_CALL, title, text,
        context.getString(io.github.excusemi.pulsesquared.R.string.app_name)).copy(id = id)

/**
 * A wake-up buzz on [address]: a call alert with the fixed [id], sent straight and never kept for sending again,
 * under one id, so its delete marks them all read; the watch's list gets a line for each buzz (measured 12-31). True when it reached the watch. A watch
 * without vibration gives it as its own alert sound (a beep) ([alertWay]). Do Not Disturb is the caller's: the
 * routine's buzz step plays its pattern's Do Not Disturb pattern first, the wake-up alarm always buzzes.
 */
internal suspend fun PluginHub.sendBuzz(address: String, id: Int, title: String, text: String, reason: String = PluginHub.WAKE_UP_BUZZ, ringAs: String? = null): Boolean {
    // [ringAs]: as an incoming call that rings (up to 20 s on a GBX-H5600), this in its app field: the first line of the watch's pop-up.
    val n = if (ringAs == null) buzzNote(context, id, title, text) else org.avmedia.gshockapi.AppNotification.create(
        type = org.avmedia.gshockapi.NotificationType.PHONE_CALL_URGENT,
        timestamp = org.avmedia.gshockapi.NotificationIds.timestamp(java.time.LocalDateTime.now()), app = ringAs, title = title, text = text,
    ).copy(id = id)
    // The wake-up's entry shows as an alert screen that sets 0x28 b8 bit 04: OwnAlerts marks it as ours. Only the
    // wake-up buzz: its entry is always deleted when it ends ([io.github.excusemi.pulsesquared.wakeup.WatchWakeUpBuzz]).
    if (reason == PluginHub.WAKE_UP_BUZZ) io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.sent(address, id, reason)
    noteThroughMeasuring(address, reason)
    return kotlinx.coroutines.withContext(org.avmedia.gshockapi.io.WatchQuiet.Through(reason)) {
        api.onWatch(address) { api.sendNotificationNow(n) }
    } == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT
}

/**
 * [values] are checked ([WatchSettingRegistry.checkAll]); [who] names the plugin in the log lines. Written on
 * [watch]'s own link, named now: a write that waits is never sent to the watch focused later.
 */
internal suspend fun PluginHub.writeSettingsOnLink(who: String, watch: WatchId, values: Map<String, Any>): WriteResult {
    val address = addressOf(watch) ?: return CommandScheduler.NOT_CONNECTED
    busyHold(who, watch, values)?.let { return it }
    return api.onWatch(address) { settingsWriter.apply(who, values) } ?: CommandScheduler.NOT_CONNECTED
}

/** A buzz ([reason]: the wake-up buzz, a routine's buzz, a zone alert) goes to a watch in a measurement or exercise screen too: one line says so. */
private fun noteThroughMeasuring(address: String, reason: String) {
    val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
    if (!io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.measuring(key)) return
    AppLog.log(LogSource.App, PluginHub.buzzThroughLine(reason, key))
}

/**
 * The watch asks not to be changed ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate]): the
 * plugin's settings wait as waiting changes and go out when it allows it again (queued). A key the catalog does not have
 * cannot wait there: then nothing waits and the plugin hears busy. Null: written now.
 */
internal fun PluginHub.busyHold(who: String, watch: WatchId, values: Map<String, Any>): WriteResult? {
    val queue = runCatching { dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, io.github.excusemi.pulsesquared.di.AppEntryPoint::class.java).catalog().queue }.getOrNull() ?: return null
    if (!queue.busyHolds(watch.key)) return null
    val settings = values.mapValues { (k, _) -> SettingsCatalog.ALL.firstOrNull { (it.source as? io.github.excusemi.pulsesquared.catalog.Source.Coded)?.key == k } }
    if (settings.values.any { it == null }) {
        AppLog.log(LogSource.ofLabel(who) ?: LogSource.App, "$who ${io.github.excusemi.pulsesquared.catalog.WatchBusyGate.PREFIX}: ${values.keys.joinToString()} not written, try again later [${watch.key}]")
        return PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.BUSY, "the watch asks to wait a moment")
    }
    settings.forEach { (k, s) -> queue.holdFor(watch.key, s!!, values.getValue(k), auto = true) }
    return CommandScheduler.QUEUED
}

/** The address of the watch the running work is for ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]); "" with one watch at a time. */
internal fun PluginHub.actingAddress(): String = io.github.excusemi.pulsesquared.watch.PerWatch.acting().orEmpty()

/** One writer for every plugin; ready from the link's state, never from an event it could miss. Runs as one watch's work ([writeSettings]). */
internal fun PluginHub.newSettingsWriter(): HostSettingsWriter = HostSettingsWriter(
    write = access::write,
    ready = {
        val a = actingAddress()
        HostSettingsWriter.linkReady(
            connected = runCatching { if (a.isBlank()) api.isConnected() else api.isConnectedTo(a) }.getOrDefault(false),
            h5600Family = hasSettingsDriver(),
            setupDone = (Watches.of(a) ?: Watches.acting())?.setupDone == true,
        )
    },
    onWritten = { k, v -> keyOf(actingAddress()).takeIf { it.isNotBlank() }?.let { w -> post { runtime.dispatch(WatchEvent.SettingChanged(WatchId(w), k, v)) } } },
    afterWrites = { val a = actingAddress(); post { readValues(ValueCause.REQUEST, a) } },
    log = { who, line -> AppLog.log(LogSource.ofLabel(who) ?: LogSource.App, "$who $line${io.github.excusemi.pulsesquared.session.WatchLabel.acting()?.let { " [$it]" }.orEmpty()}") },
)

internal object HubSettingCatalog {
    /** The catalogue for a watch with [caps] named [watchName]: the health settings rows only where it has them. */
    fun settingCatalog(caps: Set<Capability>, watchName: String): List<SettingInfo> {
        if (caps.isNotEmpty() && Capability.HEALTH_SETTINGS !in caps) return emptyList()
        // A date is not a setting type of the plugin interface: it reaches the plugins as a value only.
        return WatchSettingRegistry.ALL.mapNotNull { s -> settingInfo(s, watchName) }
    }

    /** A catalogue row as the interface names it: type, choices for [watchName], label and control. */
    fun settingInfo(s: WatchSetting, watchName: String): SettingInfo? {
        // The label stays the registry's: Home Assistant names its entities after it.
        val label = WatchSettingRegistry.label(s.key)
        val control = WatchSettingRegistry.controlOf(s.key)
        // Where the app shows it, from the settings catalog.
        val (category, section) = SettingsCatalog.placeOf(s.key)
            ?.let { (c, sec) -> c.title to sec.title } ?: (null to null)
        val info = when (val t = s.type) {
            is SettingType.Choice -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.CHOICE, choices = s.valuesFor?.invoke(watchName) ?: t.values, label = label, control = control)
            is SettingType.Whole -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.WHOLE, range = t.range, only = t.only, label = label, control = control)
            SettingType.Bool -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.BOOL, label = label, control = control)
            SettingType.Time -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.TIME, label = label, control = control)
            SettingType.Date -> return null
        }
        return info.copy(category = category, section = section)
    }
}

internal object HubNotifications {
    /**
     * A plugin's notification: refused when the watch cannot show it, else sent and the real outcome given back.
     * It said "done" before anything was written, so a text that never reached the watch looked sent.
     */
    suspend fun deliverNotification(connected: Boolean = true, shows: Boolean, send: suspend () -> NotificationSender.Outcome): WriteResult {
        // A session still Ready with its link gone cannot tell whether the watch shows them: it is not connected.
        if (!connected) return CommandScheduler.NOT_CONNECTED
        if (!shows) return PluginResult.Failed(FailReason.NOT_SUPPORTED, "the connected watch cannot show notifications")
        return when (send()) {
            NotificationSender.Outcome.SENT -> CommandScheduler.DONE
            NotificationSender.Outcome.HELD_TOO_LONG -> PluginResult.Failed(FailReason.BUSY, "the watch did not allow the text in time")
            NotificationSender.Outcome.WRITE_FAILED -> PluginResult.Failed(FailReason.INTERNAL, "the write to the watch failed")
            NotificationSender.Outcome.EMPTY -> PluginResult.Failed(FailReason.INVALID, "the notification is empty")
        }
    }

    /**
     * A notification of a plugin or feature ([kind]) as the library sends it, its first two lines with the most
     * useful words ([Glance]). [appName]: the app's own name, never a label; [inMinutes]: "in 10 min" (calendar).
     */
    fun toAppNotification(
        n: WatchNotification,
        kind: Glance.Kind = Glance.Kind.PLUGIN,
        appName: String = "Pulse Squared",
        inMinutes: ((Int) -> String)? = null,
    ): AppNotification {
        val base = AppNotification.create(type = typeOf(n.kind), timestamp = NotificationIds.timestamp(n.time), app = n.app, title = n.title, text = n.text)
        return Glance.apply(base, Glance.Input(kind, n.app, n.title, n.text, ownNames = listOf(appName), now = n.time.toLocalTime(), inMinutes = inMinutes))
    }

    fun typeOf(kind: NotificationKind): NotificationType = when (kind) {
        NotificationKind.MESSAGE -> NotificationType.MESSAGE
        NotificationKind.CALENDAR -> NotificationType.CALENDAR
        // Category 6 is email on the watch; the constant named EMAIL is 3, its voicemail.
        NotificationKind.EMAIL -> NotificationType.EMAIL_SMS
        NotificationKind.CALL -> NotificationType.PHONE_CALL
        NotificationKind.GENERIC -> NotificationType.GENERIC
    }
}
