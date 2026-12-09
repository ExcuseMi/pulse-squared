package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The topic picker's account lookup: this server's subscribed and reserved topics, refused or unavailable. */
class NtfyAccountTest {
    private val body = """
        {"username":"alex","role":"admin","sync_topic":"st_x",
         "subscriptions":[
           {"id":"a","base_url":"https://ntfy.example.org","topic":"pulse-squared","display_name":"Pulse"},
           {"id":"b","base_url":"https://ntfy.sh","topic":"elsewhere"},
           {"id":"c","base_url":"https://ntfy.example.org/","topic":"backups"}],
         "reservations":[{"topic":"pulse-squared","everyone":"deny-all"},{"topic":"alerts","everyone":"read-only"}]}
    """.trimIndent()

    @Test fun offersThisServersTopicsOnce() {
        val r = NtfyAccount.parse("ntfy.example.org", body) as NtfyTopics.Found
        assertEquals("alex", r.user)
        assertEquals(listOf(NtfyTopic("alerts", reserved = true), NtfyTopic("backups"), NtfyTopic("pulse-squared", "Pulse", reserved = true)), r.topics)
    }

    @Test fun anonymousOrNoApiFallsBackToTyping() {
        assertTrue(NtfyAccount.parse("https://ntfy.sh", """{"username":"*","role":"anonymous"}""") is NtfyTopics.Unavailable)
        assertTrue(NtfyAccount.result("https://ntfy.sh", NtfyResponse(404, "")) is NtfyTopics.Unavailable)
        assertTrue(NtfyAccount.result("https://ntfy.sh", NtfyResponse(0, failure = "UnknownHostException")) is NtfyTopics.Unavailable)
        assertEquals(NtfyTopics.Refused(401), NtfyAccount.result("https://ntfy.sh", NtfyResponse(401, """{"code":40101}""")))
    }

    @Test fun asksWithTheBearerToken() {
        val t = object : NtfyTransport {
            var seen: Pair<String, Map<String, String>>? = null
            override fun get(url: String, headers: Map<String, String>): NtfyResponse { seen = url to headers; return NtfyResponse(200, body) }
            override fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit) = NtfyResponse(-1)
        }
        val ui = NtfyAddUi(server = "https://ntfy.example.org/", signIn = SignIn.TOKEN, token = " tk_abc ")
        NtfyAccount.fetch(ui.server, ui.sub("lookup", "x"), t)
        assertEquals("https://ntfy.example.org/v1/account" to mapOf("Authorization" to "Bearer tk_abc"), t.seen)
    }

    @Test fun eachPickedTopicIsASubscriptionSharingTheSignIn() {
        val found = NtfyAccount.parse("https://ntfy.example.org", body)
        val ui = NtfyAddUi(server = "ntfy.example.org", signIn = SignIn.TOKEN, token = "tk_abc", topics = found, picked = setOf("pulse-squared", "backups"), other = "typed_one")
        var n = 0
        val subs = ui.subscriptions { "s${n++}" }
        assertEquals(listOf("backups", "pulse-squared", "typed_one"), subs.map { it.topic })
        assertEquals(listOf(null, "Pulse", null), subs.map { it.name })
        assertTrue(subs.all { it.token == "tk_abc" && it.server == "https://ntfy.example.org" && it.user == null })
        assertEquals(false, ui.copy(other = "bad topic", picked = emptySet()).canSave)
    }
}
