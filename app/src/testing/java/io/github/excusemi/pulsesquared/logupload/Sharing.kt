package io.github.excusemi.pulsesquared.logupload

/**
 * Settings > Troubleshooting: the three switches (share the app log, share watch data, Remote help), all off until the
 * person turns one on, each after a dialog that says what it sends. Pure.
 */
data class SharingState(val log: Boolean, val data: Boolean, val remote: Boolean) {
    val any: Boolean get() = log || data || remote

    /** The Support ID (the server's folder for this install) only while something is shared: before, nothing is filed under it. */
    fun supportId(deviceId: String): String? = deviceId.takeIf { any && it.isNotBlank() }

    /** The 30 minute upload job runs while the log or the watch data is shared. */
    val uploads: Boolean get() = log || data
}

/** Where uploads go: the server built into the app, or the hidden Advanced override (an address with its own token). Pure. */
object UploadServer {
    /**
     * The address and token in use. An override address takes its own token (blank: not set up), so the built-in token
     * never goes to another server; without one the built-in pair is used.
     */
    fun pick(overrideAddress: String, overrideToken: String, builtInAddress: String, builtInToken: String): Pair<String, String> =
        if (overrideAddress.isNotBlank()) overrideAddress.trim() to overrideToken.trim() else builtInAddress.trim() to builtInToken.trim()

    /**
     * The one-time copy of a build's built-in server into the entered settings, so the entered pair keeps working in a
     * later build without one: the pair to save when nothing is entered (address and token both blank) and the build
     * has both a built-in address and token; else null (nothing to copy, an entered value is never replaced).
     */
    fun carryOver(enteredAddress: String, enteredToken: String, builtInAddress: String, builtInToken: String): Pair<String, String>? =
        if (enteredAddress.isNotBlank() || enteredToken.isNotBlank() || builtInAddress.isBlank() || builtInToken.isBlank()) null
        else builtInAddress.trim() to builtInToken.trim()

    /** A header value as the server indexes it (app version, watch model): plain characters, at most 64. */
    fun headerValue(s: String): String = s.replace(Regex("""[^A-Za-z0-9 ._()+/-]"""), "").trim().take(64)
}
