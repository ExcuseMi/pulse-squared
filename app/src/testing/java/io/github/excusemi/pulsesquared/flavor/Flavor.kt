package io.github.excusemi.pulsesquared.flavor

/**
 * The testing build (the beta flavor): the one testers and the developer install, from the GitHub pre-release
 * "testing". Log upload and remote help to a server entered in the app; all of its own code lives under app/src/testing/. The github folder holds an object of the same
 * name.
 */
object Flavor {
    /** Log upload, remote help and the move-in card; [NoSupport] where the build has none. */
    val support: SupportTools = TestingSupport

    /** The built-in updater. */
    val updates: AppUpdates = io.github.excusemi.pulsesquared.update.SelfUpdates

    /** The phone's sensing: Google Play services (app/src/gms). */
    val sensing: io.github.excusemi.pulsesquared.phoneevents.PhoneSensing = io.github.excusemi.pulsesquared.phoneevents.GmsSensing

    /**
     * The testing server: its watch definitions (the public builds read GitHub). Built in only with
     * pulsesquared.builtInServer (app/build.gradle); the published build has none and reads the public channel.
     */
    private val TESTING_SERVER = io.github.excusemi.pulsesquared.BuildConfig.BETA_SERVER
    val definitionsUrl: String = if (TESTING_SERVER.isBlank()) io.github.excusemi.pulsesquared.catalog.DefinitionsUpdate.URL
        else "$TESTING_SERVER/definitions/index.json"

    /** The official plugin repository's branch: "testing", ahead of the public builds' "main". */
    val pluginBranch: String = io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.TESTING_BRANCH

    const val NAME = "beta"
}
