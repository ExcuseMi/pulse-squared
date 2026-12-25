package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.permissions.PermissionStatus
import io.github.excusemi.pulsesquared.ui.settings.PERMISSIONS_COUNT_TAG
import io.github.excusemi.pulsesquared.ui.settings.PERMISSIONS_NOTICE_TAG
import io.github.excusemi.pulsesquared.ui.settings.PermissionsContent
import io.github.excusemi.pulsesquared.ui.settings.PermissionsNotice
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** The Permissions page with the full-screen alarm missing, its App settings row, and Today's notice; EN and NL. */
class PermissionsScreenshotTest : ScreenshotTest() {
    private val rows = AppPermission.entries.filter { it != AppPermission.INSTALL_APPS }.map { p ->
        when (p) {
            AppPermission.FULL_SCREEN -> PermissionStatus(p, granted = false, needed = true)
            AppPermission.SMS, AppPermission.CALLS, AppPermission.CAMERA, AppPermission.BATTERY, AppPermission.BACKGROUND_LOCATION -> PermissionStatus(p, granted = false, needed = false)
            else -> PermissionStatus(p, granted = true, needed = true)
        }
    }
    private var allowed: AppPermission? = null
    private val page = @Composable { PermissionsContent(rows) { allowed = it } }
    private val notice = @Composable { TodayContent(TodayUi(), permissions = { PermissionsNotice(listOf(AppPermission.FULL_SCREEN)) {} }) }
    private val settings = @Composable { SettingsContent(SettingsUi(permissionsAttention = 1)) }

    @Test fun pageEnglish() {
        snap("permissions", false, content = page)
        composeRule.onNodeWithTag("perm-group:MISSING").assertExists()
        composeRule.onNodeWithTag("perm-state:MISSING", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("perm-allow:FULL_SCREEN", useUnmergedTree = true).performClick()
        assertEquals(AppPermission.FULL_SCREEN, allowed)
        composeRule.onNodeWithTag("perm-allow:BLUETOOTH", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "+nl") fun pageDutch() {
        snap("permissions_nl", false, content = page)
        composeRule.onNodeWithTag("perm:FULL_SCREEN").assertExists()
    }

    @Test fun pageDark() = snap("permissions", true, content = page)

    @Test fun noticeEnglish() {
        snap("permissions_notice", false, content = notice)
        composeRule.onNodeWithTag(PERMISSIONS_NOTICE_TAG).assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun noticeDutch() {
        snap("permissions_notice_nl", false, content = notice)
        composeRule.onNodeWithTag(PERMISSIONS_NOTICE_TAG).assertExists()
    }

    @Test fun settingsRow() {
        snap("permissions_settings", false, content = settings)
        composeRule.onNodeWithTag(PERMISSIONS_COUNT_TAG, useUnmergedTree = true).assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun settingsRowDutch() {
        snap("permissions_settings_nl", false, content = settings)
        composeRule.onNodeWithTag(PERMISSIONS_COUNT_TAG, useUnmergedTree = true).assertExists()
        assertEquals("Machtigingen", str(R.string.perm_title))
    }
}
