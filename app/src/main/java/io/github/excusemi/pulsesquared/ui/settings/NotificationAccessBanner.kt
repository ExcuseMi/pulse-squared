package io.github.excusemi.pulsesquared.ui.settings

import AppText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.notifications.NotificationAccess
import io.github.excusemi.pulsesquared.ui.common.AppButton
import io.github.excusemi.pulsesquared.ui.common.AppCard

/**
 * On the watch list: Android's notification access is off while phone notifications are on (after a re-pair, often,
 * or after an update that renamed the listener). One tap opens this app's switch in Android settings; the card is
 * read again when the page comes back.
 */
@Composable
fun NotificationAccessBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val open = rememberNotificationAccessOpener()
    val warning = remember(resumed) { NotificationAccess.warning(context) } ?: return
    val steps = remember(resumed) { io.github.excusemi.pulsesquared.notifications.RestrictedAccess.showSteps(context) }
    if (steps) RestrictedAccessCard(modifier) else NotificationAccessBannerContent(warning, open, modifier)
}

/**
 * Android greys out notification access for an app installed from a browser: the steps to allow restricted settings
 * first, with App info and then notification access. Logs once that it showed.
 */
@Composable
fun RestrictedAccessCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { io.github.excusemi.pulsesquared.notifications.RestrictedAccess.logShown() }
    RestrictedAccessCardContent(
        onAppInfo = { io.github.excusemi.pulsesquared.ui.design.RestrictedSettings.openAppInfo(context) },
        onAccess = { NotificationAccess.openSettings(context) },
        modifier = modifier,
    )
}

@Composable
fun RestrictedAccessCardContent(onAppInfo: () -> Unit, onAccess: () -> Unit, modifier: Modifier = Modifier) {
    AppCard(modifier.fillMaxWidth().testTag(RESTRICTED_ACCESS_TAG)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Text(stringResource(R.string.restricted_access_steps), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            io.github.excusemi.pulsesquared.ui.design.SwButton(stringResource(R.string.restricted_open), onAppInfo, Modifier.fillMaxWidth(),
                io.github.excusemi.pulsesquared.ui.design.ButtonKind.FILLED)
            AppButton(stringResource(R.string.restricted_access_button), onAccess, Modifier.fillMaxWidth())
        }
    }
}

const val RESTRICTED_ACCESS_TAG = "restricted-access"

/**
 * Opens Android's notification access for this app. Back without it while the app's restricted settings may be
 * blocked (installed from a file): the steps to allow them, and back from App info notification access once more.
 */
@Composable
fun rememberNotificationAccessOpener(): () -> Unit {
    val context = LocalContext.current
    val onReturn = io.github.excusemi.pulsesquared.ui.design.rememberOnReturn()
    var help by remember { mutableStateOf(false) }
    if (help) io.github.excusemi.pulsesquared.ui.design.RestrictedSettingsDialog(
        onRetry = { NotificationAccess.openSettings(context) }, onDismiss = { help = false })
    return remember(context) {
        {
            onReturn {
                val rs = io.github.excusemi.pulsesquared.ui.design.RestrictedSettings
                if (rs.accessBlocked(android.os.Build.VERSION.SDK_INT, NotificationAccess.granted(context), rs.restricted(context))) help = true
            }
            NotificationAccess.openSettings(context)
        }
    }
}

@Composable
fun NotificationAccessBannerContent(warning: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    // The check's warning is English for the App log; the card says it in the app's language.
    val text = if (warning == io.github.excusemi.pulsesquared.notifications.NotificationAccessCheck.WARNING) stringResource(R.string.settings2_pn_access_off) else warning
    AppCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            io.github.excusemi.pulsesquared.ui.design.ProblemText(text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp))
            AppButton(stringResource(R.string.settings2_pn_access), onOpen, Modifier.fillMaxWidth())
        }
    }
}
