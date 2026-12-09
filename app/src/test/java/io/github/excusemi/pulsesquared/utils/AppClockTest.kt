package io.github.excusemi.pulsesquared.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class AppClockTest {
    @Test fun automaticFollowsThePhoneAndAFixedChoiceDoesNot() {
        for (phone in listOf(true, false)) {
            assertEquals(phone, AppClock.hour24(AppClock.Choice.AUTO) { phone })
            assertEquals(false, AppClock.hour24(AppClock.Choice.H12) { phone })
            assertEquals(true, AppClock.hour24(AppClock.Choice.H24) { phone })
        }
    }
}
