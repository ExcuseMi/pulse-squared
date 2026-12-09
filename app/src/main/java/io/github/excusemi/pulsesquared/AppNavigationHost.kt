package io.github.excusemi.pulsesquared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.session.ConnectionButton
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.ui.devices.DevicesScreen
import io.github.excusemi.pulsesquared.ui.others.RunActionsScreen
import io.github.excusemi.pulsesquared.ui.others.RunFindPhoneScreen

@Composable
fun AppNavigationHost(
    contentPadding: PaddingValues,
    viewModel: AppNavigationViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val companionDeviceCoordinator = viewModel.companionDeviceCoordinator

    LaunchedEffect(state.screen) {
        if (state.screen == AppScreen.INITIAL) {
            companionDeviceCoordinator.checkPairedDevicesOrNotify()
        }
    }

    val sessionState by viewModel.sessionState.collectAsState()

    LinkBarLayout(sessionState.shownLink, Modifier.fillMaxSize().padding(contentPadding)) {
        // One place for the main screens, so moving between the screens that show them keeps their navigation.
        when (mainOrScreen(state.screen, sessionState.button)) {
            AppScreen.INITIAL, AppScreen.PRE_CONNECTION, AppScreen.ERROR -> DevicesScreen()
            AppScreen.CONTENT_SELECTOR, AppScreen.MAIN_NAVIGATION -> MainScreens(viewModel)
            AppScreen.RUN_ACTIONS -> RunActionsScreen()
            AppScreen.FIND_PHONE -> RunFindPhoneScreen()
            AppScreen.WATCH_LIST -> {
                // From a watch's screens (its chip): the back gesture, or a tap on a card, returns to a watch's screens.
                androidx.activity.compose.BackHandler(onBack = viewModel::closeWatchList)
                DevicesScreen()
            }
        }
    }
    // After a pairing: which variant of the family it is, over whichever screen opened.
    io.github.excusemi.pulsesquared.ui.devices.ModelAskHost()
}

/** The content selector shows the main screens except for the buttons that run actions or find the phone. */
internal fun mainOrScreen(screen: AppScreen, button: ConnectionButton?): AppScreen =
    if (screen != AppScreen.CONTENT_SELECTOR) screen
    else when (button) {
        ConnectionButton.FROM_ACTION, ConnectionButton.AUTOMATIC_SYNC -> AppScreen.RUN_ACTIONS
        ConnectionButton.FIND -> AppScreen.FIND_PHONE
        ConnectionButton.ALWAYS_CONNECTED, ConnectionButton.NORMAL, null -> AppScreen.MAIN_NAVIGATION
    }

@Composable
private fun MainScreens(viewModel: AppNavigationViewModel) =
    BottomNavigationBarWithPermissions(
        repository = viewModel.repository,
        sessionStateFlow = viewModel.sessionState,
        onOpenWatchList = viewModel::openWatchList,
        keepsLink = viewModel::keepsLink,
        disconnectShown = viewModel::disconnectShown,
        pluginScreen = viewModel.pluginScreenState,
    )

/**
 * The screen with the watch's link as shown ([link] is
 * [io.github.excusemi.pulsesquared.session.SessionState.shownLink]: a short drop shows nothing). While it reconnects,
 * "Reconnecting to the watch…" counts as work app-wide ([io.github.excusemi.pulsesquared.ui.design.Work]), so every
 * screen's header indicator shows it; once the watch is lost, the bar on top says so. The bar is its own row and pushes
 * the screen down (it takes the status bar inset), so it never covers the screen's title.
 */
@Composable
internal fun LinkBarLayout(link: LinkState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val until = io.github.excusemi.pulsesquared.flavor.Flavor.support.sessionUntil()
    io.github.excusemi.pulsesquared.ui.design.TrackWork(link == LinkState.RECONNECTING, androidx.compose.ui.res.stringResource(R.string.link_reconnecting))
    Column(modifier = modifier) {
        if (until != null) io.github.excusemi.pulsesquared.flavor.Flavor.support.SessionBar(until, Modifier)
        // Below the session bar the status bar's inset is taken.
        Column(Modifier.fillMaxWidth().weight(1f).then(if (until != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
            LinkBar(link)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(if (link == LinkState.LOST) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
            ) { content() }
        }
    }
}

internal const val LINK_BAR_TAG = "link-bar"

/**
 * The bar once the watch is lost ([LinkState.LOST], a lasting state): the rose (errors) dot and Watch disconnected;
 * the screen and its data stay as they are. Reconnecting has no bar: the header's work indicator shows it. Same bar as the active workout's ([io.github.excusemi.pulsesquared.ui.design.SwStatusBar]).
 */
@Composable
internal fun LinkBar(link: LinkState, modifier: Modifier = Modifier) {
    if (link != LinkState.LOST) return
    io.github.excusemi.pulsesquared.ui.design.SwStatusBar(
        dot = io.github.excusemi.pulsesquared.theme.Sw.colors.heart,
        title = androidx.compose.ui.res.stringResource(R.string.link_lost),
        // Edge to edge: below the status bar, not under it.
        modifier = modifier.statusBarsPadding().testTag(LINK_BAR_TAG),
    )
}
