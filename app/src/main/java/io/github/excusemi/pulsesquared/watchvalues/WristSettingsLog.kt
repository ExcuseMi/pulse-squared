package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.watchhealth.logWord
import org.avmedia.gshockapi.io.SettingWriteResult

/**
 * The wrist side, wear detection and the energy unit: each read that shows a value (the first of each watch, then each
 * change) and each write is one App log line, so a log shows what the watch kept.
 */
object WristSettingsLog {
    val KEYS: Set<String> = setOf("wrist_side", "wear_detection", "energy_unit")

    private val last = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** The lines a read of [values] (registry key to value) adds for [watch]; remembers what it logged. */
    fun lines(watch: String, values: Map<String, Any?>): List<String> = KEYS.mapNotNull { k ->
        val v = values[k] ?: return@mapNotNull null
        if (last.put("$watch/$k", v) == v) null else "Settings: $k read $v [$watch]"
    }

    fun read(watch: String, values: Map<String, Any?>) = lines(watch, values).forEach { AppLog.log(LogSource.App, it) }

    fun written(key: String, value: Any, result: SettingWriteResult) {
        if (key !in KEYS) return
        AppLog.log(LogSource.App, line(key, value, result))
    }

    /** The App log line of a write of [key]: "refused" when the watch refused it, else "written". */
    fun line(key: String, value: Any, result: SettingWriteResult): String =
        "Settings: $key = $value ${result.logWord()}: $result"
}
