package io.github.excusemi.pulsesquared.services

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkHealth
import io.github.excusemi.pulsesquared.session.LinkOutages
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import io.github.excusemi.pulsesquared.wakeup.WakeOccurrence
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The evening before a wake-up alarm the app looks whether the kept watch is connected ([EveningCheckPlan]); when it
 * is not (for at least [LinkHealth.COUNTS_MS], and not in the first [EveningCheckPlan.START_GRACE] after the app
 * started), one notification that night: "Watch not connected. Your alarm at 07:00
 * will ring on the phone." with "Reconnect". It goes away when the link is back. Planned with the wake-up alarm
 * ([WakeUpRuntime.replan]) and after each check, on a phone alarm allowed while idle. A watch whose battery may not
 * last until the alarm ([EveningCheckPlan.batteryShort]) gets its own notification that night: if it runs out, the
 * alarm rings on the phone. The phone at Do Not Disturb total silence with no watch to take the wake-up
 * ([EveningCheckPlan.tellsSilence]) gets one more: the alarm will not be heard. Wake-up alarms the watch did not take
 * (its last write failed, [EveningCheckPlan.tellsUnwritten]) are told 30 min before the alarm, at any hour. Once the
 * phone says asleep or a quiet night is on, the evening notices are posted silently ([EveningCheckPlan.silentWhy]).
 */
object EveningCheck {
    const val CHANNEL_ID = "watch_link_check"
    const val ID = 1985
    const val ACTION_CHECK = "io.github.excusemi.pulsesquared.EVENING_CHECK"
    const val ACTION_RECONNECT = "io.github.excusemi.pulsesquared.EVENING_RECONNECT"
    private const val TOLD_KEY = "evening_check_told"
    private const val BATTERY_TOLD_KEY = "evening_check_battery_told"
    const val BATTERY_ID = 1986
    const val SILENCE_ID = 1988
    private const val SILENCE_TOLD_KEY = "evening_check_silence_told"
    const val UNWRITTEN_ID = 1989
    private const val UNWRITTEN_TOLD_KEY = "evening_check_unwritten_told"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Plans the next check (the wake-up alarms changed, or a check ran); a check due now runs now. */
    fun plan(context: Context) {
        val app = context.applicationContext
        scope.launch { runCatching { check(app) }.onFailure { Timber.w(it, "Evening check: planning failed") } }
    }

    internal fun onAlarm(context: Context, pending: BroadcastReceiver.PendingResult?) {
        val app = context.applicationContext
        scope.launch {
            try { runCatching { check(app) }.onFailure { Timber.w(it, "Evening check failed") } } finally { pending?.finish() }
        }
    }

