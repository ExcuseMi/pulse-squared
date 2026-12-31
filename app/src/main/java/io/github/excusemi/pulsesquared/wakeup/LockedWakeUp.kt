package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.os.UserManager
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import timber.log.Timber

/** The minimal copy of the next planned wake-up that a phone still locked after a restart can read. Nothing secret. */
data class BootCopy(val at: Instant, val alarmId: String, val level: WakeLevel, val sound: String?) {
    val phone: Boolean get() = level == WakeLevel.WATCH_THEN_PHONE
}

/**
 * The wake-up alarm before the first unlock after a restart. [WakeUpStore] is in credential-protected storage, which
 * Android opens only after the first unlock (BOOT_COMPLETED comes then too): an overnight restart would lose the alarm.
 * Each planning keeps a [BootCopy] in device-protected storage; LOCKED_BOOT_COMPLETED sets the alarm from it, and while
 * the phone stays locked [LockedWakeUpService] rings it. Android refuses that service to an inexact alarm ("Alarms &
 * reminders" off): a notification that sounds by itself rings then ([ringByNotice]). After the unlock the full alarm
 * takes over.
 */
object LockedWakeUp {
    private const val PREFS = "wake_up_boot"
    private const val KEY = "next"
    private const val KEY_LINES = "log_lines"
    private const val KEY_RANG = "rang"
    private const val KEY_ASKED = "asked"
    private const val CODE_ASKED = 57
    private const val KEY_STOPPED = "stopped"
    /** The alarm a notification rings now ([ringByNotice]), and since when. */
    private const val KEY_NOTICE = "notice"
    private const val KEY_NOTICE_SINCE = "notice_since"
    /** Stop on that notification, or swiped away; Android sends it too when its time is over. */
    const val ACTION_NOTICE_STOP = "io.github.excusemi.pulsesquared.WAKE_UP_LOCKED_NOTICE_STOP"
    /** The alarms set inexact ([markInexact]), as ms. */
    private const val KEY_INEXACT = "inexact"
    /** An alarm set inexact still rings this long after its time: Android gives it a window of an hour. */
    val LATE_INEXACT: Duration = Duration.ofMinutes(75)

    /** Pure: "ms|alarmId|LEVEL|sound" (sound may be empty). */
    fun encode(c: BootCopy): String = listOf(c.at.toEpochMilli().toString(), c.alarmId.replace("|", ""), c.level.name, c.sound.orEmpty()).joinToString("|")

    fun decode(text: String?): BootCopy? {
        val p = text?.split('|', limit = 4) ?: return null
        if (p.size != 4) return null
        val at = p[0].toLongOrNull()?.let(Instant::ofEpochMilli) ?: return null
        val level = WakeLevel.entries.firstOrNull { it.name == p[2] } ?: return null
        return BootCopy(at, p[1], level, p[3].ifEmpty { null })
    }

    private fun prefs(context: Context) = context.applicationContext.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(context: Context, copy: BootCopy?) {
        runCatching {
            val e = prefs(context).edit()
            if (copy == null) e.remove(KEY) else e.putString(KEY, encode(copy))
            e.apply()
        }.onFailure { Timber.w(it, "Wake-up: boot copy not kept") }
    }

    /**
     * The alarm that asks "Are you awake?" now ([s]; null: none): after a restart nobody can answer it any more, so it
     * rings from this copy while the phone is locked ([rearm]).
     */
    fun saveAsking(context: Context, s: WakeState.Asking?, sound: String?) {
        runCatching {
            val p = prefs(context)
            if (s == null && !p.contains(KEY_ASKED)) return
            val copy = s?.let { encode(BootCopy(it.alarm, "", if (it.phone) WakeLevel.WATCH_THEN_PHONE else WakeLevel.WATCH, sound)) }
            p.edit().putString(KEY_ASKED, copy).commit()
        }.onFailure { Timber.w(it, "Wake-up: asked alarm not kept") }
    }

