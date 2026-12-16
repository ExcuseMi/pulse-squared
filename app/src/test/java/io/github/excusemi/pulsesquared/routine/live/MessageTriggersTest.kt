package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ntfy, email and plugin messages as fires: their attrs, values and keep time, and which accounts a routine wants. */
class MessageTriggersTest {
    private val m = BuiltinMessage("Title", "Body", "id1", "ntfy", "Alerts", priority = 5)

    @Test fun ntfyCarriesTopicPriorityAndWords() {
        val f = MessageTriggers.ntfyFire("sub1", m, 1000, 60_000)
        assertEquals("ntfy:id1", f.key)
        assertEquals(listOf("sub1"), f.attrs[B.TOPICS])
        assertEquals(listOf(B.HIGH, B.URGENT), f.attrs[B.PRIORITY])
        assertEquals(mapOf("title" to "Title", "text" to "Body", "topic" to "Alerts"), f.values)
        assertEquals(61_000L, f.until)
        assertEquals(listOf("normal"), MessageTriggers.priority(3))
        assertEquals(listOf(B.HIGH), MessageTriggers.priority(4))
    }

    @Test fun emailCarriesItsAccount() {
        val f = MessageTriggers.emailFire("acc", m.copy(key = "email:acc:x", title = "Ann", text = "Hi", app = "Work"), 1000, 10)
        assertEquals(listOf("acc"), f.attrs[B.ACCOUNTS])
        assertEquals(mapOf("from" to "Ann", "subject" to "Hi", "account" to "Work"), f.values)
    }

    @Test fun aRoutineWantsItsAccountsOrAll() {
        val r = Routine("r", on = true, trigger = Call(B.EMAIL, mapOf(B.ACCOUNTS to Arg.Ids(listOf("a")))))
        assertTrue(MessageTriggers.wants(listOf(r), B.EMAIL, B.ACCOUNTS, "a"))
        assertFalse(MessageTriggers.wants(listOf(r), B.EMAIL, B.ACCOUNTS, "b"))
        assertTrue(MessageTriggers.wants(listOf(r.copy(trigger = Call(B.EMAIL))), B.EMAIL, B.ACCOUNTS, "b"))
        assertFalse(MessageTriggers.wants(listOf(r.copy(on = false)), B.EMAIL, B.ACCOUNTS, "a"))
    }
}
