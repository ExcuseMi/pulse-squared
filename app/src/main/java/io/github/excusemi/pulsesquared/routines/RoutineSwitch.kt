package io.github.excusemi.pulsesquared.routines

/**
 * A routine turned off or on keeps everything of it: its conditions, cases, steps and name. Off: it is not checked and
 * does nothing; nothing is put back, as when it is removed, so the watch keeps what the routine last set. On: checked
 * at once as a new routine is (its last case forgotten, so a value changed by hand while it was off is set again). Pure.
 */
object RoutineSwitch {
    /** The state kept for a routine turned on: no case yet (the next check writes the case that holds), its last line kept. */
    fun freshState(s: WhileState): WhileState = s.copy(case = null, written = emptyMap(), rule = null)

    /** The App log line of a While routine ([label]) turned on or off; [written]: what it last set, which stays when off. */
    fun whileLine(label: String, on: Boolean, written: Map<String, String>): String =
        if (on) "$label turned on, its cases are checked now"
        else "$label turned off, nothing put back: " +
            (if (written.isEmpty()) "it had set nothing" else "what it last set stays (${SettingValue.group(written)})") + ", as when removed"

    /** The App log line of an event routine ([name], [id]) turned on or off: it holds nothing, so nothing is put back. */
    fun bindingLine(name: String, id: String, on: Boolean): String =
        if (on) "Routine \"$name\" ($id) turned on, runs at its next trigger"
        else "Routine \"$name\" ($id) turned off, nothing put back: what its steps set stays, as when removed"
}
