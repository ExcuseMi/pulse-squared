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

    /** The watch definitions channel (signed with the official key). */
    val definitionsUrl: String = io.github.excusemi.pulsesquared.catalog.DefinitionsUpdate.URL

    /** The official plugin repository's branch: the stable one ("main"). */
    val pluginBranch: String = io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.STABLE_BRANCH

    const val NAME = "foss"
}