    private fun check(context: Context) {
        KeepConnected.ensureLoaded(context)
        val now = ZonedDateTime.now()
        val next = nextAlarm(context, now)
        val alarm = next?.at
        val bed = usualBedtime(context, now.toLocalDate())
        // Each always-connected watch with the evening check on; the first one that is away is told.
        val away = awayWatch(context)
        val kept = away != null
        val connected = away == null
        val told = LocalDataStorage.get(context, TOLD_KEY)?.toLongOrNull()?.let(Instant::ofEpochMilli)
        var recheckAt: ZonedDateTime? = null
        if (EveningCheckPlan.tells(now, alarm, bed, kept, connected, told)) {
            // A drop of a few seconds (the watch's own reconnect) is no reason: looked at again once it lasted.
            val downFor = LinkOutages.downSince(context, away?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of))?.let { System.currentTimeMillis() - it }
            // The app just started (an update, a restart): the link comes back on its own in a few seconds.
            val grace = EveningCheckPlan.graceLeft(java.time.Duration.ofMillis(android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()))
            if (grace != null) {
                AppLog.log(LogSource.App, "Evening check: the app just started, waiting ${grace.seconds} s for the watch link")
                recheckAt = now.plus(grace).plusSeconds(5)
            } else if (downFor != null && downFor < LinkHealth.COUNTS_MS) {
                recheckAt = now.plusNanos((LinkHealth.COUNTS_MS - downFor + 5_000) * 1_000_000)
            } else {
                tell(context, next!!, away)
                LocalDataStorage.put(context, TOLD_KEY, next.instant.toEpochMilli().toString())
            }
        }
        val batteryTold = LocalDataStorage.get(context, BATTERY_TOLD_KEY)?.toLongOrNull()?.let(Instant::ofEpochMilli)
        val low = lowWatch(context, now)
        if (next != null && EveningCheckPlan.tellsBattery(now, alarm, bed, low != null, batteryTold)) {
            tellBattery(context, next, low!!)
            LocalDataStorage.put(context, BATTERY_TOLD_KEY, next.instant.toEpochMilli().toString())
        }
        val silenceTold = LocalDataStorage.get(context, SILENCE_TOLD_KEY)?.toLongOrNull()?.let(Instant::ofEpochMilli)
        val filter = io.github.excusemi.pulsesquared.notifications.PhoneDnd.filter()
        val watchAway = !WakeUpRuntime.watchReachable(context)
        if (next != null && EveningCheckPlan.tellsSilence(now, alarm, bed, io.github.excusemi.pulsesquared.wakeup.PhoneSilence.muted(filter), watchAway, silenceTold)) {
            tellSilence(context, next)
            LocalDataStorage.put(context, SILENCE_TOLD_KEY, next.instant.toEpochMilli().toString())
        }
        // The watch refused the wake-up write and it is still not written 30 min before the alarm.
        val unwritten = unwrittenWatch(context)
        val unwrittenTold = LocalDataStorage.get(context, UNWRITTEN_TOLD_KEY)?.toLongOrNull()?.let(Instant::ofEpochMilli)
        if (next != null && EveningCheckPlan.tellsUnwritten(now, alarm, unwritten != null, unwrittenTold)) {
            tellUnwritten(context, next, unwritten!!)
            LocalDataStorage.put(context, UNWRITTEN_TOLD_KEY, next.instant.toEpochMilli().toString())
        }
        val at = EveningCheckPlan.earliest(recheckAt ?: EveningCheckPlan.next(now, alarm, bed), EveningCheckPlan.unwrittenCheck(now, alarm, unwritten != null))
        schedule(context, at?.toInstant())
    }

    /** The wake-up alarms are on the watch after all: the notice that they were not goes. */
    fun written(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(UNWRITTEN_ID) }
    }

    /** The first always-connected watch whose last wake-up write failed ([io.github.excusemi.pulsesquared.smartalarm.WatchAlarmState.failed]); null: none. */
    private fun unwrittenWatch(context: Context): String? {
        val store = io.github.excusemi.pulsesquared.smartalarm.SmartAlarmStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
        return KeepConnected.kept.value.firstOrNull { a ->
            KeepConnected.holds(a) && runCatching { store.load(io.github.excusemi.pulsesquared.watch.WatchIds.of(a)).failed }.getOrDefault(false)
        }
    }

    private fun tellUnwritten(context: Context, next: WakeOccurrence, watch: String) {
        val clock = WakeUpRuntime.clock(context, next.instant)
        val phone = next.level == WakeLevel.WATCH_THEN_PHONE
        AppLog.log(LogSource.App, "Wake-up check: the watch $watch still does not hold the wake-up alarms 30 min before the alarm at $clock (${if (phone) "rings on the phone" else "watch only"}): told")
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.link_check_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.link_check_channel_desc)
        })
        val open = io.github.excusemi.pulsesquared.wakeup.WakeUpOpen.pending(context, 0x4E_06)
        val text = context.getString(if (phone) R.string.link_check_unwritten_text_phone else R.string.link_check_unwritten_text_watch, clock)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(context.getString(R.string.link_check_unwritten_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter((next.instant.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(60_000L))
            .build()
        runCatching { nm.notify(UNWRITTEN_ID, n) }
    }

    /** The link is back: the notification goes (it is not shown again that night). */
    fun linkBack(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
        // A watch is there again to buzz: the total silence warning no longer holds.
        if (WakeUpRuntime.watchReachable(context)) runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(SILENCE_ID) }
    }

    private fun nextAlarm(context: Context, now: ZonedDateTime): WakeOccurrence? = runCatching {
        val i = WakeUpRuntime.inputs(context, now)
        WakePlanner.next(now, i.alarms, i.oneOffs, i.free, i.appts, WakeUpStore(context).wake().lastFired, WakeUpStore(context).skipped())
    }.getOrNull()

    /** The usual bedtime: the sleep rhythm of the last 14 nights, else the bedtime the watch holds (when read), else none. */
    private fun usualBedtime(context: Context, today: LocalDate): Int? {
        val rhythm = runCatching {
            val dao = io.github.excusemi.pulsesquared.history.HistoryDb.get(context).dao()
            val nights = (0L until 14L).mapNotNull { dao.night(today.minusDays(it).toString()) }
            io.github.excusemi.pulsesquared.history.SleepRhythms.of(nights, today, 14)?.bedtime
        }.getOrNull()
        if (rhythm != null) return rhythm
        return runCatching {
            val hex = io.github.excusemi.pulsesquared.watchvalues.RawSettings.shared.values()["0x4F"] ?: return null
            val frame = hex.split(' ').filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()
            org.avmedia.gshockapi.io.PhysicalSettingsCodec.parse(frame)?.bedtime?.let { it.first * 60 + it.second }
        }.getOrNull()
    }

    private fun broadcast(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        context, code, Intent(context, EveningCheckReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun schedule(context: Context, at: Instant?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val p = broadcast(context, ACTION_CHECK, 0x4E_01)
        if (at == null) { manager.cancel(p); return }
        runCatching {
            if (WakeUpRuntime.canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), p)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), p)
        }.onFailure { Timber.w(it, "Evening check: alarm not set") }
    }

    /**
     * Several watches: the first always-connected watch with the evening check on ([io.github.excusemi.pulsesquared.watch.PerWatch.featureOn])
     * whose link is not up; null when each of them is connected (or none has it on).
     */
    private fun awayWatch(context: Context): String? {
        val live = io.github.excusemi.pulsesquared.watch.PerWatch.live()
        return KeepConnected.kept.value.firstOrNull { a ->
            KeepConnected.holds(a) && a.uppercase() !in live && onFor(context, a)
        }
    }

    /** The evening check's own switch of [address]: on for the first watch, off for later ones until turned on. */
    private fun onFor(context: Context, address: String): Boolean =
        io.github.excusemi.pulsesquared.watch.PerWatch.featureOnFor(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(address), FEATURE)

    /**
     * The first always-connected watch with the evening check on whose battery may not last until the alarm
     * ([EveningCheckPlan.batteryShort]), with its battery; null when none.
     */
    private fun lowWatch(context: Context, now: ZonedDateTime): Pair<String, io.github.excusemi.pulsesquared.battery.BatteryNow>? =
        KeepConnected.kept.value.filter { KeepConnected.holds(it) && onFor(context, it) }.firstNotNullOfOrNull { a ->
            val battery = io.github.excusemi.pulsesquared.battery.WatchBattery.nowOf(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(a))
            battery?.takeIf { EveningCheckPlan.batteryShort(now, it.level, it.life, Instant.ofEpochMilli(it.atMs), it.almostEmpty) }?.let { a to it }
        }

    private fun tellBattery(context: Context, next: WakeOccurrence, low: Pair<String, io.github.excusemi.pulsesquared.battery.BatteryNow>) {
        val (watch, battery) = low
        val quiet = silentWhy()
        val clock = WakeUpRuntime.clock(context, next.instant)
        val left = (battery.life as? io.github.excusemi.pulsesquared.battery.BatteryLife.Days)?.let { ", about ${it.n} day left" }.orEmpty()
        AppLog.log(LogSource.App, "Evening check: the watch $watch battery is at ${battery.percent} %$left, it may not last until the alarm at $clock (then the phone rings): ${EveningCheckPlan.told(quiet)}")
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.link_check_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.link_check_channel_desc)
        })
        val open = PendingIntent.getActivity(
            context, 0x4E_04, context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = context.getString(R.string.link_check_battery_text, io.github.excusemi.pulsesquared.battery.BatteryTexts.level(context.resources, battery), clock)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(context.getString(R.string.link_check_battery_title))
            .setSilent(quiet != null)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter((next.instant.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(60_000L))
            .build()
        runCatching { nm.notify(BATTERY_ID, n) }
    }

    private fun tellSilence(context: Context, next: WakeOccurrence) {
        val quiet = silentWhy()
        val clock = WakeUpRuntime.clock(context, next.instant)
        AppLog.log(LogSource.App, "Evening check: the phone is on Do Not Disturb (total silence) and no watch is connected, the alarm at $clock will not be heard: ${EveningCheckPlan.told(quiet)}")
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.link_check_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.link_check_channel_desc)
        })
        val open = io.github.excusemi.pulsesquared.wakeup.WakeUpOpen.pending(context, 0x4E_05)
        val text = context.getString(R.string.link_check_silence_text, clock)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(context.getString(R.string.link_check_silence_title))
            .setSilent(quiet != null)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter((next.instant.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(60_000L))
            .build()
        runCatching { nm.notify(SILENCE_ID, n) }
    }

    /**
     * Why the evening check's notices are posted silently now ([EveningCheckPlan.silentWhy]): the phone says asleep, or a
     * quiet night is on for a kept watch; null: they sound.
     */
    private fun silentWhy(): String? {
        val asleep = runCatching { io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow() == true }.getOrDefault(false)
        val quiet = runCatching {
            io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(null) ||
                KeepConnected.kept.value.any { io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(io.github.excusemi.pulsesquared.watch.WatchIds.of(it)) }
        }.getOrDefault(false)
        return EveningCheckPlan.silentWhy(asleep, quiet)
    }

    /** The id of its per-watch switch. */
    const val FEATURE = "evening_check"

    @Volatile private var toldWatch: String? = null

    private fun tell(context: Context, next: WakeOccurrence, watch: String? = null) {
        val clock = WakeUpRuntime.clock(context, next.instant)
        val phone = next.level == WakeLevel.WATCH_THEN_PHONE
        toldWatch = watch
        val quiet = silentWhy()
        AppLog.log(LogSource.App, "Evening check: the watch ${watch?.let { "$it " }.orEmpty()}is not connected, alarm at $clock (${if (phone) "rings on the phone" else "watch only"}): ${EveningCheckPlan.told(quiet)}")
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.link_check_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.link_check_channel_desc)
        })
        val open = PendingIntent.getActivity(
            context, 0x4E_03, context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = context.getString(if (phone) R.string.link_check_text_phone else R.string.link_check_text_watch, clock)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(context.getString(R.string.link_check_title))
            .setSilent(quiet != null)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            // Gone by the alarm at the latest: it is about that alarm.
            .setTimeoutAfter((next.instant.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(60_000L))
            .addAction(0, context.getString(R.string.link_check_reconnect), broadcast(context, ACTION_RECONNECT, 0x4E_02))
            .build()
        runCatching { nm.notify(ID, n) }
    }

    internal fun reconnect(context: Context) {
        KeepConnected.ensureLoaded(context)
        val address = toldWatch ?: KeepConnected.kept.value.firstOrNull() ?: return
        io.github.excusemi.pulsesquared.pairing.RedialAlarm.coordinator(context)?.reconnectNow(address)
    }
}

/** The evening check's alarm and the notification's "Reconnect". */
class EveningCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            EveningCheck.ACTION_CHECK -> EveningCheck.onAlarm(context, goAsync())
            EveningCheck.ACTION_RECONNECT -> {
                io.github.excusemi.pulsesquared.pairing.RedialAlarm.hold(context)
                EveningCheck.reconnect(context)
            }
        }
    }
}
