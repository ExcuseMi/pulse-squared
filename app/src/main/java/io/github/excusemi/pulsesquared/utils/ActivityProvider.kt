package io.github.excusemi.pulsesquared.utils

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.excusemi.pulsesquared.wakeup.WakeUpActivity
import io.github.excusemi.pulsesquared.widget.WidgetWindowActivity
import java.lang.ref.WeakReference

object ActivityProvider {
    /**
     * The home screen widget's small window and the wake-up alarm's page (it opens by itself) are not the app in front:
     * that would hold a watch's connection and open the watch that connects.
     */
    private fun Activity.isApp(): Boolean = this !is WidgetWindowActivity && this !is WakeUpActivity

    private var currentActivity: WeakReference<Activity>? = null

    fun initialize(application: Application) {
        application.registerActivityLifecycleCallbacks(object :
            Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity.isApp()) currentActivity = WeakReference(activity)
            }

            override fun onActivityStarted(activity: Activity) {
                if (!activity.isApp()) return
                AppForeground.activityStarted()
                currentActivity = WeakReference(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                if (activity.isApp()) currentActivity = WeakReference(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                // Needed to satisfy Interface, but not used here
            }
            override fun onActivityStopped(activity: Activity) {
                if (activity.isApp()) AppForeground.activityStopped()
                // Needed to satisfy Interface, but not used here
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
                // Needed to satisfy Interface, but not used here
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (currentActivity?.get() == activity) {
                    currentActivity = null
                }
            }
        })
    }

    fun getCurrentActivity(): Activity? = currentActivity?.get()
}