package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.runtime.staticCompositionLocalOf

val LocalWatchFeatureManager = staticCompositionLocalOf<IWatchFeatureManager> {
    error("No WatchFeatureManager provided")
}
