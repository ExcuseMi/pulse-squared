package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingScreen
import org.junit.Test

/** The github build without support tools: Troubleshooting has the App log only, Activity no Technical log filter. */
class GithubSupportScreenshotTest : ScreenshotTest() {
    @Test fun troubleshootingLight() = snap("github_troubleshooting", false) { TroubleshootingScreen(onBack = {}, onOpenAppLog = {}) }
    @Test fun activityChipsLight() = snap("github_activity", false) { ActivityContent(emptyList()) }
}
