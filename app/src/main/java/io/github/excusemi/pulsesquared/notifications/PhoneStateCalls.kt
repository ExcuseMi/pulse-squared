package io.github.excusemi.pulsesquared.notifications

import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.ContactsContract.PhoneLookup
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.routine.live.LiveRoutines
import io.github.excusemi.pulsesquared.routine.live.PhoneForward
import io.github.excusemi.pulsesquared.routine.live.PhoneMirror
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.services.NotificationInfo
import io.github.excusemi.pulsesquared.services.NotificationMonitorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Phone calls from the phone's state, while READ_PHONE_STATE is allowed: a ringing call starts the routines on "Incoming
 * call", and comes off the watch when the ringing ends. Without the
 * permission the dialer's notification tells it ([NotificationMonitorService]). The caller goes to the routines only,
 * never to a log.
 */
object PhoneStateCalls {
    /** How long a call waits for the broadcast with its number, which follows the one without at once. */
    const val NUMBER_WAIT_MS = 500L

    /** How long the contacts may take to say a name. */
    private const val LOOKUP_MS = 1_000L

    /** A dialer's notification this long before the phone's state is of the same call. */
    private const val DIALER_EARLY_MS = 5_000L

    /** How long the phone's state may take to tell the call of the phone app's ringing notification. */
    const val STATE_WAIT_MS = 1_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracker = PhoneCallTracker()

    private val untold = UntoldCalls()

    /** The calls by the key they have on the watch: one that is over is never sent ([CallAlerts.isOver]). */
    private val alerts = CallAlerts()

    /** What the dialer's ringing notification says of the call: its caller and Android's Do Not Disturb verdict. */
    private class Dialer(val name: String, val letThrough: Boolean?, val at: Long)
    @Volatile private var dialerSays: Dialer? = null

    private fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    /** The phone's state tells the calls: Android allows it. */
    fun on(c: Context): Boolean = has(c, Manifest.permission.READ_PHONE_STATE)

    /** A second broadcast brings the number: from Android 9 on, with the call log permission. Before, the only one has it. */
    private fun numberFollows(c: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && has(c, Manifest.permission.READ_CALL_LOG)

    fun isOver(key: String): Boolean = alerts.isOver(key)

    /** The phone app: its calls count as this app's notifications. */
    fun dialer(c: Context): String? = runCatching { c.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The key of [call] on the watch, in the form of a status bar key (never kept, never sent again on a new link). */
    private fun key(call: PhoneCallTracker.Call) = "0|phone.state|${call.at}|call|0"

    /** The phone's state changed ([extra]: Android's EXTRA_STATE; [number]: only with the call log permission). */
    fun receive(c: Context, extra: String?, number: String?) {
        val state = PhoneState.of(extra) ?: return
        when (val step = tracker.on(state, number)) {
            is PhoneCallTracker.Step.Rings -> {
                alerts.posted(key(step.call), CallState.RINGING)
                untold.told()
                if (untold.handed) return AppLog.log(LogSource.App, "Phone call ringing (phone state, late): its notification told it already")
                if (step.call.number != null || !numberFollows(c)) forward(c, step.call)
                // Not in the receiver's time: Android gives the broadcast with the number only after this one is done.
                else scope.launch { delay(NUMBER_WAIT_MS); forward(c, step.call) }
            }
            is PhoneCallTracker.Step.Number -> forward(c, step.call)
            is PhoneCallTracker.Step.Over -> over(c, step.call, step.how)
            PhoneCallTracker.Step.None -> Unit
        }
    }

    /**
     * A notification of [pkg] in [state]: true when it is the phone app's own of a call the phone's state tells already, so
     * it is not sent too. A ringing one gives the name it shows, and says the call is the phone's own.
     */
    fun tells(c: Context, pkg: String, state: CallState, category: String?, name: () -> String, letThrough: () -> Boolean?): Boolean {
        if (!on(c) || pkg != dialer(c)) return false
        val call = tracker.ringing
        if (!PhoneCallRules.isTheCall(state, category, ringing = call?.taken == true, inCall = tracker.inCall)) return false
        if (state == CallState.RINGING) {
            dialerSays = Dialer(name(), letThrough(), System.currentTimeMillis())
            if (call != null && tracker.open(call)) forwardIfUnsure(c, call)
        }
        return true
    }

    /** The phone app's ringing notification [key], which [tells] kept: [send] runs after [STATE_WAIT_MS] when the phone's state says nothing of a call. */
    fun orElse(key: String, send: () -> Unit) {
        if (untold.posted(key, tracker.ringing != null)) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (untold.due(key)) {
                AppLog.log(LogSource.App, "The phone state told no ringing call within ${STATE_WAIT_MS / 1000.0} s: taken from the phone app's notification")
                send()
            }
        }, STATE_WAIT_MS)
    }

    /** The notification [key] is gone or no longer rings (null: the notifications are not followed any more). */
    fun noLonger(key: String?) = if (key == null) untold.clear() else untold.over(key)

    /** The dialer's word for a call the phone's state could not name the phone's own; one that waits for its number goes on waiting. */
    private fun forwardIfUnsure(c: Context, call: PhoneCallTracker.Call) {
        if (System.currentTimeMillis() - call.at >= NUMBER_WAIT_MS || !numberFollows(c)) forward(c, call)
    }

    /** In the routines' line, so its end always comes after it. */
    private fun forward(c: Context, call: PhoneCallTracker.Call) = LiveRoutines.submit(c, "phone call") { send(c, call) }

