package io.github.excusemi.pulsesquared

import android.content.Context
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.WatchList
import io.github.excusemi.pulsesquared.plugins.ui.PluginScreenState
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

@HiltViewModel
class AppNavigationViewModel @Inject constructor(
    screenState: AppScreenState,
    private val sessionManager: SessionManager,
    val repository: GShockRepository,
    val companionDeviceCoordinator: CompanionDeviceCoordinator,
    val pluginScreenState: PluginScreenState,
    @param:ApplicationContext private val appContext: Context,
) : ViewModel() {
    val state = screenState.state
    val sessionState = sessionManager.sessionState

    /** The connected watch keeps its link through the inactivity timeout ("Keep connected in background"). */
    fun keepsLink(): Boolean = sessionManager.keepsLinkNow()

    /** The inactivity timeout: the shown watch only ([SessionManager.disconnectShown]). */
    fun disconnectShown() = sessionManager.disconnectShown()

    /** The user left the entry screen (e.g. unlocked the cover). */
    fun showMainNavigation() {
        sessionManager.activeSession?.enterMainNavigation()
    }

    /** The watch list from the connected screens; the link stays up. */
    fun openWatchList() = WatchList.show()

    /** Back from the watch list. Closing it never dials a watch (the opened one may connect when it asks). */
    fun closeWatchList() {
        WatchList.hide()
    }
}
