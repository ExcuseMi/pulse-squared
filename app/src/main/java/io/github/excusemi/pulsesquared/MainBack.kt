package io.github.excusemi.pulsesquared

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

/** True when Back on [route] opens the watch list: on the Today tab (the start tab), where Back used to close the app. */
internal fun backOpensWatchList(route: String?): Boolean = route == null || route == Screens.Today.route

/** Back on the Today tab opens the watch list; on any other tab the navigation goes back to Today as before. */
@Composable
internal fun TodayTabBack(route: String?, onOpenWatchList: () -> Unit) {
    BackHandler(enabled = backOpensWatchList(route), onBack = onOpenWatchList)
}
