package io.github.excusemi.pulsesquared.pairing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import io.github.excusemi.pulsesquared.session.WatchLabel
import kotlinx.coroutines.CoroutineScope
import timber.log.Timber

/**
 * Android's bond of a watch paired on the Devices page, followed until it ends: made, not made, refused or timed out.
 * The page itself goes as soon as the chooser's watch opens its screens, seconds before Android's dialog is answered,
 * so this belongs to the page's view model (the activity's, it outlives the page). It listens while the page shows and
 * while a bond is followed; [stop] ends both. Main thread only.
 */
@SuppressLint("MissingPermission")
class PairingBond(
    context: Context,
    scope: CoroutineScope,
    /** A device bonded (any: the caller decides whether it is the page's pairing). */
    private val onBonded: (BluetoothDevice) -> Unit,
    /** The pairing ended without its watch. */
    private val onEnded: () -> Unit,
    /** The bond of a new watch (its address) was not made, with why: its card and association go. */
    private val onNotMade: (String, String) -> Unit,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    private val app = context.applicationContext
    private val timeout = PairingTimeout(scope, timeoutMs)
    private val undo = PairingUndo()
    private var shown = false

    /** The address whose bond was asked and has not ended. */
    private var following: String? = null
    private var receiver: BroadcastReceiver? = null

    /** Whether the bond broadcast is listened to now (for tests). */
    val listening: Boolean get() = receiver != null

    fun pageShown() { shown = true; listen() }

    /** The page went: a bond asked there is still followed. */
    fun pageLeft() { shown = false; listen() }

    /** An earlier pairing's timeout never ends a newer pairing, nor one whose watch was reported. */
    fun cancelTimeout() = timeout.cancel()

    /** The pairing ended without its watch. */
    fun ended() { timeout.cancel(); onEnded() }

    /** The view model goes: nothing is followed or listened to any more. */
    fun stop() { timeout.cancel(); following = null; shown = false; listen() }

    /** Asks Android to bond [device]; [knownBefore]: it had a card before this pairing, which stays whatever comes. */
    fun ask(device: BluetoothDevice, knownBefore: Boolean) {
        val address = device.address
        Timber.i("Starting OS pairing (createBond) for ${WatchLabel.of(address)}")
        undo.bondAsked(address, knownBefore)
        following = address
        listen()
        val accepted = device.createBond()
        Timber.i("OS pairing request for ${WatchLabel.of(address)} accepted=$accepted")
        // Refused and no bond on its way (one the association started itself goes on: its broadcast or the timeout ends it).
        if (!accepted && device.bondState == BluetoothDevice.BOND_NONE) {
            ended()
            over(address)
            undo.failed(address)?.let { onNotMade(it, "Android refused the pairing request") }
        } else timeout.start(address) {
            Timber.w("Pairing timed out")
            onEnded()
            // Still bonding (Android's dialog is open): left as it is; the bond broadcast ends it either way.
            val bonding = device.bondState == BluetoothDevice.BOND_BONDING
            if (bonding) Timber.i("Watch pairing: still bonding at the timeout; its card stays until the bond ends") else over(address)
            undo.timedOut(address, bonding)?.let { onNotMade(it, "no bond within ${timeoutMs / 1000} s") }
        }
    }

    private fun over(address: String) {
        if (address.equals(following, ignoreCase = true)) following = null
        listen()
    }

    private fun changed(device: BluetoothDevice, bond: Int, previous: Int) {
        val followed = device.address.equals(following, ignoreCase = true)
        // Without the page only the bond asked there counts: earbuds paired meanwhile are nothing.
        if (!shown && !followed) return
        when (bond) {
            BluetoothDevice.BOND_BONDED -> {
                // The bond the chooser's pairing asked for ends its timeout, also when the broadcast is no new pairing.
                timeout.bonded(device.address)
                undo.bonded(device.address)
                over(device.address)
                onBonded(device)
            }
            BluetoothDevice.BOND_NONE -> if (previous == BluetoothDevice.BOND_BONDING) {
                ended()
                over(device.address)
                undo.failed(device.address)?.let { onNotMade(it, "Android's pairing was cancelled or failed") }
            }
        }
    }

    /** Some ROMs (IodeOS) return no device in the CDM result: the bond broadcast reports it. */
    private fun listen() {
        val wanted = shown || following != null
        if (wanted == (receiver != null)) return
        receiver?.let { app.unregisterReceiver(it); receiver = null; return }
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (BluetoothDevice.ACTION_BOND_STATE_CHANGED != intent.action) return
                val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }) ?: return
                changed(device, intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE),
                    intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE))
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) app.registerReceiver(r, filter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(r, filter)
        receiver = r
    }

    companion object { const val TIMEOUT_MS = 60_000L }
}
