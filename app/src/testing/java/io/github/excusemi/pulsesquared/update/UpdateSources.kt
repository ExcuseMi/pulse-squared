package io.github.excusemi.pulsesquared.update

/**
 * The testing build's update source: the rolling pre-release [GitHubReleaseSource.TESTING_TAG] of the app's repository
 * ([GitHubReleaseSource.testing]); no setting, a channel saved by an older build is not read.
 */
object UpdateSources {
    /** "Switch to stable" ([StableSwitch]), with the update rows of Settings > About. */
    @androidx.compose.runtime.Composable
    fun moreRows(): List<@androidx.compose.runtime.Composable () -> Unit> = stableSwitchRows()

    /** The source is fixed: no channel row in Settings > About. */
    const val CHANNEL_SETTING = false

    /** Betas come often: the automatic checks and downloads wait for Wi-Fi (an unmetered network); "Check now" runs on any. */
    const val WIFI_ONLY = true

    val defaultChannel: String get() = GitHubReleaseSource.tagUrl(GitHubReleaseSource.REPO, GitHubReleaseSource.TESTING_TAG)

    fun source(@Suppress("UNUSED_PARAMETER") channelUrl: String): UpdateSource = GitHubReleaseSource.testing()
}
