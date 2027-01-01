package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.link.LinkSpeedHold

/**
 * The `read_speed` command: "old" makes every settings read ask for the short connection interval at once, as until
 * 0.1.525, so a fault seen on the watch can be told from the slower reads without another build; "default" is the
 * build's way (a single read asks for none). Kept over a restart of the app; off unless set. Testing builds only.
 */
object RemoteReadSpeed {
    const val KIND = "read_speed"
    private const val KEY = "remote.read_speed"
    const val DEFAULT = "default"
    const val OLD = "old"
    val CHOICES = listOf(DEFAULT, OLD)

    /** Takes [choice] for this process; false when it is none of [CHOICES]. */
    fun apply(choice: String?): Boolean {
        if (choice !in CHOICES) return false
        LinkSpeedHold.everyReadAsks = choice == OLD
        return true
    }

    fun now(): String = if (LinkSpeedHold.everyReadAsks) OLD else DEFAULT

    suspend fun set(context: Context, choice: String) {
        require(apply(choice)) { "takes ${CHOICES.joinToString()}" }
        LocalDataStorage.putAndWait(context, KEY, choice)
    }

    /** At the app's start: what Remote help set before. */
    fun install(context: Context) {
        val kept = runCatching { LocalDataStorage.get(context, KEY, DEFAULT) }.getOrNull()
        if (apply(kept) && kept == OLD) AppLog.log(LogSource.App, "Remote help: every settings read asks for the short connection interval, as before 0.1.526 (read_speed old)")
    }
}
