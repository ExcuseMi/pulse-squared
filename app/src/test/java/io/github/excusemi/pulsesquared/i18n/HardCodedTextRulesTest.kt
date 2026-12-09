package io.github.excusemi.pulsesquared.i18n

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the hard-coded text check finds and what it lets pass. */
class HardCodedTextRulesTest {
    private fun n(code: String) = HardCodedTextTest.count(code)

    @Test fun findsTextsOnScreens() {
        assertEquals(1, n("""Text("Hello there")"""))
        assertEquals(1, n("Text(\n    \"Two lines\",\n)"))
        assertEquals(1, n("""SwScreen("App settings", onBack = onBack)"""))
        assertEquals(1, n("""Icon(Icons.Filled.Add, contentDescription = "More")"""))
        assertEquals(2, n("""RowText("Distance", subtitle = "Pace per km")"""))
        assertEquals(1, n("""SectionLabel("${'$'}n on the watch")"""))
    }

    @Test fun letsResourcesCommentsAndNonWordsPass() {
        assertEquals(0, n("""Text(stringResource(R.string.ok))"""))
        assertEquals(0, n("""Text("%02d:%02d".format(h, m))"""))
        assertEquals(0, n("""Text("${'$'}value")"""))
        assertEquals(0, n("""// Text("old")"""))
        assertEquals(0, n("/** Text(\"In a doc\") */"))
        assertEquals(0, n("""Text("Pulse Squared") // same in every language"""))
        assertEquals(0, n("""Modifier.testTag("saving")"""))
    }
}
