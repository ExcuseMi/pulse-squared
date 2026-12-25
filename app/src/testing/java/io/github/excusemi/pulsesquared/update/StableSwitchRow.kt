package io.github.excusemi.pulsesquared.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwProgressBar

const val STABLE_ROW_KEY = "about/stable"
const val STABLE_ROW_TAG = "about-stable"
const val STABLE_PROGRESS_TAG = "about-stable-progress"

/** "Switch to stable" with the update rows of Settings > About, and its dialog. */
@Composable
fun stableSwitchRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val switch = remember { StableSwitch.of(context) }
    val state by switch.state.collectAsState()
    return listOf {
        StableRow { StableSwitch.look(context) }
        StableDialog(state, BuildConfig.VERSION_NAME, onTake = { StableSwitch.take(context, it) }, onClose = switch::cancel, onHide = switch::hide)
    }
}

@Composable
fun StableRow(onClick: () -> Unit) {
    SwListRow(stringResource(R.string.stable_row), Modifier.testTag(STABLE_ROW_TAG).searchTarget(STABLE_ROW_KEY),
        subtitle = stringResource(R.string.stable_row_sub), onClick = onClick)
}

/** What [state] says and lets the person do. [onClose] stops what runs; [onHide] only closes an answer. */
@Composable
fun StableDialog(state: StableState, thisVersion: String, onTake: (StableState.Offer) -> Unit, onClose: () -> Unit, onHide: () -> Unit) {
    val cancel = stringResource(R.string.cancel)
    val title = stringResource(R.string.stable_row)
    when (state) {
        StableState.Idle -> Unit
        StableState.Looking -> SwDialog(title, onClose, cancel, onClose) { Line(stringResource(R.string.stable_looking)) }
        is StableState.Offer -> SwDialog(stringResource(R.string.stable_offer_title, state.info.versionName), onClose,
            stringResource(R.string.stable_take), { onTake(state) }, dismiss = cancel) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Line(stringResource(R.string.stable_offer_keeps))
                Line(stringResource(R.string.stable_offer_after))
                if (state.mobileData) Line(stringResource(R.string.stable_offer_mobile))
                Line(stringResource(R.string.stable_offer_confirm))
            }
        }
        // Closing would stop it: only the button does.
        is StableState.Downloading -> SwDialog(title, {}, cancel, onClose) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Line(stringResource(R.string.stable_downloading, state.version, state.percent))
                SwProgressBar(state.percent / 100f, Modifier.testTag(STABLE_PROGRESS_TAG))
            }
        }
        else -> SwDialog(title, onHide, stringResource(R.string.ok), onHide) { Line(answer(state, thisVersion)) }
    }
}

@Composable
private fun Line(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun answer(state: StableState, thisVersion: String): String = when (state) {
    is StableState.Older -> stringResource(R.string.stable_older, state.version, thisVersion)
    StableState.LocalBuild -> stringResource(R.string.update_local_build)
    StableState.Busy -> stringResource(R.string.stable_busy)
    is StableState.Installing -> stringResource(R.string.stable_installing, state.version)
    is StableState.Failed -> stringResource(when (state.why) {
        StableState.Why.NETWORK -> R.string.stable_failed_network
        StableState.Why.WIFI_GONE -> R.string.stable_failed_wifi
        StableState.Why.CHECKSUM -> R.string.stable_failed_checksum
        StableState.Why.OTHER_KEY -> R.string.stable_failed_key
    })
    else -> stringResource(R.string.stable_none)
}
