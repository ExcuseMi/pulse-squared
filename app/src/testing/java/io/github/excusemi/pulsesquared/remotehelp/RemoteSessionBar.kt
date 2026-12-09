package io.github.excusemi.pulsesquared.remotehelp

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.excusemi.pulsesquared.R

/** While Remote help's testing session is on: a bar over every screen that says until when, with Stop; the screen stays on. */
@Composable
fun RemoteSessionBar(until: Long, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // The screen does not sleep during a session: screen commands only work while the app is in the foreground.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    io.github.excusemi.pulsesquared.ui.design.SwStatusBar(
        dot = io.github.excusemi.pulsesquared.theme.Sw.colors.accent,
        title = androidx.compose.ui.res.stringResource(R.string.remote_session_banner, RemoteSession.endText(context, until)),
        modifier = modifier.statusBarsPadding().testTag(REMOTE_SESSION_BAR_TAG),
    ) {
        io.github.excusemi.pulsesquared.ui.design.SwTextButton(
            androidx.compose.ui.res.stringResource(R.string.remote_session_stop),
            { io.github.excusemi.pulsesquared.remotehelp.RemoteSession.stop(context, "stopped on the phone") },
            Modifier.testTag("remote-session-stop"),
        )
    }
}

const val REMOTE_SESSION_BAR_TAG = "remote-session-bar"
