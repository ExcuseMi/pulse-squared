package io.github.excusemi.pulsesquared.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import timber.log.Timber
import java.io.File

/**
 * Installs a verified download through an install session after the tap on Install update, with no second confirm by
 * Android (Android 12 and later; it only ever starts from that tap, [Updater.install]): the app asks
 * for no user action and holds UPDATE_PACKAGES_WITHOUT_USER_ACTION, and it updates itself, which Android allows
 * without a tap when its target SDK is recent enough. When Android still asks (STATUS_PENDING_USER_ACTION), its
 * confirm screen opens at once from the app, else from a notification. Any failure leaves the one-tap install
 * (the system installer) for this version and is one App log line.
 */
object SelfInstaller {
    const val ACTION_STATUS = "io.github.excusemi.pulsesquared.UPDATE_INSTALL_STATUS"
    const val EXTRA_VERSION = "version"
    const val EXTRA_CODE = "version_code"
    /** The build the person chose in place of the update ([Updater.installChosen]). */
    const val EXTRA_CHOSEN = "chosen"
    private const val CHANNEL = "update_confirm"
    private const val NOTIFICATION_ID = 7302

    /** The confirm screen Android asked for, while this process lives (the Install row opens it too). */
    @Volatile var confirm: Intent? = null
        private set

    /** The versionCode the [confirm] (and its notification) installs; null: unknown. */
    @Volatile private var confirmCode: Int? = null

    /** Whether the [confirm] is of a chosen build ([EXTRA_CHOSEN]). */
    @Volatile private var confirmChosen = false

    /**
     * Drops a confirm Android asks for a build older than [newestCode] (the newest verified waiting build): its session
     * is abandoned and its notification cancelled, so neither a tap on Install update nor the notification installs it.
     * True when one was dropped. Only a confirm of the same kind ([chosen]): a check never drops the build the person chose.
     */
    fun dropStaleConfirm(context: Context, newestCode: Int, chosen: Boolean = false): Boolean {
        val app = context.applicationContext
        if (asksForChosen(app) != chosen) return false
        val code = (if (confirm != null) confirmCode else null) ?: notifiedCode(app) ?: return false
        if (!staleConfirm(code, newestCode)) return false
        drop(app)
        AppLog.log(LogSource.App, "Update: the confirm for build $code was dropped, the newer build $newestCode waits")
        return true
    }

    /**
     * Drops a confirm of the other kind before an install of [chosen] kind: one install at a time, the one the person
     * tapped last. True when one was dropped.
     */
    fun dropOtherConfirm(context: Context, chosen: Boolean): Boolean {
        val app = context.applicationContext
        if (asksForChosen(app) != !chosen) return false
        drop(app)
        AppLog.log(LogSource.App, "Update: the confirm of another build was dropped, the person chose this one")
        return true
    }

    /** Whether Android asks to confirm a chosen build (true), an update (false), or nothing (null). */
    fun asksForChosen(context: Context): Boolean? =
        if (confirm != null) confirmChosen else notified(context.applicationContext)?.getBoolean(EXTRA_CHOSEN, false)

    private fun drop(app: Context) {
        val installer = app.packageManager.packageInstaller
        abandonAll(installer)
        cancelNotification(app)
        confirm = null
        confirmCode = null
        InstallGate.release()
    }

    /** Which session's status counts ([InstallSessions]). */
    private val sessions = InstallSessions()

    /** Gives up every session left; the statuses Android still sends for them change nothing. */
    private fun abandonAll(installer: PackageInstaller) {
        runCatching {
            installer.mySessions.forEach { s ->
                sessions.abandoned(s.sessionId)
                runCatching { installer.abandonSession(s.sessionId) }
            }
        }
    }

    /** Pure: a confirm for [confirmCode] is stale when a newer build ([newestCode]) waits. */
    fun staleConfirm(confirmCode: Int, newestCode: Int): Boolean = confirmCode < newestCode

    /** The versionCode of the confirm notification shown now (after a process restart too); null: none. */
    private fun notifiedCode(context: Context): Int? = notified(context)?.getInt(EXTRA_CODE, -1)?.takeIf { it > 0 }

    private fun notified(context: Context): android.os.Bundle? = runCatching {
        context.getSystemService(NotificationManager::class.java)?.activeNotifications?.firstOrNull { it.id == NOTIFICATION_ID }?.notification?.extras
    }.getOrNull()

