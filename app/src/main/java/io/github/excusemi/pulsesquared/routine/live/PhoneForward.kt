package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.DndWay
import io.github.excusemi.pulsesquared.notifications.Glance
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.NotificationUpdates
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationDelivery
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy
import io.github.excusemi.pulsesquared.notifications.WatchNotifications
import io.github.excusemi.pulsesquared.notifications.Who
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.News
import org.avmedia.gshockapi.AppNotification

/** What the phone shows on its way to the routines on its app: a notification, or a call the phone's state tells. */
object PhoneForward {
    /** [n] as the watch would show it, for the routines' forward step ([PhoneMirror]). */
    fun post(c: Context, key: String, n: AppNotification, who: Who, dnd: DndWay, at: Long) {
        fun shown(appName: Boolean) = runCatching { Glance.phone(n, who, listOf(c.getString(R.string.app_name)), appName = appName) }.getOrNull()
        PhoneMirror.post(key, PhoneMirror.Posted(n, shown(false), dnd, at, named = shown(true)))
    }

    /** The routines on "Notification from [apps]" ([call]: on "Incoming call") decide; how far a forwarded one got, null when none took it. In their line ([LiveRoutines.submit]). [update]: what it is when posted again. */
    suspend fun fire(key: String, pkg: String, app: String, n: AppNotification, who: Who, at: Long, channel: String? = null, call: Boolean = false,
        update: NotificationUpdates.Verdict? = null): PhoneMirror.Way? {
        if (update?.again == true) {
            AppLog.log(LogSource.App, NotificationUpdates.line(app, update))
            // As a new one: that it went to the watch a moment ago does not hold it back.
            if (update.news == News.NEW) AppSteps.newAgain(key)
        }
        if (call) LiveRoutines.fire(B.CALL, PhoneRoutines.call(key, at, pkg, app, n.title, n.text, who))
        else LiveRoutines.fire(B.NOTIFICATION, PhoneRoutines.fire(key, at, pkg, app, n.title, n.text, who, channel = channel, news = update?.news, time = update?.time ?: 0))
        // A forwarded one is a row in Recent and Activity, as before the routines: sent, or not (yet) with no watch connected.
        return PhoneMirror.wayOf(key).also { way ->
            when (way) {
                // Said when it is so: it may wait for the watch, and a call may be over before its turn.
                PhoneMirror.Way.SENT -> PhoneNotificationDelivery.say(app, PhoneMirror.silentUpdateOnly(key), PhoneMirror.endsOf(key))
                PhoneMirror.Way.WAITS -> PhoneNotificationPolicy.decisionEvent(app, null, waits = true)
                PhoneMirror.Way.NOT_SENT -> PhoneNotificationPolicy.decisionEvent(app, PhoneNotificationPolicy.NO_WATCH)
                null -> Unit
            }
        }
    }

    /** The notification [key] is gone (or a [call] no longer rings): off every watch, its routines' occurrence ended. */
    fun gone(c: Context, key: String, call: Boolean) {
        // A dismissal works whatever the routines are now: straight to the mirror layer.
        WatchNotifications.removedOnPhone(key)
        PhoneMirror.removed(key)
        LiveRoutines.submit(c, "notification removed") {
            // In the line behind its forward and before the next call's.
            if (call) AppSteps.callEnded(key)
            if (!LiveRoutines.mayBeOpen(key)) return@submit
            // Behind its forward: one that waited for a watch is not sent any more.
            AppSteps.mirrorGone(key)
            LiveRoutines.end(B.NOTIFICATION, key)
            if (call) LiveRoutines.end(B.CALL, key)
        }
    }
}
