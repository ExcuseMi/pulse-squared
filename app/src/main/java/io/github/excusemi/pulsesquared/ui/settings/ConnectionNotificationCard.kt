package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.services.ConnectionNotification
import io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting
import io.github.excusemi.pulsesquared.session.LinkHolders
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/** Settings > "Connection notification": the switch, why it is shown anyway without presence, and Android's channel settings. */
@Composable
fun ConnectionNotificationCard() {
    val context = LocalContext.current
    val on by ConnectionNotificationSetting.on.collectAsState()
    val presence by LinkHolders.presence.collectAsState()
    ConnectionNotificationContent(
        on = on,
        shown = LinkHolders.shownWhileConnected(on, presence.values),
        reason = LinkHolders.settingReason(on, presence.values),
        onChange = { ConnectionNotificationSetting.set(context, it) },
        onOpenChannel = { runCatching { context.startActivity(ConnectionNotification.channelSettingsIntent(context)) } },
    )
}

@Composable
fun ConnectionNotificationContent(on: Boolean, shown: Boolean, @StringRes reason: Int, onChange: (Boolean) -> Unit, onOpenChannel: () -> Unit) {
    GroupCard(note = stringResource(reason), rows = listOf(
        {
            SwListRow(stringResource(R.string.settings2_conn_notif), subtitle = stringResource(if (on) R.string.on else R.string.off),
                trailing = { Switch(checked = on, onCheckedChange = onChange) })
        },
        { SwListRow(stringResource(R.string.settings2_conn_channel), subtitle = stringResource(R.string.settings2_conn_channel_sub), onClick = onOpenChannel) },
    ))
}
