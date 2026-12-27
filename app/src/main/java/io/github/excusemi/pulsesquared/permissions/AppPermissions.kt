package io.github.excusemi.pulsesquared.permissions

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

/** What Android must allow, one row each on the Permissions page, in this order when they are alike. */
enum class AppPermission(
    /** The manifest's names this row stands for (asked, or opened, together). */
    val manifest: List<String>,
    @StringRes val title: Int,
    @StringRes val purpose: Int,
    /** Asked with Android's dialog; false: a system settings page grants it. */
    val runtime: Boolean,
) {
    BLUETOOTH(listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), R.string.perm_bluetooth, R.string.perm_bluetooth_why, true),
    NOTIFICATIONS(listOf(Manifest.permission.POST_NOTIFICATIONS), R.string.perm_notifications, R.string.perm_notifications_why, true),
    FULL_SCREEN(listOf(Manifest.permission.USE_FULL_SCREEN_INTENT), R.string.perm_full_screen, R.string.perm_full_screen_why, false),
    EXACT_ALARM(listOf(Manifest.permission.SCHEDULE_EXACT_ALARM), R.string.perm_exact_alarm, R.string.perm_exact_alarm_why, false),
    NOTIFICATION_ACCESS(listOf(Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE), R.string.perm_notification_access, R.string.perm_notification_access_why, false),
    ACTIVITY(listOf(Manifest.permission.ACTIVITY_RECOGNITION, "com.google.android.gms.permission.ACTIVITY_RECOGNITION"),
        R.string.perm_activity, R.string.perm_activity_why, true),
    LOCATION(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), R.string.perm_location, R.string.perm_location_why, true),
    BACKGROUND_LOCATION(listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), R.string.perm_background_location, R.string.perm_background_location_why, true),
    BATTERY(listOf(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS), R.string.perm_battery, R.string.perm_battery_why, false),
    HEALTH_CONNECT(emptyList(), R.string.perm_health_connect, R.string.perm_health_connect_why, false),
    SMS(listOf(Manifest.permission.SEND_SMS), R.string.perm_sms, R.string.perm_sms_why, true),
    /** Optional: a call shows by the phone app's notification without it, so nothing that is on ever misses it. */
    CALLS(listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS), R.string.perm_calls, R.string.perm_calls_why, true),
    CALENDAR(listOf(Manifest.permission.READ_CALENDAR), R.string.perm_calendar, R.string.perm_calendar_why, true),
    TASKER(listOf(AppPermissions.TASKER_RUN), R.string.perm_tasker, R.string.perm_tasker_why, true),
    CAMERA(listOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE), R.string.perm_camera, R.string.perm_camera_why, true),
    INSTALL_APPS(listOf(Manifest.permission.REQUEST_INSTALL_PACKAGES), R.string.perm_install_apps, R.string.perm_install_apps_why, false);

    /** Whether this row stands for the manifest's [name] (Health Connect: each of its own health.* grants). */
    fun covers(name: String): Boolean = name in manifest || (this == HEALTH_CONNECT && name.startsWith(HEALTH_PREFIX))

    companion object {
        const val HEALTH_PREFIX = "android.permission.health."
    }
}

/** A row's state: allowed, missing while something that is on needs it, or not allowed but nothing on needs it. */
enum class PermissionState { GRANTED, MISSING, NOT_NEEDED }

data class PermissionStatus(val permission: AppPermission, val granted: Boolean, val needed: Boolean) {
    val state: PermissionState get() = when {
        granted -> PermissionState.GRANTED
        needed -> PermissionState.MISSING
        else -> PermissionState.NOT_NEEDED
    }
}

object AppPermissions {
    /** Tasker's own permission to run its tasks (the Tasker plugin). */
    const val TASKER_RUN = "net.dinglisch.android.tasker.PERMISSION_RUN_TASKS"

    /** Whether [name] of this app's manifest has a row or is named in [NOT_ASKED] (the receiver guard AndroidX adds is the app's own). */
    fun covered(name: String, packageName: String): Boolean =
        name in NOT_ASKED || name == "$packageName.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" || AppPermission.entries.any { it.covers(name) }

