package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceHelper
import io.github.excusemi.pulsesquared.session.WatchList
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.utils.Utils
import io.github.excusemi.pulsesquared.pairing.AssociationResult
import timber.log.Timber

private const val PAIRING_TIMEOUT_MS = 60_000L

/**
 * The Devices page, the app's landing page, also opened from a watch's screens (the chip) as the watch list. Opening,
 * choosing or pairing a watch never ends another watch's connection.
 */
@SuppressLint("MissingPermission")
@Composable
fun DevicesScreen(
    topActions: @Composable RowScope.() -> Unit = {},
    vm: DevicesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val devices by vm.pairedDevices.collectAsState()
    val summaries by vm.summaries.collectAsState()
    val session by vm.sessionState.collectAsState()
    val cardSessions by vm.cardSessions.collectAsState()
    val kept by vm.kept.collectAsState()
    val waiting by vm.waitingAddress.collectAsState()
    val reading by vm.reading.collectAsState()
    val showPreparing by vm.showPreparing.collectAsState()
    val removed by vm.removed.collectAsState()
    val deleting by vm.deleting.collectAsState()
    val refused by vm.refused.collectAsState()
    var optionsFor by remember { mutableStateOf<DeviceItem?>(null) }
    val pluginsVm: io.github.excusemi.pulsesquared.plugins.ui.PluginsViewModel = hiltViewModel()
    val timeout = remember(scope) { io.github.excusemi.pulsesquared.pairing.PairingTimeout(scope, PAIRING_TIMEOUT_MS) }
    val undo = remember { io.github.excusemi.pulsesquared.pairing.PairingUndo() }
    // A new watch whose bond was not made: its card and association go (the watch was never paired).
    val bondFailed = { address: String?, why: String ->
        undo.failed(address)?.let { a -> vm.bondNotMade(context, a, why) }
    }

    val paired = { device: BluetoothDevice, fromBond: Boolean ->
        if (!fromBond) timeout.cancel()
        Timber.i("Pairing success detected: ${CompanionDeviceHelper.createDeviceLog(device)}")
        vm.onPaired(device.address, device.name ?: "", fromBond)
    }
    val ended = {
        timeout.cancel()
        vm.pairingEnded()
        WatchList.pairingEnded()
    }

    // Some ROMs (IodeOS) return no device in the CDM result: the bond broadcast reports it.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (BluetoothDevice.ACTION_BOND_STATE_CHANGED != intent.action) return
                val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                val previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE)
                if (device == null) return
                when (bond) {
                    BluetoothDevice.BOND_BONDED -> {
                        // The bond the chooser's pairing asked for ends its timeout, also when the broadcast is no new pairing.
                        timeout.bonded(device.address)
                        undo.bonded(device.address)
                        if (vm.bondCounts()) paired(device, true)
                    }
                    BluetoothDevice.BOND_NONE -> if (previous == BluetoothDevice.BOND_BONDING) {
                        ended()
                        bondFailed(device.address, "Android's pairing was cancelled or failed")
                    }
                }
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            context.unregisterReceiver(receiver)
            timeout.cancel()
            vm.pairingEnded()
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val ok = result.resultCode == Activity.RESULT_OK
        val device = if (ok) CompanionDeviceHelper.extractDevice(result.data) else null
        // A watch the app has already (paired and advertising): no second association, no new pairing.
        if (device != null && vm.associatedAlready(device.address)) {
            ended()
            return@rememberLauncherForActivityResult
        }
        // Whether it had a card before this pairing: only a new watch's card is undone when its bond is not made.
        val knownBefore = device != null && LocalDataStorage.getDeviceAddresses(context).any { it.equals(device.address, ignoreCase = true) }
        // CDM has created the association: keep it now, the bond broadcast is not delivered on every build.
        val handed = AssociationResult.handle(ok, device?.address, device?.name, onPaired = { _, _ -> device?.let { paired(it, false) } }, onCancelled = {
            Timber.i("CDM Association cancelled by user")
            ended()
        })
        // Another model was refused ([DevicesViewModel.admitsPairing]): no bond is asked for it.
        if (handed && device != null && io.github.excusemi.pulsesquared.watch.WatchSupport.allows(device.name) && device.bondState != BluetoothDevice.BOND_BONDED) {
            Timber.i("Starting OS pairing (createBond) for ${device.address}")
            undo.bondAsked(device.address, knownBefore)
            val accepted = device.createBond()
            Timber.i("OS pairing request for ${device.address} accepted=$accepted")
            // Refused and no bond on its way (one the association started itself goes on: its broadcast or the timeout ends it).
            if (!accepted && device.bondState == BluetoothDevice.BOND_NONE) {
                ended()
                bondFailed(device.address, "Android refused the pairing request")
            } else timeout.start(device.address) {
                Timber.w("Pairing timed out")
                ended()
                // Still bonding (Android's dialog is open): left as it is; the bond broadcast ends it either way.
                val bonding = device.bondState == BluetoothDevice.BOND_BONDING
                if (bonding) Timber.i("Watch pairing: still bonding at the timeout; its card stays until the bond ends")
                undo.timedOut(device.address, bonding)?.let { a -> vm.bondNotMade(context, a, "no bond within ${PAIRING_TIMEOUT_MS / 1000} s") }
            }
        }
    }

    val startPairing = {
        // An earlier pairing's timeout never ends this one.
        timeout.cancel()
        vm.clearRefused()
        WatchList.pairingStarted()
        vm.associateWithUi(context, onChooser = { launcher.launch(IntentSenderRequest.Builder(it).build()) }, onError = {
            Timber.i(it)
            ended()
        })
    }

    PreparingPairingDialog(showPreparing, onCancel = vm::hidePreparing)

    optionsFor?.let { shown ->
        val device = devices.firstOrNull { it.address == shown.address } ?: shown
        DeviceOptionsSheet(
            device = device,
            onKeepConnected = { on -> vm.setKeepConnected(device.address, on) },
            onRename = { vm.rename(device.address, it) },
            onRemove = { deleteData ->
                optionsFor = null
                pluginsVm.watchRemoved(device.address)
                vm.disassociate(context, Utils.sanitizeMacAddress(device.address), deleteData)
                scope.launch(Dispatchers.IO) { LocalDataStorage.removeDeviceAddress(context, device.address) }
            },
            onDismiss = { optionsFor = null },
            plugins = {
                WatchFeatureSwitches(device.address)
            },
            connection = { io.github.excusemi.pulsesquared.ui.settings.ConnectionNotificationCard() },
            homeAssistant = vm.homeAssistantOn(),
        )
    }

    // Settings > About over this page: without a supported watch the tabs (and their settings) are not reached.
    var about by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var updateChecked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (about) {
        io.github.excusemi.pulsesquared.ui.settings.AboutScreen(onBack = { about = false })
        return
    }
    val updates = io.github.excusemi.pulsesquared.flavor.Flavor.updates
    val restoredCards by vm.restored.collectAsState()
    // Restore before the first watch: the same file, preview and import as Settings > Your data > Restore.
    val restore = io.github.excusemi.pulsesquared.ui.settings.rememberRestoreFromBackup(onImported = { vm.loadPairedDevices() })
    DevicesContent(
        // nowMs ticks: "Synced 5 min ago" moves on while the page rests.
        DevicesUi(devices, summaries, session, kept, waiting, nowMs = io.github.excusemi.pulsesquared.ui.common.rememberNowMs(), reading = reading, sessions = cardSessions,
            roles = devices.associate { d ->
                d.address.uppercase() to if (io.github.excusemi.pulsesquared.session.WatchRoles.of(d.address) == io.github.excusemi.pulsesquared.session.WatchRoles.Role.ALWAYS_CONNECTED) R.string.multi_role_always else R.string.multi_role_when_asked
            }, removed = removed, deleting = deleting, homeAssistant = removed.isNotEmpty() && vm.homeAssistantOn(), refused = refused,
            update = updates.devicesUpdate(), updateChecked = updateChecked, restored = restoredCards),
        DevicesActions(
            open = { vm.open(it) },
            options = { optionsFor = it },
            cancelWaiting = vm::cancelWaiting,
            add = { startPairing() },
            deleteData = { vm.deleteData(it.id) },
            checkUpdate = { updateChecked = true; updates.checkNow(context) },
            installUpdate = { updates.install(context) },
            openAbout = { about = true },
            restore = restore,
        ),
        topActions = topActions,
        // Notification access when it is off.
        notice = {
            io.github.excusemi.pulsesquared.ui.settings.NotificationAccessBanner()
        },
    )
}

@Composable
private fun PreparingPairingDialog(visible: Boolean, onCancel: () -> Unit) {
    if (!visible) return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { androidx.compose.material3.Text(stringResource(R.string.device_looking)) },
        text = { androidx.compose.material3.Text(stringResource(R.string.device_pairing_mode)) },
        confirmButton = {},
        dismissButton = { SwTextButton(stringResource(R.string.cancel), onCancel) },
    )
}
