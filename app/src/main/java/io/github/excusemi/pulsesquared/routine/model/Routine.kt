package io.github.excusemi.pulsesquared.routine.model

import java.security.SecureRandom

/**
 * A routine: when [trigger] happens and every one of [conditions] holds, [steps] run in order. Everything that can
 * message the watch is one. [name]: the person's own, null for the trigger's sentence. [on]: off keeps everything.
 * [watch]: [ALL] or one watch's key. [otherwise]: what a condition that does not hold does (null: the trigger's
 * default). [origin]: the suggestion it was made from ("<provider>/<id>"). [summary]: its sentence when it was last
 * saved, shown while its provider is gone.
 */
data class Routine(
    val id: String,
    val name: String? = null,
    val on: Boolean = false,
    val watch: String = ALL,
    val trigger: Call,
    val conditions: List<ConditionCall> = emptyList(),
    val otherwise: Otherwise? = null,
    val steps: List<StepCall> = emptyList(),
    val origin: String? = null,
    val summary: String = "",
) {
    fun isFor(w: String): Boolean = watch == ALL || watch == w

    companion object {
        const val ALL = "all"
    }
}

/** A declared trigger, condition or step ("<provider>/<id>": "js:weather/precipitation") with its arguments. */
data class Call(val key: String, val args: Map<String, Arg> = emptyMap()) {
    val provider: String get() = key.substringBeforeLast('/', "")
    val id: String get() = key.substringAfterLast('/')

    fun arg(id: String): Arg? = args[id]
    fun with(id: String, a: Arg?): Call = copy(args = if (a == null) args - id else args + (id to a))
}

/** One condition of a routine; [not]: the routine goes on when it does not hold. */
data class ConditionCall(val call: Call, val not: Boolean = false)

/** One step; [id] is stable within its routine (run records point at it). [stopOnFail]: a failure ends the run. */
data class StepCall(val id: String, val call: Call, val stopOnFail: Boolean = false)

/** What a routine does when one of its conditions does not hold at the trigger. */
sealed interface Otherwise {
    /** The run ends there, recorded with the condition that held it back. */
    data object Skip : Otherwise

    /** The occurrence waits for the conditions until its deadline, or [maxMinutes] when that comes first (null: none). */
    data class Wait(val maxMinutes: Int? = null) : Otherwise
}

/** An argument's value. Stored as a JSON string, array of strings, or array of reference objects. */
sealed interface Arg {
    /** A number, a time "HH:MM", a duration in minutes, a text, or a switch ("true"/"false"). */
    data class Scalar(val v: String) : Arg

    /** Option ids of a static enum, or several durations ("0", "10"). */
    data class Ids(val v: List<String>) : Arg

    /** Things that can vanish: calendars, places, apps, ntfy topics, dynamic options. */
    data class Refs(val v: List<Ref>) : Arg

    val texts: List<String>
        get() = when (this) {
            is Scalar -> listOf(v)
            is Ids -> v
            is Refs -> v.map { it.id }
        }
}

/**
 * A reference to something outside the routine: [kind] (calendar, place, app, ntfy, option:<provider>/<param>), its
 * [id], and a [label] snapshot shown while it is gone (and used to match it on import). [opts]: settings that belong
 * to the chip (an app's people, groups and words filter).
 */
data class Ref(val kind: String, val id: String, val label: String, val opts: Map<String, String> = emptyMap())

/** New routine and run ids: a letter and random base32, never reused. */
object RoutineIds {
    private const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"
    private val random = SecureRandom()

    fun routine(): String = "r" + random(10)
    fun run(): String = "n" + random(8)
    fun step(taken: Collection<String>): String = generateSequence(1) { it + 1 }.map { "s$it" }.first { it !in taken }

    private fun random(n: Int) = buildString { repeat(n) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    val ID = Regex("[a-z0-9_-]{1,40}")
}
