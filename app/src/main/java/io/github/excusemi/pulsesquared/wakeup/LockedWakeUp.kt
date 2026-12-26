package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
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
 * the phone stays locked [LockedWakeUpService] rings it. After the unlock the full alarm takes over.
 */
object LockedWakeUp {
    private const val PREFS = "wake_up_boot"
    private const val KEY = "next"
    private const val KEY_LINES = "log_lines"
    private const val KEY_RANG = "rang"
    private const val KEY_ASKED = "asked"
    private const val CODE_ASKED = 57
    private const val KEY_STOPPED = "stopped"
    /** A copy whose time passed by more than this at the restart is not rung any more. */
    val LATE: Duration = Duration.ofMinutes(30)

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
    fun rearm(context: Context, now: Instant = Instant.now()): BootCopy? {
        ringAsked(context, now)
        val copy = load(context) ?: return null
        if (copy.at < now - LATE) {
            note(context, "Wake-up: restart while locked, the kept alarm at ${phoneTime(copy.at)} passed, not set")
            return null
        }
        val at = maxOf(copy.at, now.plusSeconds(5))
        val manager = context.getSystemService(AlarmManager::class.java) ?: return null
        return runCatching {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), WakeUpRuntime.show(context)),
                WakeUpRuntime.broadcast(context, WakeUpRuntime.CODE_FIRE, WakeUpRuntime.ACTION_FIRE, copy.at, copy.phone))
            note(context, "Wake-up: restart while locked, the alarm at ${phoneTime(copy.at)} set from the kept copy")
            copy
        }.onFailure { Timber.w(it, "Wake-up: locked alarm not set") }.getOrNull()
    }

    /** The alarm that was asking when the phone restarted: it rings when its answer was due, or now. */
    private fun ringAsked(context: Context, now: Instant) {
        val asked = asked(context)?.takeIf { it.at >= now - LATE } ?: return
        val at = maxOf(asked.at + WakeUpMachine.ANSWER, now.plusSeconds(5))
        runCatching {
            context.getSystemService(AlarmManager::class.java)!!.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), WakeUpRuntime.show(context)),
                WakeUpRuntime.broadcast(context, CODE_ASKED, WakeUpRuntime.ACTION_FIRE, asked.at, asked.phone))
            note(context, "Wake-up: restart while locked, the alarm at ${phoneTime(asked.at)} was asking \"Are you awake?\", it rings")
        }.onFailure { Timber.w(it, "Wake-up: asked alarm not set") }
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
        // Before the unlock the app cannot reach the watch: a watch-only alarm rings on the phone too.
        note(context, "Wake-up: the alarm at ${phoneTime(Instant.ofEpochMilli(alarm))} rings while the phone is locked" + if (copy != null && !copy.phone) " (watch-only, no watch reachable)" else "")
        val started = LockedWakeUpService.start(context, Instant.ofEpochMilli(alarm), copy?.sound)
        if (started) runCatching { prefs(context).edit().putLong(KEY_RANG, alarm).apply() }
        return started
    }

    /** The last alarm that rang while the phone was locked: no full alarm fired for it, yet it was not missed. */
    fun rang(context: Context): Instant? = runCatching { prefs(context).getLong(KEY_RANG, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli) }.getOrNull()
}
