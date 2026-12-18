package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Review 12-18 slice 03 I2: an action step keeps {near} and {distance} for the message to fill (it asks for the
 * location), and a web body keeps its {text} (the message); a watch message still drops them.
 */
class RoutineTextKeepTest {
    private val f = object : RoutineText.Format {
        override fun time(ms: Long) = "14:50"
        override fun distance(metres: Double) = "%.1f km".format(metres / 1000)
    }

    @Test fun theMessageKeepsTheAppValues() {
        val text = "On my way, {near}, about {distance} away."
        assertEquals(text, RoutineText.fill(text, emptyMap(), emptyList(), f, keep = RoutineText.APP_VALUES))
        assertEquals("a watch message drops them", "On my way, about away.", RoutineText.fill(text, emptyMap(), emptyList(), f))
    }

    @Test fun aWebBodyKeepsItsText() {
        val body = """{"msg":"{text}"}"""
        assertEquals("no trigger values", body, RoutineText.fill(body, emptyMap(), emptyList(), f, keepAlways = RoutineText.BODY_KEEP))
        assertEquals("a trigger with a text value", body,
            RoutineText.fill(body, mapOf("text" to "a \"quoted\" line"), listOf(ValueSpec("text", "Text")), f, keepAlways = RoutineText.BODY_KEEP))
    }
}

/** Review fix: only Send a message keeps {near}, {distance} and its web body's {text}. */
class SendMessageOnlyKeepTest {
    private val send = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(
        io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND)
    private val buzz = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(
        io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.BUZZ)

    @Test fun onlyTheMessageStep() {
        val steps = io.github.excusemi.pulsesquared.routine.live.AppSteps
        assertEquals(RoutineText.APP_VALUES, steps.keepOf(send))
        assertEquals(emptySet<String>(), steps.keepOf(buzz))
        assertEquals(emptySet<String>(), steps.keepOf("js:someplugin/action"))
        assertEquals(RoutineText.BODY_KEEP, steps.keepAlwaysOf(send, "body"))
        assertEquals(emptySet<String>(), steps.keepAlwaysOf(send, "text"))
        assertEquals(emptySet<String>(), steps.keepAlwaysOf("js:someplugin/action", "body"))
    }
}
