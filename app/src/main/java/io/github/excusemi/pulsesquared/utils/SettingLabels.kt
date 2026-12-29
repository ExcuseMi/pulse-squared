package io.github.excusemi.pulsesquared.utils

/**
 * What a key of the settings store is about, for the log ([io.github.excusemi.pulsesquared.log.CpuLine]). A key can hold
 * a watch's id, an account's or a plugin's own name, so only the words of this list are ever given, never the key.
 */
object SettingLabels {
    const val OTHER = "other settings"

    /** A key begins with one of these; the first that fits counts. */
    private val KNOWN = listOf(
        "auto_face." to "watch face", "while.state" to "setting routines", "while." to "routine lists", "provider_facts" to "facts", "trig.fired" to "triggers",
        "worn.marks" to "worn", "awake." to "phone use", "sleep.keep" to "sleep", "health_bg_" to "health reads", "health.last_read" to "health reads",
        "hr_sensor" to "heart rate sensor", "health.signals" to "health signals", "SyncsToday" to "sync counts", "app.lastSync" to "last sync", "sync" to "last sync",
        "last_seen" to "last seen", "link_outages" to "link outages", "link_away" to "link outages", "lastTime" to "time syncs", "lastClockSet_" to "time syncs", "almanac" to "almanac",
        "battery" to "battery", "temperature_history" to "temperature", "watch_notifications." to "watch notifications", "phone_notifications." to "phone notifications",
        "dnd_vibrate." to "Do Not Disturb", "content." to "watch content", "wake_watch." to "watch alarms", "quiet_night" to "quiet night", "settings." to "waiting settings",
        "email." to "email", "ntfy." to "ntfy", "tide." to "tide", "surf" to "surf", "home.snapshot." to "watch page", "watch.kept." to "watch page",
        "log_upload" to "log upload", "watch_data" to "watch data upload", "remote_help" to "Remote help",
        "plugins.values" to "plugin values", "plugins." to "plugin switches", "ha." to "Home Assistant", "plugin.home_assistant_mqtt." to "Home Assistant",
        "plugin.health_connect." to "Health Connect", "plugin.workout_routes." to "workout routes", "plugin.jsruntime.calendar." to "calendar links", "plugin.jsruntime." to "JS plugins",
        "plugin.tasker." to "Tasker", "plugin.trmnl." to "TRMNL", "plugin." to "plugins",
    )

    /** The label of [key]; one of a watch's own store ("<watch>/<key>") by the part after the watch. */
    fun of(key: String): String {
        val name = if (key.startsWith("plugin")) key else key.substringAfter('/')
        return KNOWN.firstOrNull { name.startsWith(it.first) }?.second ?: OTHER
    }
}
