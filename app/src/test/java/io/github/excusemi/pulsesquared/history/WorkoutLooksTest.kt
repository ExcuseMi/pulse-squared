package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.utils.AppForeground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Opening the app or its Workouts page looks for workouts at once; before, nothing did until the next health read. */
class WorkoutLooksTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
    private val saved = WorkoutLooks.look

    @After fun restore() {
        scope.cancel()
        WorkoutLooks.look = saved
        WorkoutLooks.resetForTest()
        AppForeground.activityStopped()
    }

    private fun waitFor(n: Int) {
        val until = System.currentTimeMillis() + 5_000
        while (asked.size < n && System.currentTimeMillis() < until) Thread.sleep(10)
    }

    @Test fun theAppComingToTheFrontAndTheWorkoutsPageEachLook() {
        var clock = 0L
        WorkoutLooks.now = { clock }
        WorkoutLooks.look = { page -> asked += page; 1 }
        WorkoutLooks.install(scope)
        Thread.sleep(100)
        assertEquals("not while the app is in the back", emptyList<Boolean>(), asked.toList())
        AppForeground.activityStarted()
        waitFor(1)
        assertEquals(listOf(false), asked.toList())
        clock += 11 * 60_000
        assertEquals(1, WorkoutLooks.opened(page = true))
        assertEquals(listOf(false, true), asked.toList())
        AppForeground.activityStopped()
        Thread.sleep(100)
        clock += 11 * 60_000
        AppForeground.activityStarted()
        waitFor(3)
        assertEquals("each time it comes to the front", listOf(false, true, false), asked.toList())
    }

    /** Second look, 3: not twice within the look's ten minutes; one that started nothing (held by the night, no watch) does not count. */
    @Test fun notTwiceWithinTenMinutes() {
        var clock = 0L
        var starts = 1
        WorkoutLooks.now = { clock }
        WorkoutLooks.look = { page -> asked += page; starts }
        assertEquals(1, WorkoutLooks.opened(page = false))
        clock += 9 * 60_000
        assertEquals(0, WorkoutLooks.opened(page = true))
        assertEquals(listOf(false), asked.toList())
        clock += 60_000
        starts = 0
        assertEquals("held by the quiet night: the app's look starts nothing", 0, WorkoutLooks.opened(page = false))
        starts = 1
        assertEquals("the page a person opened right after still looks", 1, WorkoutLooks.opened(page = true))
        assertEquals(listOf(false, false, true), asked.toList())
    }

    /** Second look, 3: no look while a wake-up rings, is due within a minute or has its awake check open. */
    @Test fun notWhileAWakeUpRingsOrIsClose() {
        WorkoutLooks.look = { page -> asked += page; 1 }
        WorkoutLooks.wakeUp = { "a wake-up rings" }
        assertEquals(0, WorkoutLooks.opened(page = true))
        assertEquals(0, WorkoutLooks.opened(page = false))
        assertEquals(emptyList<Boolean>(), asked.toList())
        WorkoutLooks.wakeUp = { null }
        assertEquals(1, WorkoutLooks.opened(page = true))

        val now = java.time.Instant.parse("2027-01-02T07:00:00Z")
        val near = io.github.excusemi.pulsesquared.wakeup.WakeUpNear
        fun why(s: io.github.excusemi.pulsesquared.wakeup.WakeState, next: java.time.Instant? = null) = near.why(s, next, now)
        val idle = io.github.excusemi.pulsesquared.wakeup.WakeState.Idle
        assertEquals(null, why(idle))
        assertEquals(null, why(idle, now.plusSeconds(61)))
        assertEquals("a wake-up is due within a minute", why(idle, now.plusSeconds(60)))
        assertEquals("one that is over is not due", null, why(idle, now.minusSeconds(5)))
        assertEquals("a wake-up rings", why(io.github.excusemi.pulsesquared.wakeup.WakeState.Buzzing(now, now, phone = true)))
        assertEquals("the wake-up's awake check is open", why(io.github.excusemi.pulsesquared.wakeup.WakeState.AwakeCheck(now, now, now.plusSeconds(3600), now)))
        assertEquals(null, why(io.github.excusemi.pulsesquared.wakeup.WakeState.Snoozed(now, now.plusSeconds(300), 2)))
        assertEquals("a wake-up is due within a minute", why(io.github.excusemi.pulsesquared.wakeup.WakeState.Snoozed(now, now.plusSeconds(30), 2)))
        assertEquals(null, why(io.github.excusemi.pulsesquared.wakeup.WakeState.Early(now.plusSeconds(600))))
        assertEquals("a wake-up is due within a minute", why(io.github.excusemi.pulsesquared.wakeup.WakeState.Early(now.plusSeconds(20))))
        // Wired: the app's start gives the wake-up's state, the scheduler its next alarm.
        val dir = "src/main/java/io/github/excusemi/pulsesquared"
        org.junit.Assert.assertTrue("WorkoutLooks.wakeUp = { io.github.excusemi.pulsesquared.wakeup.WakeUpNear.why(this) }" in java.io.File("$dir/GShockApplication.kt").readText())
        val runtime = java.io.File("$dir/wakeup/WakeUpRuntime.kt").readText()
        org.junit.Assert.assertTrue("WakeUpNear.next = alarm" in runtime && "WakeUpNear.next = null" in runtime)
    }

    /** Second look, 3: in the quiet night only the tab a person opened looks; the app coming back to the front on it is the app's look, which the night holds. */
    @Test fun theWorkoutsPageLooksWhenItIsOpenedNotAtEveryResume() {
        val src = java.io.File("src/main/java/io/github/excusemi/pulsesquared/ui/activities/ActivitiesScreen.kt").readText()
        org.junit.Assert.assertTrue("LaunchedEffect(Unit) { io.github.excusemi.pulsesquared.history.WorkoutLooks.opened(page = true) }" in src)
        org.junit.Assert.assertTrue("LifecycleResumeEffect(vm) { vm.resumed(); onPauseOrDispose { } }" in src)
        assertEquals(1, Regex("opened\\(page = true\\)").findAll(java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }).count())
    }
}
