package io.github.excusemi.pulsesquared.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page a held widget opens: of that widget only, and never in the way of placing one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class HomeWidgetChoiceActivityTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Before fun start() = runBlocking { HomeWidget.stopFollowing() }
    @After fun end() { HomeWidgetValues.forget(app, HomeWidget.all(app).map { it.id }.toIntArray()) }

    private fun open(id: Int) = ActivityScenario.launchActivityForResult<HomeWidgetChoiceActivity>(
        Intent(app, HomeWidgetChoiceActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))

    @Test fun itSetsItsOwnWidget() {
        val manager = shadowOf(AppWidgetManager.getInstance(app))
        val one = manager.createWidget(HomeWidgetProvider::class.java, R.layout.widget_start)
        val two = manager.createWidget(HomeWidgetProvider::class.java, R.layout.widget_start)
        open(two).use { page ->
            rule.onNodeWithTag("setting:Spot 1").performScrollTo().performClick()
            rule.onNodeWithTag("picker-pick:${WidgetValue.STRAIN.ordinal}").performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(WidgetValue.STRAIN, HomeWidgetValues.spots(app, two)[0])
            assertEquals(HomeWidgetValues.DEFAULT, HomeWidgetValues.spots(app, one))
            page.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            assertEquals("the widget is kept, also when nothing was chosen", Activity.RESULT_OK, page.result.resultCode)
            assertEquals(two, page.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        }
    }

    @Test fun anotherNumberOpensNothing() {
        open(12345).use { assertTrue(it.result.resultCode == Activity.RESULT_CANCELED) }
    }
}
