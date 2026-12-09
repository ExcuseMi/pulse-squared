package io.github.excusemi.pulsesquared.update

import android.content.pm.PackageInstaller

/** What an install session's status means for the app. Pure. */
object InstallStatus {
    enum class Next {
        /** Installed: the process is replaced (the new version says "Updated to" itself). */
        DONE,
        /** Android asks the person once: the system's confirm screen is shown (a notification, or at once from the app). */
        ASK,
        /** Not installed: this version waits for the one-tap install (Settings > About, Install update). */
        ONE_TAP,
    }

    fun next(status: Int): Next = when (status) {
        PackageInstaller.STATUS_SUCCESS -> Next.DONE
        PackageInstaller.STATUS_PENDING_USER_ACTION -> Next.ASK
        else -> Next.ONE_TAP
    }

    /** The App log line. [message] is Android's own short status text. */
    fun line(status: Int, version: String, message: String?): String {
        val what = when (status) {
            PackageInstaller.STATUS_SUCCESS -> return "Update $version installed"
            PackageInstaller.STATUS_PENDING_USER_ACTION -> return "Update $version: Android asks to confirm the install once"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "the install was cancelled"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android or a security setting blocked it"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "it conflicts with the installed app (another signing key?)"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "it is not compatible with this phone"
            PackageInstaller.STATUS_FAILURE_INVALID -> "the file is not a valid app"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "not enough storage"
            STATUS_FAILURE_TIMEOUT -> "it took too long"
            else -> "it failed (status $status)"
        }
        val detail = message?.trim()?.take(120)?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
        return "Update $version not installed: $what$detail; Install update in Settings > About installs it with one tap"
    }

    /** [PackageInstaller.STATUS_FAILURE_TIMEOUT], from Android 14. */
    const val STATUS_FAILURE_TIMEOUT = 8
}
