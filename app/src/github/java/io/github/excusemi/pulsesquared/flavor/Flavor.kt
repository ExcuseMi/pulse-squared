package io.github.excusemi.pulsesquared.flavor

/** The public build from GitHub releases: no support tools (log upload, remote help); the updater reads those releases. */
object Flavor {
    /** Log upload, remote help and the move-in card; [NoSupport] where the build has none. */
    val support: SupportTools = NoSupport

    /** The built-in updater. */
    val updates: AppUpdates = io.github.excusemi.pulsesquared.update.SelfUpdates

    /** The phone's sensing: Google Play services (app/src/gms). */
    val sensing: io.github.excusemi.pulsesquared.phoneevents.PhoneSensing = io.github.excusemi.pulsesquared.phoneevents.GmsSensing

    /** No watch definitions channel: the bundled set. */
    val definitionsUrl: String? = null

    /** The official plugin repository's branch: the stable one ("main"). */
    val pluginBranch: String = io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.STABLE_BRANCH

    /** A LifeLog or workout transfer ends with the full close, its data channels off ([io.github.excusemi.pulsesquared.session.TransferEnding]). Not in the public builds: tried in testing first. */
    const val FULL_TRANSFER_CLOSE = false

    /**
     * The wake-up alarm buzzes the watch as rings like a call ([io.github.excusemi.pulsesquared.wakeup.WakeUpRings]), and the kept
     * messages go back to the watch's list after it. Off until the testing build has proven it for some mornings: the short buzzes of before.
     */
    const val WAKE_UP_RINGS = false

    const val NAME = "github"
}