    /** How [alarm] was set: inexact it may come late by Android's own doing ([lateFor]). Readable while locked. */
    fun markInexact(context: Context, alarm: Instant, inexact: Boolean, now: Instant = Instant.now()) {
        runCatching {
            val p = prefs(context)
            val old = p.getStringSet(KEY_INEXACT, null).orEmpty()
            val kept = old.filter { (it.toLongOrNull() ?: 0L) > now.minus(Duration.ofDays(1)).toEpochMilli() }.toSet() - alarm.toEpochMilli().toString()
            val new = if (inexact) kept + alarm.toEpochMilli().toString() else kept
            if (new != old) p.edit().putStringSet(KEY_INEXACT, new).commit()
        }.onFailure { Timber.w(it, "Wake-up: inexact alarm not kept") }
    }

    fun setInexact(context: Context, alarm: Instant): Boolean =
        runCatching { alarm.toEpochMilli().toString() in prefs(context).getStringSet(KEY_INEXACT, null).orEmpty() }.getOrDefault(false)

    /** How long after its time [alarm] still rings: [LATE_INEXACT] when it was set inexact, else [WakeUpMachine.STALE]. */
    fun lateFor(context: Context, alarm: Instant): Duration = if (setInexact(context, alarm)) LATE_INEXACT else WakeUpMachine.STALE

    /** Set inexact, rung while locked and stopped: another restart does not ring it again. */
    private fun doneInexact(context: Context, alarm: Instant): Boolean = setInexact(context, alarm) && wasStopped(context, alarm)

    private fun asked(context: Context): BootCopy? = runCatching { decode(prefs(context).getString(KEY_ASKED, null)) }.getOrNull()

    /** [alarm] rang while the phone was locked and was stopped there, or ended at its cap. */
    fun stopped(context: Context, alarm: Instant) { runCatching { prefs(context).edit().putLong(KEY_STOPPED, alarm.toEpochMilli()).commit() } }

    fun wasStopped(context: Context, alarm: Instant): Boolean = runCatching { prefs(context).getLong(KEY_STOPPED, 0L) == alarm.toEpochMilli() }.getOrDefault(false)

    fun load(context: Context): BootCopy? = runCatching { decode(prefs(context).getString(KEY, null)) }.getOrNull()

    /** True while the person has not unlocked since the restart (credential-protected storage is closed). */
    fun locked(context: Context): Boolean = context.getSystemService(UserManager::class.java)?.isUserUnlocked == false

    /** A line for the App log, kept until the full app runs after the unlock ([drainLines]). */
    fun note(context: Context, line: String) {
        Timber.i(line)
        runCatching {
            val p = prefs(context)
            val lines = p.getString(KEY_LINES, null).orEmpty().split('\n').filter { it.isNotBlank() }.takeLast(19) + line.replace('\n', ' ')
            p.edit().putString(KEY_LINES, lines.joinToString("\n")).apply()
        }
    }

    fun drainLines(context: Context): List<String> = runCatching {
        val p = prefs(context)
        val lines = p.getString(KEY_LINES, null).orEmpty().split('\n').filter { it.isNotBlank() }
        if (lines.isNotEmpty()) p.edit().remove(KEY_LINES).apply()
        lines
    }.getOrDefault(emptyList())

    /** Pure: [at] in phone time with its weekday ("Sat 10:00"), for the log lines written before the first unlock. */
    fun phoneTime(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH).format(at.atZone(zone))

