package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.ui.settings.AboutContent
import io.github.excusemi.pulsesquared.ui.settings.LicencesContent
import io.github.excusemi.pulsesquared.ui.settings.noticeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** About > Licences: the NOTICE inside the app, whole; About opens it. */
class LicencesScreenshotTest : ScreenshotTest() {
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun theNoticeIsThere() {
        val text = noticeText(context)
        for (s in listOf("Ivo Zivkov", "MIT License", "Nordic Semiconductor", "Eclipse Distribution License", "QuickJS", "Batoul Apps", "Open-Meteo", "SIL OPEN FONT LICENSE Version 1.1", "Google Play services location")) {
            assertTrue(s, s in text)
        }
    }

    @Test fun paragraphsWrapToTheScreen() {
        val t = "Title\n=====\nA line\nwrapped here.\n\n- one\n  more\n- two\n"
        assertEquals("Title A line wrapped here.\n\n- one more\n- two", io.github.excusemi.pulsesquared.ui.settings.NoticeText.reflow(t))
    }

    @Test fun light() = snap("licences", false) { LicencesContent(noticeText(context)) }

    @Test fun aboutOpensIt() {
        var opened = false
        snap("about_licences_row", false, before = { composeRule.onNodeWithTag("about-licences").performScrollTo().performClick() }) {
            AboutContent("0.1.1", "GShockAPI 1.9.0", onLicences = { opened = true })
        }
        assertTrue(opened)
    }
}