    /**
     * The manifest's permissions no row stands for: Android grants them at install (normal and companion ones), or they
     * are older Androids' names. Reading Do Not Disturb's state needs no grant, so ACCESS_NOTIFICATION_POLICY is never asked.
     */
    val NOT_ASKED: Set<String> = setOf(
        Manifest.permission.INTERNET, Manifest.permission.ACCESS_NETWORK_STATE, Manifest.permission.WAKE_LOCK, Manifest.permission.VIBRATE,
        Manifest.permission.RECEIVE_BOOT_COMPLETED, Manifest.permission.MODIFY_AUDIO_SETTINGS,
        Manifest.permission.FOREGROUND_SERVICE, Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE,
        Manifest.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED, Manifest.permission.FOREGROUND_SERVICE_LOCATION,
        Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN,
        Manifest.permission.REQUEST_COMPANION_RUN_IN_BACKGROUND, Manifest.permission.REQUEST_COMPANION_USE_DATA_IN_BACKGROUND,
        Manifest.permission.REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND,
        Manifest.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE, Manifest.permission.REQUEST_COMPANION_PROFILE_WATCH,
        Manifest.permission.ACCESS_NOTIFICATION_POLICY,
        "com.android.alarm.permission.SET_ALARM", "com.android.alarm.permission.DISMISS_ALARM",
        "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
    )

    /** The permissions this build's manifest asks for (the flavours add some). */
    fun requested(context: Context): Set<String> = runCatching {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.toSet()
    }.getOrNull().orEmpty()

    /** The rows of this build: install unknown apps only where the manifest asks for it (the builds with the updater). */
    fun rows(context: Context): List<AppPermission> {
        val asked = requested(context)
        return AppPermission.entries.filter { it != AppPermission.INSTALL_APPS || Manifest.permission.REQUEST_INSTALL_PACKAGES in asked }
    }

    /** Missing first, then not needed, then allowed; each part in the rows' order. Pure. */
    fun ordered(rows: List<PermissionStatus>): List<PermissionStatus> = rows.sortedBy { it.state.ordinal.let { o -> if (o == 0) 2 else o - 1 } }

    /** How many need the person: missing while something that is on needs them. Pure. */
    fun attention(rows: List<PermissionStatus>): Int = rows.count { it.state == PermissionState.MISSING }

    /** Every row now; reads stores and Android, so off the main thread. */
    fun read(context: Context): List<PermissionStatus> {
        val f = runCatching { Features.read(context) }.getOrElse { Features() }
        return rows(context).map { p -> PermissionStatus(p, runCatching { granted(context, p) }.getOrDefault(false), runCatching { needed(p, f) }.getOrDefault(false)) }
    }

    private fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    /** Whether Android allows [p] now (true where this Android has no such permission). */
    fun granted(c: Context, p: AppPermission, sdk: Int = Build.VERSION.SDK_INT): Boolean = when (p) {
        AppPermission.BLUETOOTH -> sdk < Build.VERSION_CODES.S || (has(c, Manifest.permission.BLUETOOTH_CONNECT) && has(c, Manifest.permission.BLUETOOTH_SCAN))
        AppPermission.NOTIFICATIONS -> NotificationManagerCompat.from(c).areNotificationsEnabled()
        AppPermission.FULL_SCREEN -> sdk < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || c.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        AppPermission.EXACT_ALARM -> sdk < Build.VERSION_CODES.S || c.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        AppPermission.NOTIFICATION_ACCESS -> io.github.excusemi.pulsesquared.services.NotificationMonitorService.isNotificationGranted(c)
        AppPermission.ACTIVITY -> sdk < Build.VERSION_CODES.Q || has(c, Manifest.permission.ACTIVITY_RECOGNITION)
        AppPermission.LOCATION -> has(c, Manifest.permission.ACCESS_COARSE_LOCATION) || has(c, Manifest.permission.ACCESS_FINE_LOCATION)
        AppPermission.BACKGROUND_LOCATION -> sdk < Build.VERSION_CODES.Q || has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        AppPermission.BATTERY -> c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true
        // Allowed only while its sharing is on with every grant; off it is not needed, never shown as allowed.
        AppPermission.HEALTH_CONNECT -> healthConnect(c) == true
        AppPermission.SMS -> has(c, Manifest.permission.SEND_SMS)
        AppPermission.CALLS -> calls(sdk).all { has(c, it) }
        AppPermission.CALENDAR -> has(c, Manifest.permission.READ_CALENDAR)
        AppPermission.TASKER -> has(c, TASKER_RUN)
        AppPermission.CAMERA -> io.github.excusemi.pulsesquared.photo.ButtonCamera.granted(c)
        AppPermission.INSTALL_APPS -> sdk < Build.VERSION_CODES.O || c.packageManager.canRequestPackageInstalls()
    }

    /** What a call needs: before Android 9 the number comes with the phone state, without the call log. */
    fun calls(sdk: Int = Build.VERSION.SDK_INT): List<String> =
        AppPermission.CALLS.manifest.filter { sdk >= Build.VERSION_CODES.P || it != Manifest.permission.READ_CALL_LOG }

    /** Health Connect's own grants: false when its sharing is on and a grant is missing; null when not on or not there. */
    private fun healthConnect(c: Context): Boolean? = runCatching {
        val hub = c.appEntry().pluginHub()
        when (io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.read(hub)) {
            is io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State.NoPermission -> false
            is io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State.On -> true
            else -> null
        }
    }.getOrNull()

