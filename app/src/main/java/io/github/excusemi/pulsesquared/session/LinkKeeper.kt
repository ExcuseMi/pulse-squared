package io.github.excusemi.pulsesquared.session

import android.app.ActivityManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.services.ConnectionNotification
import io.github.excusemi.pulsesquared.services.LinkForegroundService
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents

/**
 * Keeps the watch link held the way [LinkHolders] decides, and logs every link up and drop with what held it, so a
 * night with the connection notification on can be compared with one with it off.
 * - The companion device service (bound while the watch is present) calls [onCompanionPresent] and [onSettingChanged].
 * - A watch without companion presence gets the fallback [LinkForegroundService] when it connects.
 */
object LinkKeeper {
    @Volatile var companionBound = false

    /** Addresses (upper case) the last presence event reported nearby. */
    private val present = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Addresses the last presence event reported gone. */
    private val gone = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val connectedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Watches the fallback service was started for that the companion service has not reported present since. */
    private val fallbackFor = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile var clock: () -> Long = System::currentTimeMillis

    private var subscription: AutoCloseable? = null

    /** When this process started holding links ([install]); drops right after it do not count ([LinkDropCause]). */
    @Volatile private var processStartMs = 0L
    /** The last let-go of a watch not named (one watch at a time: the connected one); it counts for every watch. */
    @Volatile internal var intendedAtMs = 0L
        private set

    /** Each watch's last let-go (address upper case): another watch's let-go never marks its drop as intended. */
    private val intendedOf = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The person or the app lets the watch [address] go now (Disconnect, another watch, inactivity, the end of a sync
     * visit): its drop does not count. Null: the connected watch, one watch at a time.
     */
    fun intendedDisconnect(address: String? = null) {
        if (address.isNullOrBlank()) intendedAtMs = clock() else intendedOf[address.uppercase()] = clock()
    }

    /** When [address] was last let go (its own, or a let-go of no named watch); 0 never. */
    fun intendedAt(address: String?): Long =
        maxOf(intendedAtMs, address?.let { intendedOf[it.uppercase()] } ?: 0L)

    /**
     * A disconnect of [address] the person or the app asked for just now ([LinkDropCause.INTENDED_MS]): the drop is
     * not redialled. Null [address]: any let-go of no named watch.
     */
    fun intendedRecently(address: String? = null): Boolean =
        intendedAt(address).let { it != 0L && clock() - it in 0 until LinkDropCause.INTENDED_MS }

