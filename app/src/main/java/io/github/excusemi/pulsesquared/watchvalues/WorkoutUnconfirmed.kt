package io.github.excusemi.pulsesquared.watchvalues

import org.avmedia.gshockapi.model.WorkoutUnits

/**
 * The library's list of likely workout units ([WorkoutUnits.UNCONFIRMED]) without the ones checked on the watch:
 * distance in km (also with miles set on the watch), pace and speed derived from it, cadence in steps per minute.
 * The one list the app shows and exports.
 */
object WorkoutUnconfirmed {
    val CONFIRMED: Set<String> = setOf("distance", "pace", "speed", "cadence")

    val UNITS: Map<String, String> = WorkoutUnits.UNCONFIRMED - CONFIRMED
}