    /** LOCKED_BOOT_COMPLETED: the alarm clock of the kept copy, when it is still ahead (or only just passed). */
    fun rearm(context: Context, now: Instant = Instant.now(), manager: AlarmManager? = context.getSystemService(AlarmManager::class.java)): BootCopy? {
        manager ?: return null
        ringAsked(context, now, manager)
        val copy = load(context) ?: return null
        if (doneInexact(context, copy.at)) {
            note(context, "Wake-up: restart while locked, the alarm at ${phoneTime(copy.at)} was stopped already, not set")
            return null
        }
        if (copy.at < now - lateFor(context, copy.at)) {
            note(context, "Wake-up: restart while locked, the kept alarm at ${phoneTime(copy.at)} passed, not set")
            return null
        }
        val at = maxOf(copy.at, now.plusSeconds(5))
        return runCatching {
            val exact = setClock(context, manager, at, WakeUpRuntime.broadcast(context, WakeUpRuntime.CODE_FIRE, WakeUpRuntime.ACTION_FIRE, copy.at, copy.phone))
            if (!exact) markInexact(context, copy.at, true, now)
            note(context, "Wake-up: restart while locked, the alarm at ${phoneTime(copy.at)} set from the kept copy" + if (exact) "" else INEXACT)
            copy
        }.onFailure { notSet(context, copy.at, it) }.getOrNull()
    }

    private const val INEXACT = ", inexact (exact alarms not allowed), it may ring late"

