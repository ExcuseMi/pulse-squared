package io.github.excusemi.pulsesquared.notifications

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Process
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

/**
 * Android 13 and later grey out notification access for an app installed from a browser or file manager until
 * "Allow restricted settings" is chosen in its App info. Whether to show the steps before sending the person there.
 */
object RestrictedAccess {
    private const val OP = "android:access_restricted_settings"

    /** The system installers a browser or file manager hands an APK to; used when Android does not give the source. */
    private val FILE_INSTALLERS = setOf(
        "com.google.android.packageinstaller", "com.android.packageinstaller", "com.samsung.android.packageinstaller",
    )

    /**
     * Show the steps: Android 13 or later, access not granted, and installed from a file (by [source], else by
     * [installer]), unless the restricted settings op says they are allowed (Android 13 and 14 only: later versions
     * keep the block elsewhere). The op refusing means restricted whatever the source. Store and session installs
     * (Play, Obtainium) are never restricted. Pure.
     */
    fun showSteps(sdk: Int, granted: Boolean, source: Int?, installer: String?, opMode: Int?): Boolean {
        if (sdk < Build.VERSION_CODES.TIRAMISU || granted) return false
        if (opMode == AppOpsManager.MODE_ERRORED) return true
        val fromFile = when (source) {
            PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE, PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE -> true
            null -> installer in FILE_INSTALLERS
            else -> false
        }
        return fromFile && !(opMode == AppOpsManager.MODE_ALLOWED && sdk < 35)
    }

    /** [showSteps] for this app now. */
    fun showSteps(context: Context): Boolean {
        val sdk = Build.VERSION.SDK_INT
        if (sdk < Build.VERSION_CODES.TIRAMISU) return false
        val granted = NotificationAccess.granted(context)
        if (granted) return false
        val info = runCatching { context.packageManager.getInstallSourceInfo(context.packageName) }.getOrNull()
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = runCatching { ops?.unsafeCheckOpNoThrow(OP, Process.myUid(), context.packageName) }.getOrNull()
        return showSteps(sdk, false, info?.packageSource, info?.installingPackageName, mode)
    }

    @Volatile private var logged = false

    /** One App log line the first time the steps show in this run of the app. */
    fun logShown() {
        if (logged) return
        logged = true
        AppLog.log(LogSource.App, "Notification access: restricted settings steps shown (installed from a file, Android ${Build.VERSION.SDK_INT})")
    }
}
