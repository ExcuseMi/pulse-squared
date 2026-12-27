package io.github.excusemi.pulsesquared.routine.live

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import io.github.excusemi.pulsesquared.routine.engine.Occurrence
import io.github.excusemi.pulsesquared.routine.engine.StepContext
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.utils.AppClock
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A time in a routine's message follows the app's own 12 or 24 hours, not the phone's; and what a silent update leaves out. */
@RunWith(RobolectricTestRunner::class)
class AppStepsClockTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val at = LocalDateTime.of(2026, 1, 5, 20, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @After fun back() = AppClock.set(context, AppClock.Choice.AUTO)

    @Test fun theAppsChoiceDecides() {
        for (phone in listOf("12", "24")) {
            android.provider.Settings.System.putString(context.contentResolver, android.provider.Settings.System.TIME_12_24, phone)
            AppClock.set(context, AppClock.Choice.H24)
            assertEquals("20:15", AppSteps.format(context).time(at))
            AppClock.set(context, AppClock.Choice.H12)
            assertEquals("8:15", AppSteps.format(context).time(at).take(4))
        }
    }

    /** A repost that is no news must not send a text message or buzz by a step of its own each time. */
    @Test fun aSilentUpdateRunsNoOtherAction() = runBlocking {
        val trigger = TriggerDef(B.NOTIFICATION, "Notification", "", Group.PHONE_NOTIFICATIONS, Shape.MIRROR)
        val step = StepCall("s1", Call("app:test/none"))
        fun ctx(update: Boolean) = StepContext(Routine("r1", on = true, trigger = Call(B.NOTIFICATION)), "n1",
            Occurrence("r1", Routine.ALL, B.NOTIFICATION, "k", at, 0, at, null), trigger, Routine.ALL, emptyMap(), silent = update, update = update)
        suspend fun code(update: Boolean) = AppSteps.run(context, step, StepDef("app:test/none", "None"), ctx(update), MemoryRoutineState()).code
        assertEquals("not_again", code(update = true))
        assertEquals(listOf(true, true, false, false), listOf(B.SEND, "plugin:home_assistant_mqtt/run", B.BUZZ, B.RING).map(AppSteps::sendsOn))
        val quiet = AppSteps.unheard(mapOf("to" to "x"))
        assertEquals("sent without a buzz about it", listOf(false, false), listOf(true, false).map { io.github.excusemi.pulsesquared.messages.MessageStep.tells(quiet, it) })
        assertEquals("a new one is run (this one does not exist)", "failed:action_gone", code(update = false))
    }
}
