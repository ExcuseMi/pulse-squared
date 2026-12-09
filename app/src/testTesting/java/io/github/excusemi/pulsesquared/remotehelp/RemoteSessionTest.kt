package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonObject
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The testing session: its kinds, its 30 minutes and how a target names a node. */
class RemoteSessionTest {
    @Test fun theNewKindsAreKnownAndTheScreenOnesAreMarked() {
        val ui = listOf("screen", "tap", "long_tap", "scroll", "type", "back", "open", "screenshot")
        ui.forEach { assertTrue(it, it in RemoteGate.KINDS && it in RemoteGate.UI_KINDS) }
        listOf("session_start", "session_stop").forEach { assertTrue(it in RemoteGate.KINDS && it !in RemoteGate.UI_KINDS) }
        // The kinds there were before stay, none of them a screen kind.
        listOf("state", "raw_read", "raw_write", "send_logs").forEach { assertTrue(it in RemoteGate.KINDS && it !in RemoteGate.UI_KINDS) }
    }

    @Test fun aSignedTapPassesTheGateLikeAnyCommand() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val now = 1_800_000_000L
        var stored = ""
        val gate = RemoteGate("ab12cd34", SeenIds({ stored }, { stored = it }), Base64.getEncoder().encodeToString(pair.public.encoded)) { now }
        val p = """{"args":{"target":"Remote help"},"device":"ab12cd34","expires":${now + 600},"id":"20261203t1000-aa11","issued":$now,"kind":"tap","reason":"","v":1}"""
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(p.toByteArray()); Base64.getEncoder().encodeToString(sign()) }
        val g = gate.check(JsonObject().apply { addProperty("payload", p); addProperty("sig", sig) }.toString())
        assertEquals("tap", (g as Gate.Run).command.kind)
        assertEquals("Remote help", g.command.args.str("target"))
    }

    @Test fun aSessionEndsAfterThirtyMinutes() {
        val start = 1_000_000L
        val w = SessionWindow.from(start)
        assertTrue(w.isOn(start))
        assertTrue(w.isOn(start + 29 * 60_000L))
        assertFalse(w.isOn(start + 30 * 60_000L))
        assertFalse(w.isOn(start - 1))
        // The long poll never waits past the end, and at most 25 s.
        assertEquals(25, w.waitSeconds(start))
        assertEquals(10, w.waitSeconds(start + 30 * 60_000L - 10_000L))
        assertEquals(1, w.waitSeconds(start + 30 * 60_000L - 200L))
    }

    @Test fun noSessionByDefault() {
        assertFalse(RemoteSession.isOn())
        assertNull(RemoteSession.window.value)
    }

    private val nodes = listOf(
        UiNode("0.0", text = "Settings", role = "Button", clickable = true),
        UiNode("0.1", text = "Remote help", desc = null, role = "Switch", toggle = "Off", clickable = true),
        UiNode("0.2", text = "Remote help sends answers"),
        UiNode("0.3", tag = "support-id-copy", text = "Copy", clickable = true),
        UiNode("0.4", text = "Copy", clickable = true),
        UiNode("0.5", text = "Name", value = "", editable = true),
        UiNode("0.6", desc = "Search", clickable = true),
    )
    private fun found(t: String, can: (UiNode) -> Boolean = { it.clickable }) = (UiTarget.find(nodes, t, "tap", can) as UiMatch.Found).node.id

    @Test fun aTargetByIdTagOrText() {
        assertEquals("0.4", found("0.4"))
        assertEquals("0.4", found("id:0.4"))
        assertEquals("0.3", found("support-id-copy"))
        assertEquals("0.3", found("tag:support-id-copy"))
        // Exact text first: "Remote help" is the switch, not the line that contains it.
        assertEquals("0.1", found("Remote help", { true }))
        assertEquals("0.1", found("remote HELP"))
        assertEquals("0.0", found("sett"))
        assertEquals("0.6", found("Search"))
        assertEquals("0.5", found("Name") { it.editable })
    }

    @Test fun anAmbiguousTargetListsItsCandidates() {
        val m = UiTarget.find(nodes, "Copy", "tap") { it.clickable }
        assertTrue(m is UiMatch.Ambiguous)
        assertEquals(listOf("0.3", "0.4"), (m as UiMatch.Ambiguous).candidates.map { it.id })
        val why = m.failure("Copy")!!
        assertTrue(why, "ambiguous" in why && "0.3" in why && "0.4" in why && "#support-id-copy" in why)
    }

    @Test fun noMatchOrOnlyWhatCannotBeTappedSaysSo() {
        assertEquals("nothing on the screen matches \"Bluetooth\"", (UiTarget.find(nodes, "Bluetooth", "tap") { it.clickable } as UiMatch.None).why)
        val why = (UiTarget.find(nodes, "sends answers", "tap") { it.clickable } as UiMatch.None).why
        assertTrue(why, "cannot be used to tap" in why && "0.2" in why)
        assertTrue(UiTarget.find(nodes, "  ", "tap") is UiMatch.None)
    }

    @Test fun theScreenKnowsItsScrollers() {
        val list = UiNode("0", scrollable = true, bounds = intArrayOf(0, 100, 1000, 2000))
        val inner = UiNode("0.1", scrollable = true, bounds = intArrayOf(0, 200, 1000, 400))
        val row = UiNode("0.1.3", text = "Row", bounds = intArrayOf(0, 500, 1000, 600))
        val s = UiScreen("MainActivity", "Settings", listOf(list, inner, row))
        assertEquals("0", s.mainScrollable()?.id)
        assertEquals("0.1", s.scrollerOf(row)?.id)
        assertEquals("Settings", s.json().get("route").asString)
        assertEquals("click", UiNode("1", clickable = true).json().get("flags").asString)
    }

    @Test fun openKnowsTheRoutes() {
        assertEquals("Settings", RemoteUi.routeOf("Settings"))
        assertEquals("Category/{id}", RemoteUi.routeOf("Category/alarms"))
        assertEquals("Today", RemoteUi.routeOf("Today"))
        assertNull(RemoteUi.routeOf("Category/{id}"))
        assertNull(RemoteUi.routeOf("Nowhere"))
        assertTrue("Troubleshooting" in RemoteUi.knownRoutes())
    }
}
