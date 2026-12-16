package io.github.excusemi.pulsesquared.flavor

/** The public build from GitHub releases: no support tools (log upload, remote help); the updater reads those releases. */
object Flavor {
    /** Log upload, remote help and the move-in card; [NoSupport] where the build has none. */
    val support: SupportTools = NoSupport

    /** The built-in updater. */
    val updates: AppUpdates = io.github.excusemi.pulsesquared.update.SelfUpdates

    /** The phone's sensing: Google Play services (app/src/gms). */
    val sensing: io.github.excusemi.pulsesquared.phoneevents.PhoneSensing = io.github.excusemi.pulsesquared.phoneevents.GmsSensing

    /** The watch definitions channel (signed with the official key). */
    val definitionsUrl: String = io.github.excusemi.pulsesquared.catalog.DefinitionsUpdate.URL

    /** The official plugin repository's branch: the stable one ("main"). */
    val pluginBranch: String = io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.STABLE_BRANCH

    const val NAME = "github"
}
