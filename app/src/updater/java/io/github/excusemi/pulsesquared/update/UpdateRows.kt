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
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/**
 * Settings > About, Updates: where they come from, "Check now" with the last result, and Install when a build waits
 * (only a tap installs). The channel is not shown: it keeps its value, and Remote help can change it (testing build).
 */
@Composable
fun UpdateGroup() {
    val context = LocalContext.current
    val status by Updater.status.collectAsState()
    val ready by Updater.ready.collectAsState()
    var channel by remember { mutableStateOf(Updater.channelUrl(context)) }
    // The waiting build's version and what's new line: read off the main thread; the row showing marks it seen.
    val waiting by produceState<Updater.Waiting?>(null, ready, status) {
        value = if (ready) withContext(Dispatchers.IO) { runCatching { Updater.waiting(context) }.getOrNull() } else null
    }
    LaunchedEffect(waiting?.code) { if (waiting != null) withContext(Dispatchers.IO) { Updater.markSeen(context) } }
    UpdateGroupContent(
        channel = channel,
        status = status,
        ready = ready,
        onSetChannel = { channel = it; Updater.setChannelUrl(context, it) },
        onCheckNow = { Updater.checkNow(context) },
        onInstall = { Updater.install(context) },
        version = waiting?.name,
        whatsNew = waiting?.whatsNew,
    )
}

/**
 * About's Updates: Check now, and Install when a build waits (with its [version] and one [whatsNew] line of its notes
 * when it has them); the note says where updates come from (each build's update_from). [channel] blank: no checks
 * (Check now does nothing).
 */
@Composable
fun UpdateGroupContent(
    channel: String, status: String, ready: Boolean, onSetChannel: (String) -> Unit, onCheckNow: () -> Unit, onInstall: () -> Unit,
    version: String? = null, whatsNew: String? = null,
) {
    val rows = mutableListOf<@Composable () -> Unit>({
        // A tap on the row checks; no button beside it.
        SwListRow(stringResource(R.string.misc_check_updates), subtitle = status.ifBlank { stringResource(R.string.misc_not_checked) },
            onClick = onCheckNow.takeIf { channel.isNotBlank() })
    })
    if (ready) rows += {
        SwListRow(version?.let { stringResource(R.string.misc_install_update_version, it) } ?: stringResource(R.string.misc_install_update),
            subtitle = whatsNew?.let { stringResource(R.string.update_whats_new, it) } ?: stringResource(R.string.misc_install_update_sub), onClick = onInstall)
    }
    GroupCard(title = stringResource(R.string.misc_updates), note = stringResource(R.string.update_from), rows = rows)
}
