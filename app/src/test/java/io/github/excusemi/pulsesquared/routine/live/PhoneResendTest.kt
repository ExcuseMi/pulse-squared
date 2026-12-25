package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.notifications.Who
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.StepCall
import org.junit.Assert.assertEquals
import org.junit.Test

/** A notification sent again on a new link looks as its routine's forward step says. */
class PhoneResendTest {
    private val pkg = "org.example.chat"

    private fun routine(id: String, appName: String?, pattern: String = "normal", on: Boolean = true) = Routine(id, on = on,
        trigger = Call(B.NOTIFICATION, mapOf(B.APPS to Arg.Refs(listOf(Ref("app", pkg, "Chat"))))),
        steps = listOf(StepCall("s1", Call(B.FORWARD, buildMap { put(B.PATTERN, Arg.Scalar(pattern)); appName?.let { put(B.APP_NAME, Arg.Scalar(it)) } }))))

    private fun resend(vararg r: Routine) = PhoneRoutines.resend(r.toList(), "w1", pkg, Who.NONE) { mapOf("list" to 0, "normal" to 1, "urgent" to 3).getValue(it) }

    @Test fun theAppNameIsOffUntilTheStepSaysSo() {
        assertEquals(PhoneRoutines.Resend(null), resend(routine("a", null)))
        assertEquals(PhoneRoutines.Resend(null, appName = true), resend(routine("a", "true")))
        assertEquals(PhoneRoutines.Resend(null), resend(routine("a", "false")))
    }

    /** Two routines forward it: the strongest pattern is what the watch got, the first of equals. */
    @Test fun ofTwoRoutinesTheOneSentDecides() {
        assertEquals(true, resend(routine("a", "true"), routine("b", null)).appName)
        assertEquals(false, resend(routine("a", null), routine("b", "true")).appName)
        assertEquals(true, resend(routine("a", null, on = false), routine("b", "true")).appName)
        assertEquals(true, resend(routine("a", null), routine("b", "true", "urgent")).appName)
        assertEquals(false, resend(routine("a", "true", "list"), routine("b", null)).appName)
    }

    @Test fun silentOnlyWhenAllAreAndNoneWithoutARoutine() {
        assertEquals(PhoneRoutines.Resend(null, silent = true), resend(routine("a", null, "list")))
        assertEquals(PhoneRoutines.Resend(null), resend(routine("a", null, "list"), routine("b", null)))
        assertEquals(PhoneRoutines.Resend(PhoneRoutines.NO_ROUTINE), resend())
    }
}
