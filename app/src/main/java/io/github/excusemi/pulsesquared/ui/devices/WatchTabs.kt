package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.watchvalues.WatchCaps
import org.avmedia.gshockapi.driver.Keys

/** Which main tabs a watch gets, by what it can do. */
object WatchTabs {
    /**
     * Whether the watch named [name] keeps health data (its LifeLog: steps, heart rate, sleep): Today, Workouts and
     * Sleep show only then. A name not known yet (no watch so far) keeps them.
     */
    fun hasHealth(name: String): Boolean = name.isBlank() || WatchCaps.has(Keys.LIFELOG, name)
}
