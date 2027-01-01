package io.github.excusemi.pulsesquared.flavor

/**
 * The foss build: free software only, for stores like IzzyOnDroid and for Obtainium. No support tools, no built-in
 * updater (the store updates it) and no Google Play services: the phone's position and places from Android itself.
 */
object Flavor {
    /** Log upload, remote help and the move-in card; [NoSupport] where the build has none. */
    val support: SupportTools = NoSupport

    /** No built-in updater: About says updates come from the store. */
    val updates: AppUpdates = io.github.excusemi.pulsesquared.update.StoreUpdates

    /** The phone's sensing: Android's LocationManager; no activity recognition or sleep detection. */
    val sensing: io.github.excusemi.pulsesquared.phoneevents.PhoneSensing = io.github.excusemi.pulsesquared.phoneevents.PlatformSensing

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

    const val NAME = "foss"
}
