package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Watch setting pages read again when their watch comes back, only while on screen (review 12-18 slice 13 L4; the
 * quiet night allows a read only for a page the person looks at).
 */
@RunWith(RobolectricTestRunner::class)
class RereadOnReconnectTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun theGate() {
        val g = ReconnectRead()
        assertFalse("opened with the watch there: the page's own read", g.step(connected = true, visible = true))
        assertFalse(g.step(connected = false, visible = true))
        assertTrue("back while shown", g.step(connected = true, visible = true))
        assertFalse("once", g.step(connected = true, visible = true))
        assertFalse(g.step(connected = false, visible = false))
        assertFalse("back while hidden: no read", g.step(connected = true, visible = false))
        assertTrue("shown again", g.step(connected = true, visible = true))
    }

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test fun readsOnlyOnAReturnWhileThePageIsOnScreen() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val connected = mutableStateOf(false)
        var reads = 0
        composeRule.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner, LocalWatchConnected provides connected.value) {
                RereadOnReconnect(needsRead = true, busy = false) { reads++ }
            }
        }
        composeRule.waitForIdle()
        assertEquals(0, reads)
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("the watch is back on a page on screen", 1, reads)

        // The page behind another app (stopped): the watch leaves and comes back, no read.
        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
        connected.value = false
        composeRule.waitForIdle()
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("no read for a page not on screen", 1, reads)
        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED }
        composeRule.waitForIdle()
        assertEquals("the page shows again: its read now", 2, reads)
    }

    @Test fun openedWithTheWatchThereNoExtraRead() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        var reads = 0
        composeRule.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner, LocalWatchConnected provides true) {
                RereadOnReconnect(needsRead = true, busy = false) { reads++ }
            }
        }
        composeRule.waitForIdle()
        assertEquals(0, reads)
    }

    @Test fun theGateKeepsShownValuesAndWaitsForWork() {
        val g = ReconnectRead()
        assertFalse(g.step(connected = false, visible = true, needsRead = false))
        assertFalse("values shown: the gap after a transfer reads nothing", g.step(connected = true, visible = true, needsRead = false))
        assertFalse("and the return is used up", g.step(connected = true, visible = true, needsRead = true))
        assertFalse(g.step(connected = false, visible = true, needsRead = true))
        assertFalse("the page's own work runs: wait", g.step(connected = true, visible = true, needsRead = true, busy = true))
        assertTrue("its end: the read", g.step(connected = true, visible = true, needsRead = true, busy = false))
    }

    /** Values shown: no read after the link's short gap (review M2). A read failed: the return reads. */
    @Test fun noRereadWhileValuesAreShown() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val connected = mutableStateOf(true)
        val needs = mutableStateOf(false)
        var reads = 0
        composeRule.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner, LocalWatchConnected provides connected.value) {
                RereadOnReconnect(needsRead = needs.value, busy = false) { reads++ }
            }
        }
        composeRule.waitForIdle()
        connected.value = false
        composeRule.waitForIdle()
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("values shown: none", 0, reads)
        needs.value = true
        connected.value = false
        composeRule.waitForIdle()
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("no values: the return reads", 1, reads)
    }

    /** A return while the page's own read runs is not lost: the read follows its end (review M3). */
    @Test fun aReturnDuringWorkReadsAfterIt() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val connected = mutableStateOf(false)
        val busy = mutableStateOf(true)
        var reads = 0
        composeRule.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner, LocalWatchConnected provides connected.value) {
                RereadOnReconnect(needsRead = true, busy = busy.value) { reads++ }
            }
        }
        composeRule.waitForIdle()
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("busy: not yet", 0, reads)
        busy.value = false
        composeRule.waitForIdle()
        assertEquals("done: the read", 1, reads)
    }

    /** A page left in the back stack loses its composition: the away it saw is kept with its saved state (emu476). */
    @Test fun theAwaySeenSurvivesThePageLeavingTheComposition() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val connected = mutableStateOf(true)
        var reads = 0
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(composeRule)
        restore.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner, LocalWatchConnected provides connected.value) {
                RereadOnReconnect(needsRead = true, busy = false) { reads++ }
            }
        }
        composeRule.waitForIdle()
        connected.value = false
        composeRule.waitForIdle()
        restore.emulateSavedInstanceStateRestore()
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("shown again with the watch back: the read", 1, reads)
    }

    /** The catalog pages' view model (emu476: Watch sound, the Timer page in the back stack, behind Home). */
    @Test fun aViewModelRereadsOnlyWhileItsPageIsOnScreenAndShowsNoValues() = kotlinx.coroutines.test.runTest {
        val connected = kotlinx.coroutines.flow.MutableStateFlow(true)
        val needs = kotlinx.coroutines.flow.MutableStateFlow(false)
        val busy = kotlinx.coroutines.flow.MutableStateFlow(false)
        var reads = 0
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val r = ShownReread(scope, connected, needs, busy) { reads++ }
        r.shown(true)
        connected.value = false; connected.value = true
        assertEquals("values shown: the gap after a transfer reads nothing", 0, reads)

        needs.value = true
        connected.value = false; connected.value = true
        assertEquals("the last read failed: the return reads", 1, reads)

        r.shown(false)
        connected.value = false; connected.value = true
        assertEquals("the page in the back stack or behind Home: no read", 1, reads)
        r.shown(true)
        assertEquals("shown again: its read now", 2, reads)

        busy.value = true
        connected.value = false; connected.value = true
        assertEquals("its own read runs: wait", 2, reads)
        busy.value = false
        assertEquals("then the read", 3, reads)

        // Two pages of one view model: one leaving keeps the other's.
        r.shown(true)
        r.shown(false)
        connected.value = false; connected.value = true
        assertEquals(4, reads)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun aViewModelOpenedWithTheWatchThereReadsNothingExtra() = kotlinx.coroutines.test.runTest {
        var reads = 0
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val r = ShownReread(scope, kotlinx.coroutines.flow.MutableStateFlow(true), kotlinx.coroutines.flow.MutableStateFlow(true), kotlinx.coroutines.flow.MutableStateFlow(false)) { reads++ }
        r.shown(true)
        assertEquals(0, reads)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    /** Review: a long-lived page (Sleep window, light, face) takes in a value changed on the watch: a return it missed while hidden reads once on show. */
    @Test fun aReturnMissedWhileHiddenReadsOnShowEvenWithValues() {
        val g = ShownGate()
        assertFalse(g.step(connected = false, visible = false, needsRead = false))
        assertFalse(g.step(connected = true, visible = false, needsRead = false))
        assertTrue("shown again: the read", g.step(connected = true, visible = true, needsRead = false))
        assertFalse("once", g.step(connected = true, visible = true, needsRead = false))
        assertFalse(g.step(connected = false, visible = true, needsRead = false))
        assertFalse("a gap seen on screen with values: nothing", g.step(connected = true, visible = true, needsRead = false))
    }

    /** Review: the queue's read after a written or dropped change waits for a page on screen. */
    @Test fun anAskedReadWaitsForThePage() = kotlinx.coroutines.test.runTest {
        var reads = 0
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val r = ShownReread(scope, kotlinx.coroutines.flow.MutableStateFlow(true), kotlinx.coroutines.flow.MutableStateFlow(false), kotlinx.coroutines.flow.MutableStateFlow(false)) { reads++ }
        r.ask()
        assertEquals("hidden: no read", 0, reads)
        r.shown(true)
        assertEquals("shown: the read", 1, reads)
        r.ask()
        assertEquals("shown: at once", 2, reads)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    /** emu476b: a read that waited for the watch while it was away runs on its return; the page's reread does not follow it. */
    @Test fun aReadStartedWhileAwayIsTheReturnsOneRead() {
        val g = ShownGate()
        assertFalse(g.step(connected = true, visible = true, needsRead = false))
        assertFalse(g.step(connected = false, visible = true, needsRead = true))
        assertFalse("a read asked while away waits for the watch", g.step(connected = false, visible = true, needsRead = true, busy = true))
        assertFalse("back: that read goes out", g.step(connected = true, visible = true, needsRead = true, busy = true))
        assertFalse("it ended without values: no second read for this return", g.step(connected = true, visible = true, needsRead = true, busy = false))
        assertFalse(g.step(connected = false, visible = true, needsRead = true))
        assertTrue("the next return reads", g.step(connected = true, visible = true, needsRead = true))

        val r = ReconnectRead()
        assertFalse(r.step(connected = true, visible = true, busy = false))
        assertFalse(r.step(connected = false, visible = true, busy = false))
        assertFalse(r.step(connected = false, visible = true, busy = true))
        assertFalse(r.step(connected = true, visible = true, busy = true))
        assertFalse("one return, one read", r.step(connected = true, visible = true, busy = false))
    }

    /** Review of emu476b: a read that served one return serves no second one; with no values the second return rereads. */
    @Test fun aSecondReturnDuringTheSameReadStillRereads() {
        val g = ShownGate()
        assertFalse(g.step(connected = true, visible = true, needsRead = false))
        assertFalse(g.step(connected = false, visible = true, needsRead = true))
        assertFalse(g.step(connected = false, visible = true, needsRead = true, busy = true))
        assertFalse("first return: the read serves it", g.step(connected = true, visible = true, needsRead = true, busy = true))
        assertFalse("away again, the same read runs", g.step(connected = false, visible = true, needsRead = true, busy = true))
        assertFalse("second return while it runs", g.step(connected = true, visible = true, needsRead = true, busy = true))
        assertTrue("it ended without values: the second return reads", g.step(connected = true, visible = true, needsRead = true, busy = false))

        val r = ReconnectRead()
        assertFalse(r.step(connected = true, visible = true))
        assertFalse(r.step(connected = false, visible = true))
        assertFalse(r.step(connected = false, visible = true, busy = true))
        assertFalse(r.step(connected = true, visible = true, busy = true))
        assertFalse(r.step(connected = false, visible = true, busy = true))
        assertFalse(r.step(connected = true, visible = true, busy = true))
        assertTrue(r.step(connected = true, visible = true, busy = false))
    }

    /** A read that started before the watch left (it may have gone out before the drop) still gets the return's read. */
    @Test fun aReadFromBeforeTheDropStillGetsTheReturnsRead() {
        val g = ShownGate()
        assertFalse(g.step(connected = true, visible = true, needsRead = true, busy = true))
        assertFalse(g.step(connected = false, visible = true, needsRead = true, busy = true))
        assertFalse(g.step(connected = true, visible = true, needsRead = true, busy = true))
        assertTrue(g.step(connected = true, visible = true, needsRead = true, busy = false))
    }

    /** emu476b: the reread waits for the watch's setup of the link, never goes out in front of it. */
    @Test fun theRereadWaitsForTheSetupOfTheLink() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val connected = mutableStateOf(false)
        val setUp = mutableStateOf(false)
        var reads = 0
        composeRule.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner,
                LocalWatchConnected provides connected.value, LocalWatchReadsReady provides setUp.value) {
                RereadOnReconnect(needsRead = true, busy = false) { reads++ }
            }
        }
        composeRule.waitForIdle()
        connected.value = true
        composeRule.waitForIdle()
        assertEquals("the link is up, its setup runs: no read", 0, reads)
        setUp.value = true
        composeRule.waitForIdle()
        assertEquals("set up: the read", 1, reads)
    }
}
