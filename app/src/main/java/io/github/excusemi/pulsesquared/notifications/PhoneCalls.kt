package io.github.excusemi.pulsesquared.notifications

/** The phone's call state as Android's PHONE_STATE broadcast says it: of all calls together, whatever the SIM. */
enum class PhoneState {
    IDLE, RINGING, OFFHOOK;

    companion object {
        /** Android's EXTRA_STATE ("IDLE", "RINGING", "OFFHOOK"); null for anything else. */
        fun of(extra: String?): PhoneState? = entries.firstOrNull { it.name == extra }
    }
}

/**
 * The ringing call, told by the phone's state. Android says RINGING twice, without the number and with it (only with the
 * call log permission), in any order: one call. Any other state is the end of the ringing. Android-free, in memory only.
 */
class PhoneCallTracker(private val clock: () -> Long = System::currentTimeMillis) {
    /** One ringing call. [afterIdle]: no other call was going on when it began to ring. */
    class Call(val at: Long, val afterIdle: Boolean) {
        /** The caller's number; null: not known (yet), hidden, or not allowed. Never in a log. */
        @Volatile var number: String? = null
            internal set
        /** Handed to the routines: once. */
        @Volatile var taken = false
            internal set
    }

    sealed interface Step {
        /** The phone began to ring. */
        data class Rings(val call: Call) : Step
        /** The number of a ringing call the routines did not get yet. */
        data class Number(val call: Call) : Step
        /** The ringing ended, [how] in the App log's words. */
        data class Over(val call: Call, val how: String) : Step
        /** Nothing new. */
        data object None : Step
    }

    /** The state before the ringing. */
    private var before = PhoneState.IDLE

    /** The call that rings now. */
    @Volatile var ringing: Call? = null
        private set

    /** A call rings or is going on. */
    val inCall: Boolean @Synchronized get() = ringing != null || before == PhoneState.OFFHOOK

    @Synchronized fun on(state: PhoneState, number: String?): Step {
        val known = number?.takeIf { it.isNotBlank() }
        val now = ringing
        if (state != PhoneState.RINGING) {
            ringing = null
            val alone = before == PhoneState.IDLE
            before = state
            return now?.let { Step.Over(it, how(alone, state)) } ?: Step.None
        }
        if (now == null) return Step.Rings(Call(clock(), before == PhoneState.IDLE).also { it.number = known; ringing = it })
        if (now.number != null || known == null) return Step.None
        now.number = known
        return if (now.taken) Step.None else Step.Number(now)
    }

    /** Whether [call] still rings and the routines did not get it. */
    @Synchronized fun open(call: Call): Boolean = ringing === call && !call.taken

    /** [call] goes to the routines now: true once, and only while it rings. */
    @Synchronized fun take(call: Call): Boolean = open(call).also { if (it) call.taken = true }

    /** With another call going on ([alone] false), Android goes back to OFFHOOK whether the second was answered or not. */
    private fun how(alone: Boolean, state: PhoneState): String = when {
        state == PhoneState.IDLE -> "ended"
        alone -> "answered"
        else -> "answered or ended"
    }
}

/**
 * The phone app's ringing notifications while the phone's state should tell the call: one the state says nothing of is
 * handed to the routines itself after a short wait, so no call is lost, and none is told twice. Android-free, in memory only.
 */
class UntoldCalls {
    private enum class Of { WAITS, TOLD, HANDED }
    private val calls = HashMap<String, Of>()

    /** [key] rings; [told]: the phone's state tells a ringing call now. True once: wait, then ask [due]. */
    @Synchronized fun posted(key: String, told: Boolean): Boolean {
        val now = calls[key]
        if (told && now != Of.HANDED) calls[key] = Of.TOLD
        if (told || now != null) return false
        calls[key] = Of.WAITS
        return true
    }

    /** The phone's state says it rings: what waited is told. */
    @Synchronized fun told() { calls.keys.filter { calls[it] == Of.WAITS }.forEach { calls[it] = Of.TOLD } }

    /** The wait is over: true when [key] still rings untold. It is handed to the routines now. */
    @Synchronized fun due(key: String): Boolean = (calls[key] == Of.WAITS).also { if (it) calls[key] = Of.HANDED }

    /** A call that rings was handed to the routines by its notification: the phone's state, late, does not tell it again. */
    val handed: Boolean @Synchronized get() = Of.HANDED in calls.values

    /** [key] is gone or no longer rings. */
    @Synchronized fun over(key: String) { calls.remove(key) }

    /** Nothing is followed any more. */
    @Synchronized fun clear() = calls.clear()
}

/** What the phone state cannot say by itself. Pure. */
object PhoneCallRules {
    /**
     * Whether the ringing call is the phone's own: a chat app's call (WhatsApp) sets the phone's state too, but Android
     * gives no number with it. [afterIdle]: no other call was going on; [managed]: a call of the phone's own is there,
     * ringing or not (TelecomManager.isInManagedCall); [simRings]: a SIM rings (Android 12; null: not known);
     * [dialerRings]: the phone app shows a ringing call.
     */
    fun isPhoneCall(number: String?, afterIdle: Boolean, managed: Boolean?, simRings: Boolean?, dialerRings: Boolean): Boolean = when {
        dialerRings || simRings == true -> true
        afterIdle && managed == false -> false
        number != null -> true
        else -> afterIdle && managed == true
    }

    /**
     * Whether a notification of the phone app is the call itself, which the phone state tells already: a ringing one, one
     * of a call going on ([inCall]), or one without a category while a call the routines got rings ([ringing]: a dialer
     * that does not label it). A missed call or voicemail is not.
     */
    fun isTheCall(state: CallState, category: String?, ringing: Boolean, inCall: Boolean): Boolean = when (state) {
        CallState.RINGING -> true
        CallState.NOT_RINGING -> inCall
        CallState.NONE -> ringing && category == null
    }

    /** Whether a notification of the phone app in [state] is a call that goes on: it was [answered] just now, or Android gives it a call type. */
    fun goingOn(state: CallState, callType: Int, answered: Boolean): Boolean =
        state == CallState.NOT_RINGING && (answered || callType != PhoneNotificationPolicy.CALL_TYPE_UNKNOWN)

    /** Who calls: the [contact]'s name, else the name the phone app shows, else the number, else what it shows ("Private number"); null: not known. */
    fun caller(contact: String?, dialer: String?, number: String?): String? {
        val shown = dialer?.let(Names::display)?.takeIf { it.isNotEmpty() }
        return contact?.let(Names::display)?.takeIf { it.isNotEmpty() } ?: shown?.takeUnless(CallerName::isNumber) ?: number ?: shown
    }

    /** The App log's line of a call handed to the routines: where the name came from and what is not allowed, never who. */
    fun ringLine(contact: Boolean, dialer: Boolean, number: Boolean, missing: List<String>): String =
        "Phone call ringing (phone state): to the routines on an incoming call, with " + when {
            contact -> "the contact's name"
            dialer -> "the phone app's name"
            number -> "the number"
            else -> "no name or number"
        } + if (missing.isEmpty()) "" else "; not allowed: ${missing.joinToString()}"
}