    private suspend fun send(c: Context, call: PhoneCallTracker.Call) {
        if (!tracker.open(call) || untold.handed) return
        val pkg = dialer(c) ?: return
        // Nobody is looked up for a call no routine asks for.
        if (RoutineStore.of(c).all.value.none { it.on && PhoneRoutines.startsOnCalls(it) }) return
        val said = dialerSays?.takeIf { it.at >= call.at - DIALER_EARLY_MS }
        if (!PhoneCallRules.isPhoneCall(call.number, call.afterIdle, managed(c), simRings(c), said != null)) {
            AppLog.log(LogSource.App, "A ringing call that is not the phone's own (a chat app's): left to its notification")
            return
        }
        if (!tracker.take(call)) return
        val app = NotificationMonitorService.appName(c, pkg)
        val contact = call.number?.let { contact(c, it) }
        val name = PhoneCallRules.caller(contact?.name, said?.name, call.number)
        AppLog.log(LogSource.App, PhoneCallRules.ringLine(contact?.name != null, name != null && name != call.number, call.number != null, missing(c)))
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val key = key(call)
        val n = NotificationMonitorService.createAppNotification(NotificationInfo(pkg, app, name ?: res.getString(R.string.call_unknown),
            res.getString(R.string.testnotif_type_call_urgent), "", PhoneNotificationType.RINGING, call.at)).copy(key = key)
        // Words are looked for in the name and the number.
        val who = Who(sender = name, text = listOfNotNull(name, call.number).distinct().joinToString("\n"))
        PhoneForward.post(c, key, n, who, DndWay.phone(call = true, said?.letThrough ?: letThrough(c, contact?.uri, call.number)), call.at)
        if (PhoneForward.fire(key, pkg, app, n, who, call.at, call = true) == null) AppLog.log(LogSource.App, "Phone call: no routine on an incoming call took it, not sent")
        // It ended meanwhile: nothing of it stays.
        if (isOver(key)) PhoneMirror.removed(key)
    }

    private fun over(c: Context, call: PhoneCallTracker.Call, how: String) {
        dialerSays = null
        val key = key(call)
        alerts.removed(key)
        if (!call.taken) return
        AppLog.log(LogSource.App, "Phone call $how (phone state): " + when {
            PhoneMirror.reached(key) -> "off the watch"
            PhoneMirror.wayOf(key) == PhoneMirror.Way.SENT -> "its message was still waiting to be sent"
            else -> "it was not on the watch"
        })
        PhoneForward.gone(c, key, call = true)
    }

    /** What is not allowed of the call permissions, by Android's names. */
    fun missing(c: Context): List<String> = io.github.excusemi.pulsesquared.permissions.AppPermissions.calls().filterNot { has(c, it) }.map { it.substringAfterLast('.') }

    /** A call of the phone's own is there (not a chat app's); null: not known. */
    @Suppress("MissingPermission") // Asked only while [on].
    private fun managed(c: Context): Boolean? = runCatching { c.getSystemService(TelecomManager::class.java)?.isInManagedCall }.getOrNull()

    /** A SIM of this phone rings; null before Android 12, or not known. */
    @Suppress("MissingPermission")
    private fun simRings(c: Context): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val phone = c.getSystemService(TelephonyManager::class.java)
            c.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty()
                .any { phone.createForSubscriptionId(it.subscriptionId).callStateForSubscription == TelephonyManager.CALL_STATE_RINGING }
        }.getOrNull()
    }

    /**
     * The title of a ringing call's notification: a contact's name for one that is only a number (an older dialer, or no
     * phone state permission). [title] as it is without the contacts permission, a routine on it, or a contact.
     */
    suspend fun named(c: Context, pkg: String, title: String): String {
        if (!CallerName.isNumber(title) || !has(c, Manifest.permission.READ_CONTACTS)) return title
        val own = pkg == dialer(c)
        if (RoutineStore.of(c).all.value.none { it.on && if (own) PhoneRoutines.startsOnCalls(it) else PhoneRoutines.startsOn(it, pkg) }) return title
        return contact(c, Names.display(title))?.name?.takeIf { it.isNotBlank() } ?: title
    }

    /** A person in the contacts, as Android's Do Not Disturb names them too. */
    private class Contact(val name: String?, val uri: Uri?)

    /** Who has [number] in the contacts; null without the permission, without one, or when the contacts take too long. */
    private suspend fun contact(c: Context, number: String): Contact? {
        if (!has(c, Manifest.permission.READ_CONTACTS)) return null
        val stop = CancellationSignal()
        val late = scope.launch { delay(LOOKUP_MS); stop.cancel() }
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                c.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                    arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.CONTACT_ID, PhoneLookup.LOOKUP_KEY), null, null, null, stop)?.use { q ->
                    if (q.moveToFirst()) Contact(q.getString(0), runCatching { android.provider.ContactsContract.Contacts.getLookupUri(q.getLong(1), q.getString(2)) }.getOrNull()) else null
                }
            }.onFailure { AppLog.log(LogSource.App, "Phone call: the contacts could not be read (${it.javaClass.simpleName})") }.getOrNull()
        }.also { late.cancel() }
    }

    /** Whether Android's Do Not Disturb lets this caller ring (Android 13); null: not known. */
    private fun letThrough(c: Context, contact: Uri?, number: String?): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching { c.getSystemService(NotificationManager::class.java).matchesCallFilter(contact ?: Uri.fromParts("tel", number.orEmpty(), null)) }.getOrNull()
    }
}

/**
 * Android's PHONE_STATE broadcast, which starts the app when it is not running. No goAsync: the state after this one (the
 * call answered) would wait for it, and the watch link and the notification listener keep the app alive.
 */
class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        @Suppress("DEPRECATION") val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        runCatching { PhoneStateCalls.receive(context.applicationContext, intent.getStringExtra(TelephonyManager.EXTRA_STATE), number) }
            .onFailure { AppLog.log(LogSource.App, "Phone state not followed (${it.javaClass.simpleName})") }
    }
}
