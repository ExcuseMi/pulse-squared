package io.github.excusemi.pulsesquared.remotehelp

/**
 * What Remote help keeps back while the App log is not shared (Settings > Troubleshooting): Remote help alone gives
 * no App log lines, no watch frames with a place or the body profile, and no profile values. Pure.
 */
object RemotePrivacy {
    /** Frames with a place or the body profile: the home location (24), the cities (1E, 1F), the profile (45, 4F). */
    val PERSONAL_CODES: Set<Int> = setOf(0x24, 0x1E, 0x1F, 0x45, 0x4F)

    const val NOT_SHARED = "not given: the App log is not shared on this phone"

    /** Why log_tail does not answer, or null when it may. */
    fun logTailRefused(logShared: Boolean): String? = if (logShared) null else "the App log is not shared on this phone (Settings > Troubleshooting)"

    /** Whether a raw read of [request] that answered [frame] may be given as it is. */
    fun frameShown(request: ByteArray, frame: ByteArray?, logShared: Boolean): Boolean =
        logShared || (code(request) !in PERSONAL_CODES && (frame == null || code(frame) !in PERSONAL_CODES))

    /** Whether the value of catalog setting [id] may be in the state. */
    fun settingShown(id: String, logShared: Boolean): Boolean = logShared || !io.github.excusemi.pulsesquared.log.BodyValues.isBody(id)

    private fun code(b: ByteArray): Int? = b.firstOrNull()?.toInt()?.and(0xFF)
}
