package io.github.excusemi.pulsesquared.flavor

import org.junit.Assert.assertEquals
import org.junit.Test

/** The testing build reads the official plugin repository's "testing" branch. */
class TestingPluginBranchTest {
    @Test fun readsItsBranch() {
        assertEquals("testing", Flavor.pluginBranch)
    }
}
