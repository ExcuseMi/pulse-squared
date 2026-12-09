package io.github.excusemi.pulsesquared.pairing

import android.content.IntentSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Add a watch" asks Android's chooser for watches named CASIO; its answer stores and connects the chosen watch. */
class WatchAssociationTest {
    private class FakeChooser : CompanionChooser {
        val asked = mutableListOf<AssociationSpec>()
        override fun associate(spec: AssociationSpec, onChooser: (IntentSender) -> Unit, onError: (String) -> Unit) {
            asked += spec
            onError("no chooser in tests")
        }
    }

    @Test fun addLaunchesTheAssociationWithTheWatchFilter() {
        val fake = FakeChooser()
        val errors = mutableListOf<String>()
        WatchAssociation.start(fake, onChooser = {}, onError = { errors += it })
        assertEquals(listOf(AssociationSpec(WatchAssociation.NAME_PATTERN, singleDevice = true)), fake.asked)
        assertEquals(listOf("no chooser in tests"), errors)
    }

    @Test fun theFilterTakesCasioWatchesOnly() {
        listOf("CASIO GBX-H5600", "CASIO DW-H5600", "casio GW-B5600").forEach { assertTrue(it, WatchAssociation.matches(it)) }
        listOf("Pixel Buds", "CASIO", "My CASIO GBX-H5600", "").forEach { assertFalse(it, WatchAssociation.matches(it)) }
    }

    @Test fun aChosenWatchIsHandedOnToBeStoredAndConnected() {
        val paired = mutableListOf<Pair<String, String>>()
        var cancelled = 0
        assertTrue(AssociationResult.handle(true, "C5:93:12:34:56:24", "CASIO GBX-H5600", { a, n -> paired += a to n }, { cancelled++ }))
        assertEquals(listOf("C5:93:12:34:56:24" to "CASIO GBX-H5600"), paired)
        assertEquals(0, cancelled)
    }

    @Test fun aCancelEndsPairingAndAnAnswerWithoutAWatchWaitsForTheBond() {
        val paired = mutableListOf<Pair<String, String>>()
        var cancelled = 0
        assertFalse(AssociationResult.handle(false, "C5:93:12:34:56:24", "x", { a, n -> paired += a to n }, { cancelled++ }))
        assertFalse(AssociationResult.handle(true, null, null, { a, n -> paired += a to n }, { cancelled++ }))
        assertEquals(emptyList<Pair<String, String>>(), paired)
        assertEquals(1, cancelled)
    }
}
