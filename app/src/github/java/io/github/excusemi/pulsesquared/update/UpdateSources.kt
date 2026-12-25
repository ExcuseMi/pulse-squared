package io.github.excusemi.pulsesquared.update

/** The github build's update source: the latest release of the app's repository ([GitHubReleaseSource]); no setting. */
object UpdateSources {
    /** No other update rows in this build. */
    @androidx.compose.runtime.Composable
    fun moreRows(): List<@androidx.compose.runtime.Composable () -> Unit> = emptyList()

    /** The source is fixed: no channel row in Settings > About. */
    const val CHANNEL_SETTING = false

    /** The stable release checks and downloads on any network. */
    const val WIFI_ONLY = false

    val defaultChannel: String get() = GitHubReleaseSource.LATEST_URL

    fun source(@Suppress("UNUSED_PARAMETER") channelUrl: String): UpdateSource = GitHubReleaseSource()
}
