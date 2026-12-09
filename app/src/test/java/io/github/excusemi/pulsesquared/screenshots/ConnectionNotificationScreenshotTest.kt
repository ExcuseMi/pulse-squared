package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.session.CompanionPresence
import io.github.excusemi.pulsesquared.session.LinkHolders
import io.github.excusemi.pulsesquared.ui.settings.ConnectionNotificationContent
import org.junit.Test

/** About > Troubleshooting: off with presence (the default) and the fallback without presence. */
class ConnectionNotificationScreenshotTest : ScreenshotTest() {
    private val off = LinkHolders.settingReason(false, listOf(CompanionPresence.Available), 35)
    private val fallback = LinkHolders.settingReason(false, listOf(CompanionPresence.Unavailable(CompanionPresence.Why.NOT_ASSOCIATED)), 35)

    @Test fun offLight() = snap("connection_notification_off", false) { ConnectionNotificationContent(false, false, off, {}, {}) }
    @Test fun offDark() = snap("connection_notification_off", true) { ConnectionNotificationContent(false, false, off, {}, {}) }
    @Test fun fallbackLight() = snap("connection_notification_fallback", false) { ConnectionNotificationContent(false, true, fallback, {}, {}) }
}
