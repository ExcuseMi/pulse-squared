package io.github.excusemi.pulsesquared.update

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/**
 * Settings > About, the update rows of the Version group: where they come from, "Check now" with the last result, and Install when a build waits
 * (only a tap installs). The channel is not shown: it keeps its value (Remote help changes it only where UpdateSources.CHANNEL_SETTING is on).
 */
@Composable
fun aboutUpdateRows(): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val status by Updater.status.collectAsState()
    val ready by Updater.ready.collectAsState()
    var channel by remember { mutableStateOf(Updater.channelUrl(context)) }
    // The waiting build's version and what's new line: read off the main thread; the row showing marks it seen.
    val waiting by produceState<Updater.Waiting?>(null, ready, status) {
        value = if (ready) withContext(Dispatchers.IO) { runCatching { Updater.waiting(context) }.getOrNull() } else null
    }
    LaunchedEffect(waiting?.code) { if (waiting != null) withContext(Dispatchers.IO) { Updater.markSeen(context) } }
    val step by InstallGate.step.collectAsState()
    return updateRows(
        channel = channel,
        status = status,
        ready = ready,
        onSetChannel = { channel = it; Updater.setChannelUrl(context, it) },
        onCheckNow = { Updater.checkNow(context) },
        onInstall = { Updater.install(context) },
        version = waiting?.name,
        whatsNew = waiting?.whatsNew,
        more = UpdateSources.moreRows(),
        installing = step?.let { installLine(it) },
    )
}

/** What the update row says while the tapped install runs. */
@Composable
fun installLine(step: InstallStep): String =
    stringResource(if (step == InstallStep.WATCH) R.string.update_waits_for_watch else R.string.update_installing)

/**
 * About's update rows: Check now, and Install when a build waits (with its [version] and one [whatsNew] line of its notes
 * when it has them), and what only this build has ([more], [UpdateSources.moreRows]); the note under them says where updates come from (each build's update_from). [channel] blank: no checks
 * (Check now does nothing).
 */
fun updateRows(
    channel: String, status: String, ready: Boolean, onSetChannel: (String) -> Unit, onCheckNow: () -> Unit, onInstall: () -> Unit,
    version: String? = null, whatsNew: String? = null, more: List<@Composable () -> Unit> = emptyList(),
    /** What the tapped install does now ([installLine]), with a turning circle; null: none runs. */
    installing: String? = null,
): List<@Composable () -> Unit> {
    val rows = mutableListOf<@Composable () -> Unit>({
        // A tap on the row checks; no button beside it.
        SwListRow(stringResource(R.string.misc_check_updates), subtitle = status.ifBlank { stringResource(R.string.misc_not_checked) },
            onClick = onCheckNow.takeIf { channel.isNotBlank() })
    })
    if (ready) rows += {
        SwListRow(version?.let { stringResource(R.string.misc_install_update_version, it) } ?: stringResource(R.string.misc_install_update),
            subtitle = installing ?: whatsNew?.let { stringResource(R.string.update_whats_new, it) } ?: stringResource(R.string.misc_install_update_sub), onClick = onInstall,
            trailing = installing?.let { { io.github.excusemi.pulsesquared.ui.design.RowBusy() } })
    }
    rows += more
    // Where updates come from, right under the update rows (Details follows in the same group).
    rows += {
        InfoNote(stringResource(R.string.update_from), Modifier.padding(horizontal = Space.inner - 4.dp, vertical = 12.dp).testTag(UPDATE_FROM_TAG))
    }
    return rows
}

const val UPDATE_FROM_TAG = "about-update-from"
