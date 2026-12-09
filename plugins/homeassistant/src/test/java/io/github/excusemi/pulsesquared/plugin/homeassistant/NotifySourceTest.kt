package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.SourceSpec
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Home Assistant's notify is one declared source, `notify`, with the defaults of before (When Always, waits for the
 * watch until its deadline), named in the app's language; its messages still come as notificationReceived (the fact,
 * then the source's settings in the app).
 */
class NotifySourceTest {
    @Test fun oneSourceNotifyWithTheDefaultsOfBefore() {
        val s = HomeAssistantPlugin().provides!!.sources.single()
        assertEquals(HomeAssistantPlugin.SOURCE_NOTIFY, s.id)
        assertEquals(listOf("Notifications", SourceSpec.WHEN_ALWAYS, SourceSpec.WAIT_UNTIL_DEADLINE, false), listOf(s.name, s.defaultWhen, s.defaultWait, s.urgent))
        assertEquals("Meldingen", HomeAssistantPlugin.notifySource(HaTexts.NL).name)
    }
}
