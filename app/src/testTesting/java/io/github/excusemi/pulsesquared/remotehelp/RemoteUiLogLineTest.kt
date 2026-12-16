package io.github.excusemi.pulsesquared.remotehelp

import io.github.excusemi.pulsesquared.log.UploadRedaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The App log names a node by its path, test tag and role: never its screen text (the person's language), never masked. */
class RemoteUiLogLineTest {
    @Test fun theLogLineHasTagAndRoleNotTheScreenText() {
        val n = UiNode(id = "0.1.1.4", text = "Plaats toevoegen", tag = "add_place", role = "Button", clickable = true)
        assertEquals("node 0/1/1/4 #add_place [Button]", n.logShort())
        assertFalse("Plaats" in n.logShort())
        assertEquals(n.logShort(), UploadRedaction.text(n.logShort()))
        // The answer keeps the dotted id and the text: the session addresses nodes by them.
        assertEquals("0.1.1.4 #add_place [Button] \"Plaats toevoegen\"", n.short())
    }

    @Test fun aNodeWithoutTagOrRoleIsItsPathAlone() {
        assertEquals("node 0/2", UiNode(id = "0.2", text = "Adres", editable = true).logShort())
    }
}
