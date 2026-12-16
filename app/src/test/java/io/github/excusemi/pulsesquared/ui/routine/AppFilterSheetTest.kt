package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Closing an app chip's filter sheet without OK keeps what was set. */
class AppFilterSheetTest {
    private val chip = Ref(RefKinds.APP, "com.example.chat", "Chat")

    @Test fun closingKeepsAddedPerson() {
        val saved = filterOnClose(chip, AppFilter(people = listOf("Sam")))!!
        assertEquals(listOf("Sam"), PhoneRoutines.filterOf(saved).people)
    }

    @Test fun closingUnchangedSavesNothing() {
        assertNull(filterOnClose(chip, AppFilter()))
        val withSam = PhoneRoutines.withFilter(chip, AppFilter(people = listOf("Sam")))
        assertNull(filterOnClose(withSam, PhoneRoutines.filterOf(withSam)))
    }
}
