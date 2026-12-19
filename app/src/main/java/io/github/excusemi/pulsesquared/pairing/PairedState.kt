package io.github.excusemi.pulsesquared.pairing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.CompanionDeviceManager
import android.content.Context
import android.os.Build
import io.github.excusemi.pulsesquared.session.WatchPaired

/** Android's side of [WatchPaired]: the app's companion associations and the Bluetooth bond of an address. */
object PairedState {
    @SuppressLint("MissingPermission", "NewApi")
    fun read(context: Context, address: String): WatchPaired.State {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return WatchPaired.State.UNKNOWN
        val associated = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
            } else {
                @Suppress("DEPRECATION")
                cdm.associations.any { it.equals(address, ignoreCase = true) }
            }
        }.getOrNull() ?: return WatchPaired.State.UNKNOWN
        if (!associated) return WatchPaired.State.NOT_ASSOCIATED
        // Bluetooth off reports no bond for every device: not known then.
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return WatchPaired.State.UNKNOWN
        val bond = runCatching { if (adapter.isEnabled) adapter.getRemoteDevice(address.uppercase()).bondState else null }.getOrNull()
            ?: return WatchPaired.State.UNKNOWN
        return when (bond) {
            BluetoothDevice.BOND_BONDED -> WatchPaired.State.PAIRED
            BluetoothDevice.BOND_BONDING -> WatchPaired.State.BONDING
            else -> WatchPaired.State.NOT_BONDED
        }
    }

    /** The app's associations, id to address (upper case); empty before Android 13 (no ids to tell them apart). */
    @SuppressLint("NewApi")
    fun associationIds(context: Context): Map<Int, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return emptyMap()
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return emptyMap()
        return runCatching {
            cdm.myAssociations.mapNotNull { info -> info.deviceMacAddress?.toString()?.uppercase()?.let { info.id to it } }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** Removes the associations [ids]; how many went. */
    @SuppressLint("NewApi")
    fun removeIds(context: Context, ids: List<Int>): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ids.isEmpty()) return 0
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return 0
        return ids.count { id -> runCatching { cdm.disassociate(id) }.isSuccess }
    }
}
