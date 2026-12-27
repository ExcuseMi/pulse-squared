package io.github.excusemi.pulsesquared

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** True when Back on [route] leaves the app: on the Today tab (the start tab). */
internal fun backLeavesApp(route: String?): Boolean = route == null || route == Screens.Today.route

/**
 * Back on the Today tab puts the app in the background; the watch's link stays. On any other tab the navigation goes
 * back to Today. Since Android 12 the system does that itself for the app's first screen, with its back to home
 * animation as long as nothing here takes Back; before 12 ([sdk]) it would end the activity.
 */
@Composable
internal fun TodayTabBack(route: String?, sdk: Int = Build.VERSION.SDK_INT) {
    val activity = LocalContext.current as? Activity
    BackHandler(enabled = sdk < Build.VERSION_CODES.S && backLeavesApp(route)) { activity?.moveTaskToBack(true) }
}
