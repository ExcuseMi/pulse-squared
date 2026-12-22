package io.github.excusemi.pulsesquared.insights

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDateTime
import java.time.ZoneId
import timber.log.Timber

/**
 * One run of [InsightsRunner] at a set time: when the phone's sleep may stand in for a missing watch night
 * ([PhoneNight.usableAt]), with no watch read or sleep event to run it then. A phone alarm allowed while idle, so it
 * comes with the app's process gone; planned again by each run that still waits for it.
 */
object InsightsAlarm {
    const val ACTION_RUN = "io.github.excusemi.pulsesquared.INSIGHTS_RUN"
    private const val CODE = 0x1A_01

    private fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, CODE, Intent(context, InsightsAlarmReceiver::class.java).setAction(ACTION_RUN),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The run at [at] (a minute after it, so the run finds it passed); one at a time, a later plan replaces it. */
    fun at(context: Context, at: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val ms = at.plusMinutes(1).atZone(zone).toInstant().toEpochMilli()
        runCatching {
            if (io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, intent(context))
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, intent(context))
        }.onFailure { Timber.w(it, "Insights: alarm not set") }
    }
}

/** [InsightsAlarm]'s alarm: runs [InsightsRunner] once. */
class InsightsAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != InsightsAlarm.ACTION_RUN) return
        val pending = goAsync()
        InsightsRunner.trigger(context) { pending.finish() }
    }
}
