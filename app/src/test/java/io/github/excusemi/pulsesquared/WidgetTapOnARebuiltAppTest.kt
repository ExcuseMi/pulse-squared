package io.github.excusemi.pulsesquared

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/**
 * A tap on the home screen widget while the app is in the background and Android makes its activity again (another font
 * size): the tap comes as a new intent of the new activity, whose pages show a moment later.
 */
@RunWith(RobolectricTestRunner::class)
class WidgetTapOnARebuiltAppTest {
    /** As the app's own: its pages come after its start. */
    class Host : ComponentActivity() {
        var nav: TabNav? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            var ready by mutableStateOf(false)
            android.os.Handler(Looper.getMainLooper()).postDelayed({ ready = true }, 500)
            setContent {
                if (ready) MainTabsHost(mainTabs(TabCaps())) { p, n -> nav = n; Text(p.screen.route) }
            }
        }
    }

    @get:Rule val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val made = mutableListOf<ActivityController<Host>>()

    @After fun end() { made.reversed().forEach { it.close() }; TodayOpen.consumed() }

    private fun idle() = repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200)); rule.waitForIdle() }

    private fun onWorkouts(): ActivityController<Host> {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, Host::class.java))
        return Robolectric.buildActivity(Host::class.java).setup().also {
            made += it
            idle()
            it.get().nav!!.select(Screens.Activities.route)
            idle()
            assertEquals(Screens.Activities.route, it.get().nav!!.route)
        }
    }

    private fun ActivityController<Host>.tappedWhenMadeAgain() {
        pause().stop()
        idle()
        val before = get()
        configurationChange(Configuration(before.resources.configuration).apply { fontScale += 0.3f })
        assertNotSame("made again", before, get())
        restart().start()
        TodayOpen.onIntent(app, TodayOpen.intent(app, TodayOpen.Page.STEPS))
        resume().visible()
        idle()
        assertEquals(Screens.Today.route + "/" + Screens.Detail.route, get().nav!!.route!!.replace("/STEPS", "/{measure}"))
        assertNull("once", TodayOpen.asked.value)
    }

    @Test fun theTapOpensItsPage() = onWorkouts().tappedWhenMadeAgain()

    /** Another activity of the app under it, not seen: it once took the tap before the pages of the one in front were there. */
    @Test fun anActivityBehindItLeavesTheTapAlone() {
        val behind = onWorkouts()
        behind.pause()
        val front = onWorkouts()
        behind.stop()
        idle()
        front.tappedWhenMadeAgain()
        assertEquals("behind", Screens.Activities.route, behind.get().nav!!.route)
    }

    /** The app's icon and the widget start it with other intents: Android must not put a second activity over the first. */
    @Test fun theAppIsOneActivity() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
    }
}