    fun install(context: Context) {
        if (subscription != null) return
        processStartMs = clock()
        val app = context.applicationContext
        subscription = ProgressEvents.subscribe(arrayOf(
            EventAction("DeviceAppeared") { (ProgressEvents.getPayload("DeviceAppeared") as? String)?.let { present += it.uppercase(); gone -= it.uppercase() } },
            EventAction("DeviceDisappeared") { (ProgressEvents.getPayload("DeviceDisappeared") as? String)?.let { present -= it.uppercase(); gone += it.uppercase() } },
            EventAction("ConnectionSetupComplete") {
                (ProgressEvents.getPayload("ConnectionSetupComplete") as? BluetoothDevice)?.address?.let { onConnected(app, it) }
            },
            EventAction("Disconnect") {
                (ProgressEvents.getPayload("Disconnect") as? BluetoothDevice)?.address?.let { onDropped(app, it) }
            },
            // The kind of connection is known once the watch is initialized: one by itself ends the wait after a pairing.
            EventAction("WatchInitializationCompleted") {
                ProgressEvents.getAddress("WatchInitializationCompleted")?.let { a ->
                    val automatic = runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.of(a)?.automaticConnect }.getOrNull() == true
                    io.github.excusemi.pulsesquared.services.ConnectFromWatchNotice.linkUp(app, a, automatic)
                }
            },
        ))
    }

    private fun nameOf(context: Context, address: String) =
        runCatching { LocalDataStorage.getDeviceName(context, address) }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * The bound companion service reports [address] present: a foreground service only when the setting asks for it;
     * true when started. Else the companion service takes over from a fallback started before presence was known.
     */
    fun onCompanionPresent(service: Service, address: String): Boolean {
        ConnectionNotificationSetting.ensureLoaded(service)
        fallbackFor -= address.uppercase()
        val on = ConnectionNotificationSetting.on.value
        return when (LinkHolders.holder(on, CompanionPresence.Available)) {
            LinkHolder.FOREGROUND_SERVICE -> {
                val up = connectedAt.keys.firstOrNull()
                ConnectionNotification.startOn(service, ConnectionNotification.text(service, up?.let { nameOf(service, it) }, up != null))
            }
            LinkHolder.COMPANION_BINDING -> {
                AppLog.log(LogSource.App, "Watch present: the companion service holds the link, no foreground service (connection notification off)")
                endFallback()
                false
            }
        }
    }

    /**
     * Ends the fallback service when nothing needs it. It stays while a watch it was started for, up or kept, was not
     * reported present by the companion service since, and while any link is up that the bound companion service does
     * not hold by itself (not bound, or the connection notification is on).
     */
    private fun endFallback() {
        if (!LinkForegroundService.running || fallbackFor.any { connectedAt.containsKey(it) || KeepConnected.holds(it) }) return
        if (connectedAt.isNotEmpty() && (!companionBound || ConnectionNotificationSetting.on.value)) return
        AppLog.log(LogSource.App, "Link holder: the fallback foreground service ends, ${if (companionBound) "the companion service holds the link" else "no watch needs it"}")
        LinkForegroundService.stop()
    }

    /**
     * Android ended the companion service. It looks at presence only: a watch still linked (another one went away) is
     * held by the fallback service from here on, until the companion service reports it again.
     */
    fun onCompanionGone(context: Context) {
        companionBound = false
        val up = connectedAt.keys.toList().ifEmpty { return }
        fallbackFor += up
        if (LinkForegroundService.running) return
        LinkForegroundService.start(context, ConnectionNotification.text(context, nameOf(context, up.first()), connected = true))
        AppLog.log(LogSource.App, "Link holder: the companion service ended with a link up, the fallback foreground service ${if (LinkForegroundService.running) "takes over" else "was refused"}")
    }

    /** The watch [address] was removed: the fallback no longer waits for it. A link still up ends it with its drop. */
    fun onRemoved(address: String) {
        val a = address.uppercase()
        if (connectedAt.containsKey(a)) return
        fallbackFor -= a
        endFallback()
    }

    /** The setting changed while the companion service is bound: start or end its foreground state. */
    @Suppress("DEPRECATION")
    fun onSettingChanged(service: Service, on: Boolean) {
        if (LinkHolders.holder(on, CompanionPresence.Available) == LinkHolder.FOREGROUND_SERVICE) {
            val connected = connectedAt.keys.firstOrNull()
            ConnectionNotification.startOn(service, ConnectionNotification.text(service, connected?.let { nameOf(service, it) }, connected != null))
        } else {
            service.stopForeground(true)
            endFallback()
        }
    }

    /** What the last presence event said of [address]: true present, false gone; null before any event. */
    fun presentNow(address: String): Boolean? = address.uppercase().let { a -> if (a in present) true else if (a in gone) false else null }

    /** When [address]'s current link came up; null without one. */
    fun upSince(address: String): Long? = connectedAt[address.uppercase()]

    fun holderOf(address: String): LinkHolder =
        LinkHolders.holder(ConnectionNotificationSetting.on.value, LinkHolders.presenceOf(address))

    fun onConnected(context: Context, address: String) {
        val a = address.uppercase()
        val name = nameOf(context, a)
        connectedAt[a] = clock()
        ConnectionNotificationSetting.ensureLoaded(context)
        val presence = LinkHolders.presenceOf(a)
        if (presence is CompanionPresence.Unavailable) {
            fallbackFor += a
            LinkForegroundService.start(context, ConnectionNotification.text(context, name, connected = true))
        } else {
            ConnectionNotification.update(context, ConnectionNotification.text(context, name, connected = true))
        }
        AppLog.log(LogSource.App, "Link up: ${name ?: a}; ${describe(context, a)}")
        // Presence may have said "lost" after the link came back: the watch is not away.
        runCatching { io.github.excusemi.pulsesquared.pairing.PresenceDropLog.main.linkUp(a) }
        LinkOutages.up(context, clock(), io.github.excusemi.pulsesquared.watch.WatchIds.of(a))
        io.github.excusemi.pulsesquared.services.EveningCheck.linkBack(context)
        io.github.excusemi.pulsesquared.services.ConnectFromWatchNotice.linkUp(context, a, automatic = false)
    }

    fun onDropped(context: Context, address: String) {
        val a = address.uppercase()
        val name = nameOf(context, a)
        val up = connectedAt.remove(a)
        val since = up?.let { " after ${duration(clock() - it)}" }.orEmpty()
        val afterTransfer = runCatching { org.avmedia.gshockapi.ble.DisconnectReason.endedAfterTransfer(a, clock()) }.getOrDefault(false)
        val why = LinkDropCause.notCounted(up != null, bluetoothOn(context), processStartMs, intendedAt(a), clock(), afterTransfer)
        AppLog.log(LogSource.App, "Link dropped: ${WatchLabel.of(a, name)}$since; ${describe(context, a)}" + why?.let { "; not counted: $it" }.orEmpty())
        // The link health (Watch tab, Watches page): a drop of a link this process had up, of a kept watch.
        if (up != null && KeepConnected.holds(a)) LinkOutages.dropped(context, clock(), intended = intendedRecently(a) || bluetoothOn(context) == false, watch = io.github.excusemi.pulsesquared.watch.WatchIds.of(a))
        io.github.excusemi.pulsesquared.services.ConnectFromWatchNotice.dropped(context, a, clock(), intended = intendedRecently(a) || bluetoothOn(context) == false)
        // Another kept watch still connected (several watches): its link stays held, its notification stays connected.
        val other = otherHeld(a)
        if (other != null) {
            AppLog.log(LogSource.App, "Link holder: stays for ${nameOf(context, other) ?: other} ($other), still connected")
            // A visit's link-up named the visitor: the notification names the kept watch again.
            ConnectionNotification.update(context, ConnectionNotification.text(context, nameOf(context, other), connected = true))
            endFallback()
            return
        }
        if (KeepConnected.holds(a)) {
            ConnectionNotification.update(context, ConnectionNotification.text(context, name, connected = false))
        } else {
            LinkForegroundService.stop()
        }
    }

    /** [address]'s link is up, as [onConnected] keeps it (tests). */
    internal fun markUpForTest(address: String) { connectedAt[address.uppercase()] = clock() }

    /** A kept watch other than [address] whose link is up now; null with one watch at a time. */
    internal fun otherHeld(address: String): String? =
        connectedAt.keys.firstOrNull { it != address.uppercase() && KeepConnected.holds(it) }

    /** What held the link and the state around it: the comparison of notification on and off reads these. */
    private fun describe(context: Context, address: String): String {
        val on = ConnectionNotificationSetting.on.value
        val presence = LinkHolders.presenceOf(address)
        val holder = when {
            LinkForegroundService.running -> "fallback foreground service"
            companionBound && on -> "companion service in the foreground"
            companionBound -> "companion binding"
            else -> "nothing (${LinkHolders.holder(on, presence).name.lowercase()} expected)"
        }
        val presenceText = when (presence) {
            is CompanionPresence.Available -> if (address in present) "watch present" else "watch not present"
            is CompanionPresence.Unavailable -> "no presence (${presence.why.name.lowercase()})"
        }
        val bt = bluetoothOn(context)
        return "held by $holder, connection notification ${if (on) "on" else "off"}, $presenceText, " +
            "Bluetooth ${when (bt) { true -> "on"; false -> "off"; null -> "unknown" }}, process ${importance()}"
    }

    /** On only in STATE_ON: a drop while it turns off is the person's. Null when not known. */
    private fun bluetoothOn(context: Context): Boolean? =
        runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.state?.let { it == android.bluetooth.BluetoothAdapter.STATE_ON } }.getOrNull()

    private fun importance(): String {
        val info = ActivityManager.RunningAppProcessInfo()
        runCatching { ActivityManager.getMyMemoryState(info) }
        return when (info.importance) {
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "foreground"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "foreground service"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "perceptible"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "service"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "cached"
            else -> "importance ${info.importance}"
        }
    }

    internal fun duration(ms: Long): String {
        val m = ms / 60_000
        return if (m < 60) "${m}m" else "${m / 60}h ${m % 60}m"
    }

    internal fun resetForTest() {
        companionBound = false
        present.clear()
        gone.clear()
        connectedAt.clear()
        fallbackFor.clear()
        processStartMs = 0L
        intendedAtMs = 0L
        intendedOf.clear()
    }
}
