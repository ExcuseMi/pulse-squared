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
        /**
         * Android's verification answered "failed" while the install may still go on (the process is then replaced a
         * few seconds later): nothing opens, the update row offers the one-tap install. When this process still runs
         * [VERIFY_WAIT_MS] later the install did not land and that is said then; else the next start says which it was.
         */
        VERIFYING,
        /**
         * Android refused this session because another install of the same app was already pending
         * (INSTALL_FAILED_DUPLICATE_PACKAGE): not a failure of the update, that other install goes on. Nothing opens.
         */
        DUPLICATE,
    }

    fun next(status: Int, message: String? = null): Next = when {
        status == PackageInstaller.STATUS_SUCCESS -> Next.DONE
        status == PackageInstaller.STATUS_PENDING_USER_ACTION -> Next.ASK
        duplicate(status, message) -> Next.DUPLICATE
        verifying(status, message) -> Next.VERIFYING
        else -> Next.ONE_TAP
    }

    /** A failure from Android's verification step, which does not always stop the install. */
    fun verifying(status: Int, message: String?): Boolean =
        status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION &&
            message?.contains(VERIFICATION_FAILURE) == true

    /** Another install of the same app was pending when this session was checked (Android reports it as a conflict). */
    fun duplicate(status: Int, message: String?): Boolean =
        status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION &&
            message != null && (DUPLICATE_PACKAGE in message || PENDING_INSTALL in message)

    /** The App log line. [message] is Android's own short status text; [again]: how the person tries once more. */
    fun line(status: Int, version: String, message: String?, again: String = AGAIN): String {
        if (duplicate(status, message)) return "Update $version: a second install of it was dropped, as another install of " +
            "the same update was already pending; that one goes on"
        if (verifying(status, message)) return "Update $version: Android's verification answered $VERIFICATION_FAILURE; " +
            "the install may still go on, the next start says whether $version is installed"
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
        return "Update $version not installed: $what$detail; $again"
    }

    /**
     * The line at the start after a [Next.VERIFYING] answer for the build [code] ([version]), the app now at
     * [runningCode]: whether that update landed.
     */
    fun outcome(code: Int, version: String, runningCode: Int): String =
        if (runningCode >= code) "Update $version installed (after Android's verification answered $VERIFICATION_FAILURE)"
        else "Update $version not installed: Android's verification refused it; Install update in Settings > About installs it with one tap"

    /**
     * How long after a [Next.VERIFYING] answer this process waits to be replaced by the install; still running then, the
     * update is not installed. Within the watch link hold (LinksBeforeInstall.HOLD_MS, 3 min), which it then ends.
     */
    const val VERIFY_WAIT_MS = 2 * 60_000L

    /**
     * Whether the wait after a [Next.VERIFYING] answer decides now: the install it waited for ([armed]) is still the
     * one kept ([kept]: not decided yet), no later answer started its own wait ([latest]), and no new install runs.
     */
    fun verifyDecisionDue(kept: String?, armed: String, latest: Boolean, installRuns: Boolean): Boolean =
        kept == armed && latest && !installRuns

    private const val AGAIN = "Install update in Settings > About installs it with one tap"
    /** [line]'s last part for a build the person chose ([Updater.installChosen]). */
    const val CHOOSE_AGAIN = "it can be chosen again in Settings > About"

    const val VERIFICATION_FAILURE = "INSTALL_FAILED_VERIFICATION_FAILURE"
    const val DUPLICATE_PACKAGE = "INSTALL_FAILED_DUPLICATE_PACKAGE"
    private const val PENDING_INSTALL = "in pending install"

    /** [PackageInstaller.STATUS_FAILURE_TIMEOUT], from Android 14. */
    const val STATUS_FAILURE_TIMEOUT = 8
}