    /** The alarm clock, else (Android refuses exact alarms: it throws) the inexact alarm. True: the alarm clock. */
    private fun setClock(context: Context, manager: AlarmManager, at: Instant, fire: PendingIntent): Boolean = try {
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), WakeUpRuntime.show(context)), fire)
        true
    } catch (e: SecurityException) {
        Timber.w(e, "Wake-up: locked alarm clock refused, set inexact")
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), fire)
        false
    }

    private fun notSet(context: Context, alarm: Instant, e: Throwable) {
        Timber.w(e, "Wake-up: locked alarm not set")
        note(context, "Wake-up: restart while locked, the alarm at ${phoneTime(alarm)} could not be set (${e.javaClass.simpleName})")
    }

    /** The alarm that was asking when the phone restarted: it rings when its answer was due, or now. */
    private fun ringAsked(context: Context, now: Instant, manager: AlarmManager) {
        val asked = asked(context)?.takeIf { it.at >= now - lateFor(context, it.at) && !doneInexact(context, it.at) } ?: return
        val at = maxOf(asked.at + WakeUpMachine.ANSWER, now.plusSeconds(5))
        runCatching {
            val exact = setClock(context, manager, at, WakeUpRuntime.broadcast(context, CODE_ASKED, WakeUpRuntime.ACTION_FIRE, asked.at, asked.phone))
            if (!exact) markInexact(context, asked.at, true, now)
            note(context, "Wake-up: restart while locked, the alarm at ${phoneTime(asked.at)} was asking \"Are you awake?\", it rings" + if (exact) "" else INEXACT)
        }.onFailure { notSet(context, asked.at, it) }
    }

    /**
     * An alarm broadcast while the phone is locked: the alarm's time rings the phone (the app cannot reach the watch
     * before the unlock; the watch's own alarm rings on the watch). Everything else waits for the unlock.
     */
    fun onLockedAlarm(context: Context, action: String?, alarm: Long): Boolean {
        if (action != WakeUpRuntime.ACTION_FIRE || alarm <= 0) {
            Timber.i("Wake-up: $action while locked, left for the unlock")
            return false
        }
        val copy = listOf(load(context), asked(context)).firstOrNull { it?.at?.toEpochMilli() == alarm }
        val at = Instant.ofEpochMilli(alarm)
        if (doneInexact(context, at)) {
            note(context, "Wake-up: the alarm at ${phoneTime(at)} was stopped already, not rung again")
            return false
        }
        if (setInexact(context, at) && tooLate(context, at, Instant.now())) {
            note(context, "Wake-up: the alarm at ${phoneTime(at)} came over ${LATE_INEXACT.toMinutes()} min late while the phone is locked, not rung")
            return false
        }
        // Before the unlock the app cannot reach the watch: a watch-only alarm rings on the phone too.
        val watchOnly = if (copy != null && !copy.phone) " (watch-only, no watch reachable)" else ""
        if (LockedWakeUpService.start(context, at, copy?.sound)) {
            note(context, "Wake-up: the alarm at ${phoneTime(at)} rings while the phone is locked$watchOnly")
            runCatching { prefs(context).edit().putLong(KEY_RANG, alarm).apply() }
            return true
        }
        if (ringByNotice(context, at, watchOnly)) return true
        note(context, "Wake-up: the alarm at ${phoneTime(at)} could not ring while the phone is locked: Android refused its service, and the app's notifications are off$watchOnly")
        return false
    }

    /** The alarm [at] rings by a notification, without the service Android refused. False: it cannot show either. */
    internal fun ringByNotice(context: Context, at: Instant, watchOnly: String = "", now: Instant = Instant.now()): Boolean {
        if (!WakeUpNotifications.lockedRing(context, at)) return false
        note(context, "Wake-up: the alarm at ${phoneTime(at)} rings by a notification while the phone is locked, Android refused its service$watchOnly")
        runCatching {
            prefs(context).edit().putLong(KEY_RANG, at.toEpochMilli()).putLong(KEY_NOTICE, at.toEpochMilli()).putLong(KEY_NOTICE_SINCE, now.toEpochMilli()).commit()
        }
        return true
    }

    /** The alarm a notification rings now; null: none, or its time is over. */
    fun ringingByNotice(context: Context, now: Instant = Instant.now()): Instant? = notice(context)?.takeIf { !noticeOver(context, now) }

    private fun notice(context: Context): Instant? =
        runCatching { prefs(context).getLong(KEY_NOTICE, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli) }.getOrNull()

    private fun noticeOver(context: Context, now: Instant): Boolean =
        now.toEpochMilli() >= runCatching { prefs(context).getLong(KEY_NOTICE_SINCE, 0L) }.getOrDefault(0L) + LockedWakeUpService.CAP_MS

    private fun endNotice(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_NOTICE).remove(KEY_NOTICE_SINCE).commit() }
        WakeUpNotifications.cancelLockedRing(context)
    }

    /** The notification that rings [alarm] was stopped, swiped away, or its time was over: it does not ring again. */
    fun noticeStopped(context: Context, alarm: Instant, now: Instant = Instant.now()) {
        // A late tap on one that ended already changes nothing.
        if (notice(context) != alarm) return
        stopped(context, alarm)
        note(context, "Wake-up: the locked alarm at ${phoneTime(alarm)} " + if (noticeOver(context, now)) "rang for 10 min, stopped" else "stopped")
        endNotice(context)
    }

    /** The phone is unlocked: a notification that still rings ends; its alarm, for the full alarm to take over. */
    fun takeOverNotice(context: Context, now: Instant = Instant.now()): Instant? {
        val alarm = notice(context) ?: return null
        if (noticeOver(context, now)) { noticeStopped(context, alarm, now); return null }
        endNotice(context)
        note(context, "Wake-up: the locked alarm at ${phoneTime(alarm)} unlocked, " + if (tooLate(context, alarm, now)) "it came too late to go on" else "the full alarm takes over")
        return alarm
    }

    /** At [now] the full alarm would call [alarm] missed ([lateFor]). */
    private fun tooLate(context: Context, alarm: Instant, now: Instant): Boolean = now > alarm + lateFor(context, alarm)

    /**
     * The full alarm goes on with [alarm], which rang until the unlock. One so late that the full alarm no longer rings
     * it is done with the unlock: it rang, so it is not told as missed.
     */
    fun goOn(context: Context, alarm: Instant, now: Instant = Instant.now()) {
        if (tooLate(context, alarm, now)) stopped(context, alarm)
        else runCatching { WakeUpReceiver.deliver(context, WakeEvent.Fire(alarm, true)) }.onFailure { Timber.w(it, "Wake-up: not taken over after the unlock") }
    }

    /** The last alarm that rang while the phone was locked: no full alarm fired for it, yet it was not missed. */
    fun rang(context: Context): Instant? = runCatching { prefs(context).getLong(KEY_RANG, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli) }.getOrNull()
}
