package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The scene and script actions (plugin interface 0.4.20): the call Home Assistant gets, and each failure said. */
class HaActionsTest {
    private val log = mutableListOf<String>()
    private val channel = FakeChannel()
    private val actions = HaActions({ channel }, { log += it })

    @Test fun aSceneIsTurnedOnThroughTheWebsocket() = runBlocking {
        val r = actions.run(HaActions.SCENE, mapOf(HaActions.ENTITY to "evening"))
        assertEquals("scene.evening on", (r as PluginResult.Ok).value)
        assertEquals(mapOf("type" to "call_service", "domain" to "scene", "service" to "turn_on", "target" to mapOf("entity_id" to "scene.evening")), channel.calls("call_service").single())
        assertEquals(listOf("Action scene.turn_on scene.evening: done"), log)
    }

    @Test fun aScriptRunsByItsFullId() = runBlocking {
        val r = actions.run(HaActions.SCRIPT, mapOf(HaActions.ENTITY to " script.Good_Night "))
        assertEquals("script.good_night on", (r as PluginResult.Ok).value)
        assertEquals("script", channel.calls("call_service").single()["domain"])
    }

    @Test fun eachFailureSaysWhy() = runBlocking {
        assertEquals(FailReason.INVALID, (actions.run(HaActions.SCENE, mapOf(HaActions.ENTITY to "light.kitchen")) as PluginResult.Failed).reason)
        assertEquals(FailReason.INVALID, (actions.run(HaActions.SCENE, emptyMap()) as PluginResult.Failed).reason)
        channel.missing += "scene.gone"
        val gone = actions.run(HaActions.SCENE, mapOf(HaActions.ENTITY to "gone")) as PluginResult.Failed
        assertEquals("Home Assistant: Entity not found", gone.message)
        channel.isReady = false
        assertEquals(FailReason.NOT_CONNECTED, (actions.run(HaActions.SCENE, mapOf(HaActions.ENTITY to "evening")) as PluginResult.Failed).reason)
        assertEquals(FailReason.NOT_SUPPORTED, (actions.run("other", emptyMap()) as PluginResult.Failed).reason)
    }

    @Test fun aNotifyCallsTheServiceWithTitleAndMessageAndLogsNoText() = runBlocking {
        val r = actions.run(HaActions.NOTIFY, mapOf(HaActions.SERVICE to "notify.Mobile_App_Pixel", HaActions.TITLE to "Home", HaActions.MESSAGE to "On my way"))
        assertEquals("notify.mobile_app_pixel", (r as PluginResult.Ok).value)
        assertEquals(mapOf("type" to "call_service", "domain" to "notify", "service" to "mobile_app_pixel",
            "service_data" to mapOf("message" to "On my way", "title" to "Home")), channel.calls("call_service").single())
        assertEquals(listOf("Notify notify.mobile_app_pixel: sent"), log)
        // No title: none sent; a bad service or no text is refused before Home Assistant hears of it.
        actions.run(HaActions.NOTIFY, mapOf(HaActions.SERVICE to "mobile_app_pixel", HaActions.MESSAGE to "Hi"))
        assertEquals(mapOf("message" to "Hi"), channel.calls("call_service").last()["service_data"])
        assertEquals(FailReason.INVALID, (actions.run(HaActions.NOTIFY, mapOf(HaActions.SERVICE to "bad name", HaActions.MESSAGE to "Hi")) as PluginResult.Failed).reason)
        assertEquals(FailReason.INVALID, (actions.run(HaActions.NOTIFY, mapOf(HaActions.SERVICE to "x")) as PluginResult.Failed).reason)
        channel.isReady = false
        assertEquals(FailReason.NOT_CONNECTED, (actions.run(HaActions.NOTIFY, mapOf(HaActions.SERVICE to "x", HaActions.MESSAGE to "Hi")) as PluginResult.Failed).reason)
        assertEquals(2, channel.calls("call_service").size)
    }

    @Test fun entityIds() {
        assertEquals("scene.evening", HaActions.entityOf("scene", "evening"))
        assertNull(HaActions.entityOf("scene", "script.x"))
        assertNull(HaActions.entityOf("script", "bad id"))
    }

    @Test fun thePluginDeclaresBothInItsLanguage() {
        assertEquals(listOf("Turn on a Home Assistant scene", "Run a Home Assistant script"), HomeAssistantPlugin().actions.map { it.name })
        assertEquals(listOf(HaActions.SCENE, HaActions.SCRIPT), HaActions.specs { HaTexts.NL.getValue(it) }.map { it.id })
    }
}
