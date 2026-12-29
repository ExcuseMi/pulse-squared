package io.github.excusemi.pulsesquared.ui.routine

import android.content.ComponentName
import android.view.Window
import android.view.WindowManager.LayoutParams
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.excusemi.pulsesquared.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What the window does for the keyboard, on a routine page and after it: other pages need Android to move it. */
@RunWith(RobolectricTestRunner::class)
class KeyboardStillTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var first by mutableStateOf(false)
    private var second by mutableStateOf(false)

    private fun mode(w: Window) = w.attributes.softInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST

    /** What Android really goes by: its own copy, which keeps the last mode when told "unspecified". */
    private fun real(w: Window): Int {
        val root = android.view.View::class.java.getMethod("getViewRootImpl").invoke(w.decorView)!!
        val attrs = root.javaClass.getDeclaredField("mWindowAttributes").apply { isAccessible = true }.get(root) as LayoutParams
        return attrs.softInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST
    }

    private fun check(on: Boolean, off: Int = LayoutParams.SOFT_INPUT_ADJUST_PAN) {
        rule.waitForIdle()
        val w = rule.activity.window
        assertEquals(if (on) LayoutParams.SOFT_INPUT_ADJUST_NOTHING else off, mode(w))
        assertEquals(if (on) LayoutParams.SOFT_INPUT_ADJUST_NOTHING else off, real(w))
    }

    private fun show() = rule.setContent { if (first) KeyboardMovesOnlyThePage(); if (second) KeyboardMovesOnlyThePage() }

    /** An activity that says nothing, as one made again: 0 is not put back, Android would not take it. */
    @Test fun anUnsaidModeIsPutBackAsTheOneAndroidPicks() {
        rule.runOnUiThread { rule.activity.window.run { attributes = attributes.apply { softInputMode = 0 } } }
        show()
        first = true; check(true)
        first = false; check(false)
    }

    @Test fun aSaidModeIsPutBack() {
        rule.runOnUiThread { rule.activity.window.setSoftInputMode(LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
        show()
        first = true; check(true)
        first = false; check(false, LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    /** One routine's page slides over another: both are there for a moment, and the last to go puts it back. */
    @Test fun twoPagesAtOnceDuringTheSlide() {
        show()
        first = true; check(true)
        second = true; check(true)
        first = false; check(true)
        second = false; check(false)
        // And again, the first to come staying the longest.
        first = true; second = true; check(true)
        second = false; check(true)
        first = false; check(false)
    }

    /** The app's own activity says its mode, so it has it again each time it is made. */
    @Test fun theMainActivitySaysItsMode() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_PAN, info.softInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST)
    }

    /** Made again while the page is open: the new window has its own count. */
    @Test fun anActivityMadeAgainStartsAfresh() {
        val a = org.robolectric.Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val old = a.get().window
        old.setSoftInputMode(LayoutParams.SOFT_INPUT_ADJUST_PAN)
        KeyboardStill.hold(old)
        val b = org.robolectric.Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val new = b.get().window
        KeyboardStill.hold(new)
        KeyboardStill.release(old)
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_NOTHING, mode(new))
        KeyboardStill.release(new)
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_PAN, mode(new))
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_PAN, real(new))
        a.close(); b.close()
    }
}
