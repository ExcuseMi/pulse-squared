package io.github.excusemi.pulsesquared.plugin.jsruntime

/** A plugin's secret setting values, masked out of every text the runtime logs or shows (log lines, run records, errors). */
object Secrets {
    const val MARK = "•••"

    fun mask(text: String, secrets: Collection<String>): String =
        secrets.filter { it.isNotEmpty() }.sortedByDescending { it.length }.fold(text) { t, s -> t.replace(s, MARK) }
}
