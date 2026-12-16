package io.github.excusemi.pulsesquared.plugin.jsruntime

/** Why Remote help could not restore a secret of the runtime (an ICS link's address, a JS plugin's secret setting): codes the app words. */
object SecretRefusal {
    const val RUNTIME_OFF = "runtime_off"
    const val CALENDARS_OFF = "calendars_off"
    const val NOT_HTTPS = "not_https"
    const val NO_LINK = "no_link"
    const val NO_PLUGIN = "no_plugin"
    const val NO_MANIFEST = "no_manifest"
    const val NO_SETTING = "no_setting"
    const val NOT_SECRET = "not_secret"
    const val PER_WATCH = "per_watch"
    const val BAD_VALUE = "bad_value"
}