    /** Whether a session install can start for [version]: false (and one App log line) when Android does not allow it. */
    fun canStart(context: Context, version: String): Boolean {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            AppLog.log(LogSource.App, "Update $version: Android ${Build.VERSION.SDK_INT} cannot install without a tap")
            return false
        }
        if (!app.packageManager.canRequestPackageInstalls()) {
            AppLog.log(LogSource.App, "Update $version: installing apps is not allowed for Pulse Squared (Android settings, Install unknown apps)")
            return false
        }
        return true
    }

    /**
     * Starts the session for [file] ([version]) after the person tapped Install update; the caller checked [canStart]
     * first. False when no session could start (the caller falls back to the system installer). [chosen]: a build the
     * person chose in place of the update.
     */
    @Synchronized
    fun install(context: Context, file: File, version: String, code: Int, chosen: Boolean = false): Boolean {
        val app = context.applicationContext
        return runCatching {
            // Opened first: a check that drops this download later cannot take the file away mid-copy.
            file.inputStream().use { copyInto(app, it, it.channel.size(), version, code, chosen) }
            true
        }.getOrElse {
            Timber.w(it, "Update session failed")
            AppLog.log(LogSource.App, "Update $version: the install could not start (${it.javaClass.simpleName})")
            false
        }
    }

    private fun copyInto(app: Context, input: java.io.InputStream, size: Long, version: String, code: Int, chosen: Boolean) {
        val installer = app.packageManager.packageInstaller
        // A session left by an earlier try (a confirm never given, a killed process) would hold a second copy.
        abandonAll(installer)
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        }
        val id = installer.createSession(params)
        sessions.started(id)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, size).use { out ->
                input.copyTo(out, 64 * 1024)
                session.fsync(out)
            }
            val status = Intent(app, InstallStatusReceiver::class.java).setAction(ACTION_STATUS)
                .putExtra(EXTRA_VERSION, version).putExtra(EXTRA_CODE, code).putExtra(EXTRA_CHOSEN, chosen)
            // Mutable: Android adds the status to it. Explicit, so nothing else can receive it.
            val pending = PendingIntent.getBroadcast(app, id, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
        AppLog.log(LogSource.App, "Update $version: installing (${if (chosen) "chosen in Settings > About" else "Install update"})")
    }

    /** The status of a session ([InstallStatusReceiver]). */
    fun onStatus(context: Context, intent: Intent) {
        val app = context.applicationContext
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        if (!sessions.counts(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1))) {
            AppLog.log(LogSource.App, "Update $version: status $status of a dropped install session, ignored")
            return
        }
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val chosen = intent.getBooleanExtra(EXTRA_CHOSEN, false)
        val code = intent.getIntExtra(EXTRA_CODE, -1)
        AppLog.log(LogSource.App, if (chosen) InstallStatus.line(status, version, message, InstallStatus.CHOOSE_AGAIN) else InstallStatus.line(status, version, message))
        when (InstallStatus.next(status, message)) {
            InstallStatus.Next.DONE -> {
                InstallGate.release()
                cancelNotification(app)
            }
            // The pending install goes on and answers for itself: no failure shown, no installer opened.
            InstallStatus.Next.DUPLICATE -> Unit
            InstallStatus.Next.ASK -> {
                @Suppress("DEPRECATION")
                val ask = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: run {
                    InstallGate.release()
                    return if (chosen) Updater.chosenNotInstalled(app, version, code, ask = true) else Updater.installFallback(app)
                }
                confirm = ask
                confirmCode = code.takeIf { it > 0 }
                confirmChosen = chosen
                InstallGate.say(null)
                Updater.setInstallStatus(app, app.getString(R.string.update_confirm_status, version))
                // From the app on the screen it opens at once; Android refuses that from the background: a notification.
                val opened = runCatching { app.startActivity(Intent(ask).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                if (!opened) notifyConfirm(app, ask, version, confirmCode, chosen)
            }
            InstallStatus.Next.VERIFYING -> {
                InstallGate.release()
                cancelNotification(app)
                confirm = null
                confirmCode = null
                if (chosen) Updater.chosenVerifying(app, version) else Updater.verifying(app, version)
            }
            InstallStatus.Next.ONE_TAP -> {
                InstallGate.release()
                cancelNotification(app)
                confirm = null
                confirmCode = null
                // A chosen build the person said no to is not asked for again.
                if (chosen) Updater.chosenNotInstalled(app, version, code, ask = status != PackageInstaller.STATUS_FAILURE_ABORTED) else Updater.installFallback(app)
            }
        }
    }

    /** Opens the confirm screen Android asked for ([chosen]: of a chosen build, else of an update); false when there is none in this process. */
    fun openConfirm(context: Context, chosen: Boolean = false): Boolean {
        val ask = confirm?.takeIf { confirmChosen == chosen } ?: return false
        return runCatching { context.startActivity(Intent(ask).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    private fun notifyConfirm(context: Context, ask: Intent, version: String, code: Int?, chosen: Boolean) {
        runCatching {
            val m = context.getSystemService(NotificationManager::class.java) ?: return
            m.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.misc_updates), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(context, NOTIFICATION_ID, Intent(ask).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
                .setContentTitle(context.getString(R.string.update_confirm_title, version))
                .setContentText(context.getString(R.string.update_confirm_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .apply { if (code != null) addExtras(android.os.Bundle().apply { putInt(EXTRA_CODE, code); putBoolean(EXTRA_CHOSEN, chosen) }) }
                .build()
            m.notify(NOTIFICATION_ID, n)
        }.onFailure { Timber.w(it, "Update confirm notification failed") }
    }

    fun cancelNotification(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
    }
}

/**
 * The install session whose status counts. Abandoning an old one makes Android answer "aborted" for it, which opened the
 * system installer without a tap, or ended the hold of a newer install. In memory: after a process restart nothing is
 * known of the sessions before it, and a status that comes then is a genuine install's. Pure.
 */
class InstallSessions {
    private var current: Int? = null
    private val dropped = mutableSetOf<Int>()

    @Synchronized fun started(id: Int) { current = id; dropped -= id }

    @Synchronized fun abandoned(id: Int) { dropped += id }

    /** Whether the status of session [id] (-1: Android did not say) is the current install's. */
    @Synchronized fun counts(id: Int): Boolean = id == -1 || (id !in dropped && (current == null || id == current))
}

/** Android's answer to an install session ([SelfInstaller]). Not exported: only the app's own PendingIntent reaches it. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SelfInstaller.ACTION_STATUS) return
        runCatching { SelfInstaller.onStatus(context, intent) }.onFailure { Timber.w(it, "Update status not handled") }
    }
}
