package io.github.excusemi.pulsesquared.routines

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R

/**
 * A routine's name as shown. The routines the app made (light, face, hourly signal, step reminder, sound, heart rate)
 * keep the name it gave them in the language of that day; they show in the reader's language. A name the person typed
 * shows as typed. The stored name is not changed.
 */
object RoutineNames {
    /** The names the app gives its routines, in every language it has, and the string each shows as now. */
    private val MADE: Map<String, Int> = mapOf(
        "Watch light" to R.string.wr_light_name, "Horlogelicht" to R.string.wr_light_name,
        "Watch face" to R.string.wr_face_name, "Wijzerplaat" to R.string.wr_face_name,
        "Hourly signal" to R.string.wr_hourly_name, "Uursignaal" to R.string.wr_hourly_name,
        "Step reminder" to R.string.wr_step_name, "Beweegherinnering" to R.string.wr_step_name,
        "Watch sound" to R.string.wr_sound_name, "Horlogegeluid" to R.string.wr_sound_name,
        "Heart rate sensor" to R.string.wr_hr_name, "Hartslagsensor" to R.string.wr_hr_name,
    )

    fun shown(r: WhileRoutine, res: Resources): String = shown(r.name, res)

    /** [name] in the reader's language when it is one the app gives, else as typed. */
    fun shown(name: String, res: Resources): String = MADE[name]?.let(res::getString) ?: name
}
