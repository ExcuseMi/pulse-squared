package io.github.excusemi.pulsesquared.wakeup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.utils.AppForeground

/** The alarm's notifications: the ringing one (full screen over the lock screen), the quiet one, and the fallbacks. */
object WakeUpNotifications {
    const val ID_SERVICE = 4701
    const val ID_FALLBACK = 4702
    const val ID_INFO = 4703
    /** The service's second id: each phase that needs the person moves the notification to the other id ([ServiceSlot]). */
    const val ID_ATTENTION = 4705
    /** The silent summary of [GROUP_ALERT] while something of it shows ([alertSummary]). */
    const val ID_ALERT_SUMMARY = 4706
    /** The summary of [GROUP_BUZZ] while the buzz shows ([buzzSummary]). */
    const val ID_BUZZ_SUMMARY = 4707
    /** "Up already?" before the alarm's time ([upNotice]). */
    const val ID_UP = 4708
    const val RINGING = "wake_up_ringing"
    private const val QUIET = "wake_up_quiet"
    /**
     * The watch's buzz: opens the alarm page full screen, or shows as a banner with Stop on a phone in use, so its
     * importance is high; no sound or vibration of its own.
     */
    const val BUZZ = "wake_up_watch"
    /** The buzz's channel before, of default importance: Android lets no app raise a channel, so it is removed. */
    internal const val OLD_BUZZ = "wake_up_buzz"
    /**
     * "Up already?" ([upNotice]): no sound, vibration or banner, but shown on the lock screen (the quiet channel is
     * IMPORTANCE_LOW, and Android hides silent notifications there, emu480).
     */
    internal const val UP = "wake_up_up_already"
    const val INFO = "wake_up_info"
    private const val FALLBACK = "wake_up_fallback"

    /**
     * The group of what rings or asks (full screen). Android 16 force-groups an app's ungrouped notifications of one
     * section with an existing aggregate at their post (emu479: the ring joined "Aggregate_AlertingSection" beside a
     * leftover "missed" line and SystemUI suppressed its full screen as a silent notification). A notification of an
     * app group is not aggregated at its post, so the full-screen decision sees it alone; it alerts itself (ALL).
     */
    const val GROUP_ALERT = "wake_up_alert"

    /**
     * The group of the buzz, with its summary: an app group of its own, so Android 16 never auto-groups it with a
     * leftover gentle line and collapses its Stop and "I'm awake" actions.
     */
    const val GROUP_BUZZ = "wake_up_buzz"

    /** The group of the gentle lines ([info]): never together with a ring. */
    const val GROUP_INFO = "wake_up_info"

    /** The group of "Up already?" ([upNotice]): never together with a ring. */
    private const val GROUP_UP = "wake_up_up"

    /** Marks a gentle line left from a morning that is over (missed, stopped at its cap): a new ring clears it. */
    private const val EXTRA_LEFTOVER = "io.github.excusemi.pulsesquared.wakeup.LEFTOVER"

    /**
     * The summary of [GROUP_ALERT]: silent (its children alert, GROUP_ALERT_CHILDREN), on the quiet channel. With a
     * summary the group is a real app group, so Android never takes a later phase's post under the other id for a
     * group child without summary and aggregates it silenced.
     */
    internal fun alertSummary(context: Context): Notification {
        channels(context)
        return NotificationCompat.Builder(context, QUIET)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(R.string.wakeup_title))
            .setGroup(GROUP_ALERT)
            .setGroupSummary(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(screen(context))
            .build()
    }

    private fun postAlertSummary(context: Context) { runCatching { manager(context)?.notify(ID_ALERT_SUMMARY, alertSummary(context)) } }

    /** Nothing of [GROUP_ALERT] shows any more (a quiet phase, the service ends): its summary goes. */
    fun cancelAlertSummary(context: Context) { runCatching { manager(context)?.cancel(ID_ALERT_SUMMARY) } }

