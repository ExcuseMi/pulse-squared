package io.github.excusemi.pulsesquared.log

/**
 * A background health read names the new steps in its "Health: +N steps" line; the values read it starts right after
 * ([io.github.excusemi.pulsesquared.plugins.ValueCause.HEALTH_READ]) then leaves them out of its "Read: ..." line, so a
 * run lists the steps once. Set before the transfer is stored (which starts that values read), taken once. Android-free.
 */
object RecentStepsMark {
    @Volatile private var listed = false

    fun set(stepsListed: Boolean) { listed = stepsListed }

    /** True once after [set] with true: the Recent keys this values read leaves out. */
    @Synchronized
    fun take(): Set<String> = if (listed) { listed = false; setOf(STEPS_KEY) } else emptySet()

    const val STEPS_KEY = "health.steps_today"
}
