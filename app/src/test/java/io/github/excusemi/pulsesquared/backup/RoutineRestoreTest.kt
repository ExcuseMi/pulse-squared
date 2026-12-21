package io.github.excusemi.pulsesquared.backup

import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineJson
import io.github.excusemi.pulsesquared.routine.model.StepCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 12-18 05-I1, M2, M4: what a backup's routines do on a restore. */
class RoutineRestoreTest {
    private val trigger = Call("app:time/at", mapOf("time" to Arg.Scalar("07:00")))
    private fun routine(id: String, watch: String = Routine.ALL, steps: List<StepCall> = emptyList()) = Routine(id, watch = watch, trigger = trigger, steps = steps)

    @Test fun aFileOfAnotherFormatKeepsTheRoutinesHere() {
        val old = """{"v":0,"routines":[{"id":"r1"},{"id":"r2"}]}"""
        val p = RoutineRestore.plan(old)!!
        assertTrue(p.keepHere)
        assertEquals(2, p.inFile)
        assertEquals("the file's 2 routines do not read (another format): the routines here kept", RoutineRestore.logLine(p))
        assertTrue(RoutineRestore.plan("not json")!!.keepHere)
        assertNull(RoutineRestore.plan(null))
    }

    @Test fun theReadOnesReplaceAndTheUnreadAreCounted() {
        val text = RoutineJson.encode(listOf(routine("r1"), routine("r2"))).replace("]}", ",{\"id\":\"bad id!\"}]}")
        val p = RoutineRestore.plan(text)!!
        assertFalse(p.keepHere)
        assertEquals(listOf("r1", "r2"), p.read.map { it.id })
        assertEquals(1, p.unread)
        assertEquals("2 routines (1 left out: they do not read)", RoutineRestore.logLine(p))
    }

    @Test fun aRoutineMovesToTheWatchItsWatchJoinedHere() {
        val text = RoutineJson.encode(listOf(routine("r1", watch = "gshock-old"), routine("r2"), routine("r3", watch = "gshock-other")))
        val p = RoutineRestore.plan(text, mapOf("gshock-old" to "gshock-new"))!!
        assertEquals(listOf("gshock-new", Routine.ALL, "gshock-other"), p.read.map { it.watch })
    }

    @Test fun recipientsAndKeyedLinksAreSensitive() {
        fun send(to: String) = StepCall("s1", Call("app:automations/send_message", mapOf("channel" to Arg.Scalar("sms"), "to" to Arg.Scalar(to), "text" to Arg.Scalar("Hi"))))
        assertTrue(RoutineRestore.sensitive(routine("r1", steps = listOf(send("+32470123456")))))
        assertFalse(RoutineRestore.sensitive(routine("r1", steps = listOf(send("")))))
        assertFalse(RoutineRestore.sensitive(routine("r1")))
        val hook = StepCall("s1", Call("app:other/web", mapOf("url" to Arg.Scalar("https://hooks.example.com/abc123secretkey456"))))
        assertTrue(RoutineRestore.sensitive(routine("r1", steps = listOf(hook))))
        assertTrue(RoutineRestore.plan(RoutineJson.encode(listOf(routine("r1", steps = listOf(send("me@example.com"))))))!!.sensitive)
    }

    /** Review 12-18 follow-up: a damaged routines file threw in the preview; it reads as none, so the routines here stay. */
    @Test fun aDamagedFileReadsAsNone() {
        for (bad in listOf("""{"v":"x","routines":[{"id":"r1"}]}""", """{"v":1,"routines":{"id":"r1"}}""", """{"v":1,"routines":[1,2]}""", "[]")) {
            val p = RoutineRestore.plan(bad)!!
            assertTrue(bad, p.keepHere)
            assertFalse(bad, p.sensitive)
        }
    }
}