    /** What is on that needs a permission; read once per refresh. */
    data class Features(
        /** Some wake-up alarm is on. */
        val wakeAlarm: Boolean = false,
        /** Some wake-up alarm that is on rings the phone ("Watch, then phone"). */
        val phoneAlarm: Boolean = false,
        /** The phone alarm's proof is steps. */
        val stepProof: Boolean = false,
        /** Phone events Driving or Sleep are on. */
        val activityEvents: Boolean = false,
        /** Phone events At home and areas are on. */
        val places: Boolean = false,
        /** Phone notifications go to the watch shown. */
        val phoneNotifications: Boolean = false,
        val healthConnect: Boolean = false,
        /** A routine or the watch button sends an SMS. */
        val sms: Boolean = false,
        /** The watch button takes a photo. */
        val photo: Boolean = false,
        /** A routine saves a waypoint, or sends a message that says where the phone is. */
        val position: Boolean = false,
        /** What the plugins that are on still miss (the phone calendars, Tasker). */
        val plugins: Set<String> = emptySet(),
        val sdk: Int = Build.VERSION.SDK_INT,
    ) {
        companion object {
            fun read(c: Context): Features {
                val alarms = runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.alarms(c).filter { it.on } }.getOrDefault(emptyList())
                val phone = alarms.any { it.level == io.github.excusemi.pulsesquared.wakeup.WakeLevel.WATCH_THEN_PHONE }
                val proof = runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpStore(c).load().proof == io.github.excusemi.pulsesquared.wakeup.ProofKind.STEPS }.getOrDefault(false)
                val src = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.settings(c) }.getOrNull()
                fun on(s: io.github.excusemi.pulsesquared.phoneevents.PhoneSource) = runCatching { src?.state(s)?.on == true }.getOrDefault(false)
                val watch = runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(c) }.getOrDefault("")
                val steps = runCatching { Steps.of(c, watch) }.getOrDefault(Steps())
                return Features(
                    wakeAlarm = alarms.isNotEmpty(), phoneAlarm = phone, stepProof = phone && proof,
                    activityEvents = on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DRIVING) || on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP),
                    places = on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME),
                    phoneNotifications = watch.isNotBlank() && runCatching { io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.forwarding(io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c).all.value, watch).isNotEmpty() }.getOrDefault(false),
                    healthConnect = healthConnect(c) != null,
                    sms = steps.sms, photo = steps.photo, position = steps.position, plugins = pluginsMissing(c),
                )
            }
        }
    }

    /** The Android permissions the plugins that are on miss, by name. */
    private fun pluginsMissing(c: Context): Set<String> = runCatching {
        val hub = c.appEntry().pluginHub()
        hub.runtime.ids().filter { hub.isOn(it) }.flatMap { id -> hub.missingPermissions(id).map { it.name } }.toSet()
    }.getOrDefault(emptySet())

    /** Whether step [s] uses the phone's position: a waypoint, or a message with the location, {near} or {distance} in it. */
    fun usesPosition(s: io.github.excusemi.pulsesquared.routine.model.StepCall): Boolean = when (s.call.key) {
        io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.WAYPOINT -> true
        io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.SEND ->
            io.github.excusemi.pulsesquared.routine.model.Params.switch(s.call.arg(io.github.excusemi.pulsesquared.messages.MessageStep.LOCATION)) ||
                s.call.args.values.any { a -> a.texts.any { t -> io.github.excusemi.pulsesquared.routine.engine.RoutineText.APP_VALUES.any { "{$it}" in t } } }
        else -> false
    }

    /** The steps that need a permission: an SMS, a photo or the position in a routine that is on. */
    private data class Steps(val sms: Boolean = false, val photo: Boolean = false, val position: Boolean = false) {
        companion object {
            fun of(c: Context, @Suppress("UNUSED_PARAMETER") watch: String): Steps {
                val steps = io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c).all.value.filter { it.on }.flatMap { it.steps }
                val sms = steps.any { s -> s.call.args.values.any { a -> a.texts.any { it.substringBefore(':') == io.github.excusemi.pulsesquared.messages.ChannelKind.SMS.id } } }
                return Steps(sms, steps.any { it.call.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.PHOTO }, steps.any(::usesPosition))
            }
        }
    }

    /** Whether something that is on needs [p]. Pure. */
    fun needed(p: AppPermission, f: Features): Boolean = when (p) {
        // The watch link and the app's own notifications (the link, the alarms) are always needed.
        AppPermission.BLUETOOTH, AppPermission.NOTIFICATIONS -> true
        AppPermission.FULL_SCREEN -> f.phoneAlarm
        AppPermission.EXACT_ALARM -> f.wakeAlarm
        AppPermission.NOTIFICATION_ACCESS -> f.phoneNotifications
        AppPermission.ACTIVITY -> f.stepProof || f.activityEvents
        // Before Android 12 a Bluetooth search needs location.
        AppPermission.LOCATION -> f.sdk < Build.VERSION_CODES.S || f.places || f.position
        AppPermission.BACKGROUND_LOCATION -> f.places || f.position
        AppPermission.BATTERY -> false
        AppPermission.HEALTH_CONNECT -> f.healthConnect
        AppPermission.SMS -> f.sms
        AppPermission.CALLS -> false
        AppPermission.CAMERA -> f.photo
        AppPermission.CALENDAR -> Manifest.permission.READ_CALENDAR in f.plugins
        AppPermission.TASKER -> TASKER_RUN in f.plugins
        AppPermission.INSTALL_APPS -> false
    }

    /**
     * Asks for [p] at once: Android's dialog through [ask] for a runtime one (location first when the background one
     * is asked without it), else its own settings page. Logs which.
     */
    fun request(context: Context, p: AppPermission, ask: (Array<String>) -> Unit) {
        val sdk = Build.VERSION.SDK_INT
        val runtime = runtimeAsk(context, p, sdk)
        if (runtime != null) {
            AppLog.log(LogSource.App, "Permissions: asked ${p.name} (${runtime.joinToString { it.substringAfterLast('.') }})")
            ask(runtime)
            return
        }
        if (p == AppPermission.HEALTH_CONNECT) {
            AppLog.log(LogSource.App, "Permissions: asked Health Connect's own grants")
            runCatching { context.appEntry().pluginHub().requestPermissions(io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.ID) }
            return
        }
        val intent = settingsIntent(context, p, sdk)
        AppLog.log(LogSource.App, "Permissions: opened ${intent.action} for ${p.name}")
        open(context, intent)
    }

    /** The runtime permissions to ask for [p] now; null: [p] is granted on a settings page instead. */
    fun runtimeAsk(context: Context, p: AppPermission, sdk: Int = Build.VERSION.SDK_INT): Array<String>? = when (p) {
        AppPermission.BLUETOOTH -> if (sdk >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN) else null
        AppPermission.NOTIFICATIONS -> if (sdk >= Build.VERSION_CODES.TIRAMISU && !has(context, Manifest.permission.POST_NOTIFICATIONS)) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else null
        AppPermission.ACTIVITY -> if (sdk >= Build.VERSION_CODES.Q) arrayOf(Manifest.permission.ACTIVITY_RECOGNITION) else null
        AppPermission.LOCATION -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        // Android asks "all the time" only once precise location is allowed.
        AppPermission.BACKGROUND_LOCATION -> when {
            sdk < Build.VERSION_CODES.Q -> null
            !has(context, Manifest.permission.ACCESS_FINE_LOCATION) -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            else -> arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        AppPermission.SMS -> arrayOf(Manifest.permission.SEND_SMS)
        AppPermission.CALLS -> calls().let { all -> all.filterNot { has(context, it) }.ifEmpty { all } }.toTypedArray()
        AppPermission.CALENDAR -> arrayOf(Manifest.permission.READ_CALENDAR)
        AppPermission.TASKER -> arrayOf(TASKER_RUN)
        AppPermission.CAMERA -> io.github.excusemi.pulsesquared.photo.ButtonCamera.permissions()
        else -> null
    }

    /** The exact system page where [p] is allowed; the app's info page where Android has none. */
    fun settingsIntent(context: Context, p: AppPermission, sdk: Int = Build.VERSION.SDK_INT): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        return when (p) {
            AppPermission.FULL_SCREEN -> if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg) else null
            AppPermission.EXACT_ALARM -> if (sdk >= Build.VERSION_CODES.S) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else null
            AppPermission.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            AppPermission.NOTIFICATION_ACCESS -> if (sdk >= Build.VERSION_CODES.R) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, io.github.excusemi.pulsesquared.services.NotificationMonitorService.component(context).flattenToString())
                else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            AppPermission.BATTERY -> io.github.excusemi.pulsesquared.runlocation.GpsPower.keepRunningIntent(context)
            AppPermission.INSTALL_APPS -> if (sdk >= Build.VERSION_CODES.O) Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg) else null
            else -> null
        } ?: appInfo(context)
    }

    fun appInfo(context: Context): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    /** Opens [intent], the app's info page when it does not open. */
    fun open(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            AppLog.log(LogSource.App, "Permissions: ${intent.action} did not open, app info instead")
            runCatching { context.startActivity(appInfo(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
