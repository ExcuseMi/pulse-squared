package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonPrimitive
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** A part of the remote state that hangs or fails says so in its place; the rest of the state still comes. */
class RemoteStatePartTest {
    @Test
    fun aPartThatHangsIsLeftOutWithANote(): Unit = runBlocking {
        assertEquals(JsonPrimitive("no answer within 0 s"), RemoteState.part(50) { delay(60_000); JsonPrimitive("late") })
        // One that blocks its thread instead of waiting is left behind as well.
        val started = System.currentTimeMillis()
        assertEquals(JsonPrimitive("no answer within 0 s"), RemoteState.part(50) { Thread.sleep(1_500); JsonPrimitive("late") })
        assert(System.currentTimeMillis() - started < 1_000)
    }

    @Test
    fun aPartInTimeAndAPartThatFails(): Unit = runBlocking {
        assertEquals(JsonPrimitive("ok"), RemoteState.part(5_000) { JsonPrimitive("ok") })
        assertEquals(JsonPrimitive("failed: IllegalStateException: no store"), RemoteState.part(5_000) { error("no store") })
    }
}
