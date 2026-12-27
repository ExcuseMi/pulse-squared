package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.IntentSender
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
    val already by vm.already.collectAsState()
    var optionsFor by remember { mutableStateOf<DeviceItem?>(null) }
    val pluginsVm: io.github.excusemi.pulsesquared.plugins.ui.PluginsViewModel = hiltViewModel()
    val bond = vm.bond

    // The bond itself is followed by the view model: this page goes before Android's dialog is answered.
    DisposableEffect(bond) {
        bond.pageShown()
        onDispose {
            bond.pageLeft()
            vm.pairingEnded()
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val ok = result.resultCode == Activity.RESULT_OK
        val device = if (ok) CompanionDeviceHelper.extractDevice(result.data) else null
        // A watch the app has already (paired and advertising): no second association, no new pairing.
        if (device != null && vm.associatedAlready(device.address)) {
            bond.ended()
            return@rememberLauncherForActivityResult
        }
        // Whether it had a card before this pairing: only a new watch's card is undone when its bond is not made.
        val knownBefore = device != null && LocalDataStorage.getDeviceAddresses(context).any { it.equals(device.address, ignoreCase = true) }
        // CDM has created the association: keep it now, the bond broadcast is not delivered on every build.
        val handed = AssociationResult.handle(ok, device?.address, device?.name, onPaired = { _, _ -> device?.let { vm.paired(it, fromBond = false) } }, onCancelled = {
            Timber.i("CDM Association cancelled by user")
            bond.ended()
        })
        // Another model was refused ([DevicesViewModel.admitsPairing]): no bond is asked for it.
        if (handed && device != null && io.github.excusemi.pulsesquared.watch.WatchSupport.allows(device.name) && device.bondState != BluetoothDevice.BOND_BONDED) {
            bond.ask(device, knownBefore)
        }
    }

    val startPairing = {
        // An earlier pairing's timeout never ends this one.
        bond.cancelTimeout()
        vm.clearRefused()
        WatchList.pairingStarted()
        vm.associateWithUi(context, onChooser = { launcher.launch(IntentSenderRequest.Builder(it).build()) }, onError = {
            Timber.i(it)
            bond.ended()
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
            }, removed = removed, deleting = deleting, homeAssistant = removed.isNotEmpty() && vm.homeAssistantOn(), refused = refused, already = already,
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