    /**
     * The summary of [GROUP_BUZZ]: on the buzz channel (shown on the lock screen, no sound), never alerting itself
     * (GROUP_ALERT_CHILDREN), not marked silent (a silent one is hidden there).
     */
    internal fun buzzSummary(context: Context): Notification {
        channels(context)
        return NotificationCompat.Builder(context, BUZZ)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(R.string.wakeup_title))
            .setGroup(GROUP_BUZZ)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(screen(context))
            .build()
    }

    private fun postBuzzSummary(context: Context) { runCatching { manager(context)?.notify(ID_BUZZ_SUMMARY, buzzSummary(context)) } }

    /** The buzz no longer shows (another phase, the service ends): its summary goes. */
    fun cancelBuzzSummary(context: Context) { runCatching { manager(context)?.cancel(ID_BUZZ_SUMMARY) } }

    /** [b] in [GROUP_ALERT], alerting by itself. */
    private fun alerting(b: NotificationCompat.Builder): NotificationCompat.Builder =
        b.setGroup(GROUP_ALERT).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** The alarm's channels, for its other notifications. */
    fun ensureChannels(context: Context) = channels(context)

    private fun channels(context: Context) {
        val m = manager(context) ?: return
        m.createNotificationChannel(NotificationChannel(RINGING, context.getString(R.string.wakeup_channel_ringing), NotificationManager.IMPORTANCE_HIGH).apply {
            // The service plays the sound and vibrates itself, rising.
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        m.createNotificationChannel(NotificationChannel(QUIET, context.getString(R.string.wakeup_channel_quiet), NotificationManager.IMPORTANCE_LOW))
        m.createNotificationChannel(NotificationChannel(BUZZ, context.getString(R.string.wakeup_channel_buzz), NotificationManager.IMPORTANCE_HIGH).apply {
            // The watch buzzes; the phone stays silent (its own ring comes later, on its own channel).
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        runCatching { m.deleteNotificationChannel(OLD_BUZZ) }
        m.createNotificationChannel(NotificationChannel(UP, context.getString(R.string.wakeup_channel_up), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        m.createNotificationChannel(NotificationChannel(INFO, context.getString(R.string.wakeup_channel_info), NotificationManager.IMPORTANCE_DEFAULT))
        m.createNotificationChannel(NotificationChannel(FALLBACK, context.getString(R.string.wakeup_channel_fallback), NotificationManager.IMPORTANCE_HIGH).apply {
            // Only when the service could not start: the notification itself must ring.
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: Uri.EMPTY,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    /** True when Android lets the alarm open its screen over the lock screen. */
    fun canFullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || manager(context)?.canUseFullScreenIntent() == true

    private fun page(context: Context): Intent =
        Intent(context, WakeUpActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

    private fun screen(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 45, page(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun snooze(context: Context): PendingIntent = PendingIntent.getService(
        context, 46, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SNOOZE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun stop(context: Context): PendingIntent = PendingIntent.getService(
        context, 49, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun answer(context: Context): PendingIntent = PendingIntent.getService(
        context, 51, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_AWAKE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun noMoreAsks(context: Context): PendingIntent = PendingIntent.getService(
        context, 52, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_NO_MORE_ASKS),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The question at the time of [s]'s alarm, likely up already: as the awake check's, with only "I'm awake". */
    internal fun askUpBuilder(context: Context, s: WakeState.Asking): NotificationCompat.Builder =
        question(context, context.getString(R.string.wakeup_ask_up_text, WakeUpRuntime.clock(context, s.alarm), WakeUpRuntime.clock(context, s.asked + WakeUpMachine.ANSWER)))

    /** "Are you awake?" in the awake check, with "I'm awake" and "Don't ask again this morning". */
    internal fun askBuilder(context: Context, s: WakeState.AwakeCheck, asked: java.time.Instant): NotificationCompat.Builder =
        question(context, context.getString(R.string.wakeup_awake_ask_text, WakeUpRuntime.clock(context, asked + WakeUpMachine.ANSWER)))
            .addAction(0, context.getString(R.string.wakeup_awake_no_more), noMoreAsks(context))

    /** "Are you awake?": heads-up over the lock screen (full screen when allowed) with "I'm awake". */
    private fun question(context: Context, text: String): NotificationCompat.Builder {
        channels(context)
        val b = NotificationCompat.Builder(context, RINGING)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(R.string.wakeup_awake_ask))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            // Shown at once: Android 12+ may hold a new foreground service's notification back up to 10 s.
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(screen(context))
            .addAction(0, context.getString(R.string.wakeup_awake_yes), answer(context))
        alerting(b)
        if (canFullScreen(context)) b.setFullScreenIntent(screen(context), true)
        return b
    }

    internal fun ringingBuilder(context: Context, s: WakeState.Ringing, channel: String): NotificationCompat.Builder {
        channels(context)
        val title = if (s.stillInBed) context.getString(R.string.wakeup_still_in_bed)
            else context.getString(R.string.wakeup_ringing_title, WakeUpRuntime.clock(context, s.alarm))
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(title)
            .setContentText(context.getString(if (WakeUpStore(context).heavyFor(s.alarm)) R.string.wakeup_ringing_text_heavy else R.string.wakeup_ringing_text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(screen(context))
        alerting(b)
        // Without the full-screen permission it shows as a heads-up notification that opens the alarm screen.
        if (canFullScreen(context)) b.setFullScreenIntent(screen(context), true)
        if (!s.stillInBed && s.snoozesLeft > 0) b.addAction(0, context.getString(R.string.wakeup_snooze_short), snooze(context))
        return b
    }

    /** What follows the watch's buzz [s]: the phone rings loud at a time, or the watch buzzes until stopped. */
    fun buzzNote(context: Context, s: WakeState.Buzzing): String =
        if (s.phone) context.getString(R.string.wakeup_buzz_note_phone, WakeUpRuntime.clock(context, s.since + s.phoneAfter))
        else context.getString(R.string.wakeup_buzz_note)

    /**
     * The watch buzzes, the phone stays silent: Stop here (no press on the watch reaches the app). The alarm page with the same
     * choices opens full screen when allowed, else by a tap. Buzzing again after an unanswered "Are you awake?":
     * "I'm awake" first, a late answer.
     */
    internal fun buzzBuilder(context: Context, s: WakeState.Buzzing): NotificationCompat.Builder {
        channels(context)
        val again = s.awakeUntil != null
        val text = if (again) listOf(context.getString(R.string.wakeup_buzz_again), buzzNote(context, s), context.getString(R.string.wakeup_buzz_stop_again)).joinToString(" ")
            else buzzNote(context, s)
        val b = NotificationCompat.Builder(context, BUZZ)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(if (again) context.getString(R.string.wakeup_awake_ask) else context.getString(R.string.wakeup_buzz_title, WakeUpRuntime.clock(context, s.alarm)))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            // Not marked silent (a silent notification is hidden on the lock screen): its channel has no sound and no
            // vibration, and an update never alerts again.
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_BUZZ)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // Stop and "I'm awake" on the lock screen too: nothing private in it.
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(screen(context))
        if (canFullScreen(context)) b.setFullScreenIntent(screen(context), true)
        if (again) b.addAction(0, context.getString(R.string.wakeup_awake_yes), answer(context))
        return b.addAction(0, context.getString(R.string.wakeup_stop), stop(context))
    }

    /** The service's notification for [s]. */
    fun service(context: Context, s: WakeState): Notification {
        if (s is WakeState.Ringing) return ringingBuilder(context, s, RINGING).build()
        channels(context)
        if (s is WakeState.AwakeCheck && s.asked != null) return askBuilder(context, s, s.asked).build()
        if (s is WakeState.Asking) return askUpBuilder(context, s).build()
        if (s is WakeState.Buzzing) return buzzBuilder(context, s).build()
        val text = when (s) {
            is WakeState.Early -> {
                // "Never, only the watch": the phone does not ring loud after the watch.
                val after = if (s.phone) WakeUpStore(context).load().phoneAfter else null
                context.getString(if (after != null) R.string.wakeup_quiet_early_phone else R.string.wakeup_quiet_early, WakeUpRuntime.clock(context, s.alarm),
                    WakeUpRuntime.clock(context, s.alarm + (after ?: WakeUpMachine.PHONE_AFTER)))
            }
            is WakeState.Checking -> context.getString(R.string.wakeup_quiet_checking, WakeUpRuntime.clock(context, s.dismissed + WakeUpMachine.CHECK))
            is WakeState.AwakeCheck -> context.getString(R.string.wakeup_quiet_awake, WakeUpRuntime.clock(context, s.until))
            else -> context.getString(R.string.wakeup_title)
        }
        return NotificationCompat.Builder(context, QUIET)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(R.string.wakeup_title))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            // Not ringing: the alarm screen would close at once, so the tap opens the alarm page.
            .setContentIntent(WakeUpOpen.pending(context, 54))
            .build()
    }

    /**
     * What needs the person now and opens the alarm page full screen: the watch's buzz, a ring (the first, the loud one, "Still in bed?",
     * the one after a snooze, each stretch) or "Are you awake?". Null: a quiet phase. A new key is a new phase.
     */
    fun attentionKey(s: WakeState): Any? = when (s) {
        is WakeState.Ringing, is WakeState.Buzzing -> WakeUpRing.key(s)
        is WakeState.Asking, is WakeState.AwakeCheck -> WakeUpRing.key(s)
        else -> null
    }

    /**
     * The id the service's notification is posted under. Android opens a full-screen intent only for a new
     * notification: an update of the one already showing (the quiet "checking" line becoming "Still in bed?", the
     * buzz becoming the loud ring) stays a notification, the screen off. So each new phase that needs the person moves
     * to the other id: startForeground with a new id removes the old notification and posts a new one. Updates inside
     * a phase (the proof counting up) keep the id and do not alert again. The channel has no sound: a new post adds none.
     */
    internal class ServiceSlot {
        var id = ID_SERVICE
            private set
        private var shown: Any? = null

        /** The id to post [s] under; [replaced] gets the id it moves from, if it moves. */
        fun next(s: WakeState, replaced: (Int) -> Unit = {}): Int {
            val key = attentionKey(s) ?: return id
            if (key == shown) return id
            shown = key
            val old = id
            id = if (id == ID_SERVICE) ID_ATTENTION else ID_SERVICE
            replaced(old)
            return id
        }
    }

    /**
     * [host] in the foreground with its notification for [s], under the id [slot] gives: a phase that needs the
     * person is a new post (its full screen opens with the screen off); the previous id is cleared.
     */
    internal fun foreground(host: android.app.Service, slot: ServiceSlot, s: WakeState, type: Int) {
        val n = service(host, s)
        var replaced: Int? = null
        val id = slot.next(s) { replaced = it }
        // A phase that needs the person: a gentle line left from before (missed, stopped) goes first, so the ring is
        // never grouped with it; the group's summary is up before its child.
        if (replaced != null) cancelLeftoverInfo(host)
        val alerting = n.group == GROUP_ALERT
        if (alerting) postAlertSummary(host)
        val buzz = s is WakeState.Buzzing
        if (buzz) postBuzzSummary(host)
        // A new full-screen post with the screen off: the screen it lights is the page's, not the phone in use.
        if (replaced != null) PageHold.current.posted(n.fullScreenIntent != null, host.getSystemService(android.os.PowerManager::class.java)?.isInteractive == false)
        androidx.core.app.ServiceCompat.startForeground(host, id, n, type)
        replaced?.let { old -> runCatching { manager(host)?.cancel(old) } }
        // On a phone in use Android shows a banner instead of the page: with the app itself in front the page opens, once.
        if (buzz && replaced != null && AppForeground.inFront.value) runCatching { host.startActivity(page(host)) }
        if (!alerting) cancelAlertSummary(host)
        if (!buzz) cancelBuzzSummary(host)
    }

    /**
     * The service could not start: a notification that rings by itself and opens the alarm screen. [alone]: nothing else
     * plays, so it repeats its sound until it is answered, at most as long as a ringing lasts. False: the app's
     * notifications are off, nothing rings.
     */
    fun fallback(context: Context, s: WakeState.Ringing, alone: Boolean = false): Boolean {
        cancelLeftoverInfo(context)
        postAlertSummary(context)
        val b = ringingBuilder(context, s, FALLBACK).setOngoing(false).setAutoCancel(true)
        if (alone) b.setTimeoutAfter(WakeUpMachine.CAP.toMillis())
        return ring(context, b, alone)
    }

    /** Posts [b], which rings by its channel; [repeat]: over and over. False: Android shows none of it. */
    private fun ring(context: Context, b: NotificationCompat.Builder, repeat: Boolean): Boolean = runCatching {
        val m = manager(context) ?: return false
        val n = b.build()
        if (repeat) n.flags = n.flags or Notification.FLAG_INSISTENT
        m.notify(ID_FALLBACK, n)
        m.areNotificationsEnabled() && m.getNotificationChannel(FALLBACK)?.importance != NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    /** The service could not start for the question at the alarm's time: a notification asks until the alarm starts. */
    fun fallbackAsk(context: Context, s: WakeState.Asking) = ask(context, askUpBuilder(context, s))

    /** The same for the awake check's question, open since [asked]. */
    fun fallbackAsk(context: Context, s: WakeState.AwakeCheck, asked: java.time.Instant) = ask(context, askBuilder(context, s, asked))

    private fun ask(context: Context, b: NotificationCompat.Builder) {
        postAlertSummary(context)
        runCatching { manager(context)?.notify(ID_FALLBACK, b.setOngoing(false).setTimeoutAfter(WakeUpMachine.ANSWER.toMillis()).build()) }
    }

    /** The alarm [at] while the phone is locked after a restart, with [stop] as its Stop. Reads nothing kept behind the lock. */
    internal fun lockedBuilder(context: Context, at: java.time.Instant, channel: String, stop: PendingIntent): NotificationCompat.Builder {
        channels(context)
        val text = context.getString(R.string.wakeup_locked_text)
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(R.string.wakeup_locked_title, lockedClock(context, at)))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .addAction(0, context.getString(R.string.wakeup_stop), stop)
    }

    internal fun lockedClock(context: Context, at: java.time.Instant): String {
        val t = at.atZone(java.time.ZoneId.systemDefault())
        return io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context),
            context.resources.configuration.locales[0] ?: java.util.Locale.getDefault())
    }

    /**
     * [LockedWakeUpService] was refused: the notification rings the alarm [at] by itself, over and over, until its Stop,
     * a swipe or the time a ringing lasts. Its page opens full screen when allowed. False: nothing can ring.
     */
    fun lockedRing(context: Context, at: java.time.Instant): Boolean {
        val stop = WakeUpRuntime.broadcast(context, 58, LockedWakeUp.ACTION_NOTICE_STOP, at)
        val page = PendingIntent.getActivity(context, 59, Intent(context, LockedWakeUpActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = alerting(lockedBuilder(context, at, FALLBACK, stop))
            .setDeleteIntent(stop)
            .setContentIntent(page)
            .setTimeoutAfter(LockedWakeUpService.CAP_MS)
        if (canFullScreen(context)) b.setFullScreenIntent(page, true)
        postAlertSummary(context)
        return ring(context, b, repeat = true)
    }

    fun cancelLockedRing(context: Context) { cancelFallback(context); cancelAlertSummary(context) }

    /**
     * "Up already?" before the time of [alarm], with "I'm up, skip". No sound or vibration ([UP]: it
     * shows on the lock screen too); gone at [alarm] ([forMs] from now). [tapped]: it says that the skip was taken. Both
     * say what a skip does: at its time the alarm still asks once, unless you are walking around.
     */
    fun upNotice(context: Context, alarm: java.time.Instant, forMs: Long, tapped: Boolean = false) {
        channels(context)
        val text = context.getString(if (tapped) R.string.wakeup_up_skipped_text else R.string.wakeup_up_notice_text, WakeUpRuntime.clock(context, alarm))
        val b = NotificationCompat.Builder(context, UP)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(if (tapped) R.string.wakeup_up_skipped else R.string.wakeup_up_notice, WakeUpRuntime.clock(context, alarm)))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(forMs)
            .setGroup(GROUP_UP)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(WakeUpOpen.pending(context, 55))
        if (!tapped) b.addAction(0, context.getString(R.string.wakeup_up_notice_skip), WakeUpRuntime.broadcast(context, 56, WakeUpRuntime.ACTION_SKIP, alarm))
        runCatching { manager(context)?.notify(ID_UP, b.build()) }
    }

    fun cancelUpNotice(context: Context) { runCatching { manager(context)?.cancel(ID_UP) } }

    fun cancelFallback(context: Context) { runCatching { manager(context)?.cancel(ID_FALLBACK) } }

    /**
     * A new ring or question starts: a gentle line of a morning that is over ([info] with leftover: missed, stopped)
     * goes.
     */
    fun cancelLeftoverInfo(context: Context) {
        runCatching {
            val m = manager(context) ?: return
            if (m.activeNotifications.any { it.id == ID_INFO && it.notification.extras.getBoolean(EXTRA_LEFTOVER, false) }) m.cancel(ID_INFO)
        }
    }

    /** A gentle line; [leftover]: of a morning that is over (the ringing stopped at its cap, the alarm was missed). */
    fun info(context: Context, title: String, text: String, leftover: Boolean = false) {
        runCatching { manager(context)?.notify(ID_INFO, infoBuilder(context, title, text, leftover).build()) }
    }

    /** The gentle line: its own group ([GROUP_INFO]), apart from the ring's. */
    internal fun infoBuilder(context: Context, title: String, text: String, leftover: Boolean = false): NotificationCompat.Builder {
        channels(context)
        val open = WakeUpOpen.pending(context, 47)
        return NotificationCompat.Builder(context, INFO)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP_INFO)
            .addExtras(android.os.Bundle().apply { putBoolean(EXTRA_LEFTOVER, leftover) })
    }
}
