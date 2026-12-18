package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** OK in Rename stores only a changed name: the shown model name is never kept as an alias. */
class RenamedTest {
    @Test fun unchangedStoresNothing() {
        assertNull(renamed("GBX-H5600-1", "GBX-H5600-1"))
        assertNull(renamed("GBX-H5600-1", " GBX-H5600-1 "))
    }

    @Test fun aNewNameOrBlankIsStored() {
        assertEquals("Blue", renamed("GBX-H5600-1", "Blue"))
        // Blank: back to the watch's own name.
        assertEquals("", renamed("Blue", ""))
    }
}
