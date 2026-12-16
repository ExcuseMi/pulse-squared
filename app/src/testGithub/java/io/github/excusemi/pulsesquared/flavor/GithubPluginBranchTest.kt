package io.github.excusemi.pulsesquared.flavor

import org.junit.Assert.assertEquals
import org.junit.Test

/** The github build reads the official plugin repository's "main" branch. */
class GithubPluginBranchTest {
    @Test fun readsItsBranch() {
        assertEquals("main", Flavor.pluginBranch)
    }
}
