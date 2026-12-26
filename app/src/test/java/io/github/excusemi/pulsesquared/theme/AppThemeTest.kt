package io.github.excusemi.pulsesquared.theme

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppThemeTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After fun back() = AppTheme.set(context, AppTheme.Choice.AUTO)

    @Test fun onlyAutomaticFollowsThePhone() {
        for (phone in listOf(false, true)) {
            assertEquals(phone, AppTheme.dark(AppTheme.Choice.AUTO, phone))
            assertEquals(false, AppTheme.dark(AppTheme.Choice.LIGHT, phone))
            assertEquals(true, AppTheme.dark(AppTheme.Choice.DARK, phone))
        }
    }

    @Test fun aChoiceShowsAtOnceAndIsKept() {
        var bg = Color.Unspecified
        rule.setContent { PulseSquaredTheme { bg = MaterialTheme.colorScheme.background } }
        AppTheme.set(context, AppTheme.Choice.DARK)
        rule.waitForIdle()
        assertEquals(SwTokens.Dark.bg, bg)
        AppTheme.set(context, AppTheme.Choice.LIGHT)
        rule.waitForIdle()
        assertEquals(SwTokens.Light.bg, bg)
        AppTheme.load(context)
        assertEquals(AppTheme.Choice.LIGHT, AppTheme.choice.value)
    }
}
