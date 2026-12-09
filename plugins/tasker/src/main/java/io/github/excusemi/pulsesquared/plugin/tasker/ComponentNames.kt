package io.github.excusemi.pulsesquared.plugin.tasker

/**
 * The component names Tasker, MacroDroid and Automate keep in saved profiles: a rename breaks those profiles, so the
 * manifest declares every component under these names (RepoGuardTest).
 */
internal object ComponentNames {
    const val PACKAGE = "io.github.excusemi.pulsesquared.plugin.tasker"
    const val EVENT_SCREEN = "$PACKAGE.EditEventActivity"
    const val STATE_SCREEN = "$PACKAGE.EditStateActivity"
    const val ACTION_SCREEN = "$PACKAGE.EditActionActivity"
    const val FIRE_RECEIVER = "$PACKAGE.FireReceiver"
    const val QUERY_RECEIVER = "$PACKAGE.QueryReceiver"
}
