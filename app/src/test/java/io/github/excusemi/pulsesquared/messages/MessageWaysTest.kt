package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each way to send: the request it builds (a fake network, nothing leaves the test), how an answer reads, what "To" takes. */
class MessageWaysTest {
    private class FakeNet(var reply: HttpReply = HttpReply(200)) : HttpTransport {
        val sent = mutableListOf<HttpRequest>()
        override fun send(request: HttpRequest): HttpReply { sent += request; return reply }
    }

    private val m = OutMessage(listOf("x"), "Home", "On my way \"now\"")

    @Test fun ntfyPublishesJsonToTheServerOfTheTopicsSubscriptionWithItsToken() {
        val subs = listOf(NtfySubscription("s1", "family", "https://ntfy.example.org/", token = "tk_secret"), NtfySubscription("s2", "alerts", user = "ann", password = "pw"))
        val (server, headers) = NtfySend.target("family", subs)
        assertEquals("https://ntfy.example.org", server)
        assertEquals(mapOf("Authorization" to "Bearer tk_secret"), headers)
        val r = NtfySend.request(server, headers, "family", "Home", m.text)
        assertEquals("POST", r.method)
        assertEquals("https://ntfy.example.org", r.url)
        assertEquals("""{"topic":"family","message":"On my way \"now\"","title":"Home"}""", r.body)
        // Another topic: the first subscription's server and token; none at all: ntfy.sh without one.
        assertEquals("https://ntfy.example.org", NtfySend.target("other", subs).first)
        assertEquals("https://ntfy.sh" to emptyMap<String, String>(), NtfySend.target("other", emptyList()))
        assertFalse(NtfySend.request("https://ntfy.sh", emptyMap(), "t", "", "hi").body!!.contains("title"))
    }

    @Test fun telegramSendsToTheChatAndReadsItsReasons() {
        val r = TelegramSend.request("123:ABC", "-1001", "Hi \"you\"")
        assertEquals("https://api.telegram.org/bot123:ABC/sendMessage", r.url)
        assertEquals("""{"chat_id":-1001,"text":"Hi \"you\""}""", r.body)
        assertEquals("""{"chat_id":"@my_channel","text":"x"}""", TelegramSend.request("t", "@my_channel", "x").body)
        assertEquals(SendResult.Sent, TelegramSend.result(HttpReply(200, """{"ok":true}""")))
        assertEquals(SendResult.Failed(SendFailure.AUTH, "Unauthorized"), TelegramSend.result(HttpReply(401, """{"ok":false,"description":"Unauthorized"}""")))
        assertEquals(SendResult.Failed(SendFailure.ADDRESS, "Bad Request: chat not found"),
            TelegramSend.result(HttpReply(400, """{"ok":false,"error_code":400,"description":"Bad Request: chat not found"}""")))
        assertEquals(SendFailure.ADDRESS, (TelegramSend.result(HttpReply(403, """{"description":"Forbidden: bot was blocked by the user"}""")) as SendResult.Failed).failure)
        assertEquals(SendFailure.NO_NETWORK, (TelegramSend.result(HttpReply(0, failure = "UnknownHostException")) as SendResult.Failed).failure)
    }

    @Test fun findMyChatListsTheChatsTheBotSawNewestFirst() {
        val body = """{"ok":true,"result":[
            {"update_id":1,"message":{"chat":{"id":42,"first_name":"Ann","last_name":"Peeters","type":"private"},"text":"hi"}},
            {"update_id":2,"message":{"chat":{"id":-100,"title":"Family","type":"group"},"text":"x"}},
            {"update_id":3,"message":{"chat":{"id":42,"first_name":"Ann","type":"private"},"text":"again"}}]}"""
        assertEquals(listOf(TelegramSend.Chat("42", "Ann"), TelegramSend.Chat("-100", "Family")), TelegramSend.chats(body))
        assertEquals(emptyList<TelegramSend.Chat>(), TelegramSend.chats("""{"ok":true,"result":[]}"""))
        assertEquals("https://api.telegram.org/botT/getUpdates", TelegramSend.updates("T").url)
    }

    @Test fun nextcloudTalkPostsToTheConversationWithTheAppPassword() {
        val server = TalkSend.server("cloud.example.org/")!!
        assertEquals("https://cloud.example.org", server)
        val r = TalkSend.request(server, "ann", "abcde-fghij", "k3y9t0ken", "Hi")
        assertEquals("https://cloud.example.org/ocs/v2.php/apps/spreed/api/v1/chat/k3y9t0ken", r.url)
        assertEquals("true", r.headers["OCS-APIRequest"])
        assertEquals("Basic " + Base64.getEncoder().encodeToString("ann:abcde-fghij".toByteArray()), r.headers["Authorization"])
        assertEquals("""{"message":"Hi"}""", r.body)
        assertEquals(SendResult.Sent, TalkSend.result(HttpReply(201)))
        assertEquals(SendFailure.AUTH, (TalkSend.result(HttpReply(401)) as SendResult.Failed).failure)
        assertEquals(SendFailure.ADDRESS, (TalkSend.result(HttpReply(404)) as SendResult.Failed).failure)
        assertNull(TalkSend.server("ftp://x"))
        assertNull(TalkSend.server("user@host"))
        assertFalse(MessagesSettings(talkServer = "cloud.example.org", talkUser = "ann").talkReady)
        assertTrue(MessagesSettings(talkServer = "cloud.example.org", talkUser = "ann", talkPassword = "p").talkReady)
    }

    @Test fun aWebLinkGetsOrPostsWithTheTextWhereTheTemplateSays() {
        val get = WebSend.request("https://hook.example.org/x?msg={text}", "GET", null, "On my way & co")
        assertEquals(HttpRequest("GET", "https://hook.example.org/x?msg=On%20my%20way%20%26%20co"), get)
        val plain = WebSend.request("https://hook.example.org/x", "POST", "", "Hi")
        assertEquals("Hi", plain.body)
        assertTrue(plain.contentType.startsWith("text/plain"))
        val json = WebSend.request("https://hook.example.org/x", "POST", """{"msg":"{text}","from":"watch"}""", "Say \"hi\"")
        assertEquals("""{"msg":"Say \"hi\"","from":"watch"}""", json.body)
        assertTrue(json.contentType.startsWith("application/json"))
        assertEquals("hook.example.org", WebSend.host("https://user:key@hook.example.org/secret/path?k=v"))
        assertEquals(SendFailure.SERVER, (HttpResults.of(HttpReply(500)) as SendResult.Failed).failure)
        assertEquals(SendResult.Failed(SendFailure.SETUP, "not a valid address"), HttpResults.of(HttpReply(0, failure = "not a valid address")))
    }

    @Test fun anHttpWaySendsOncePerRecipientAndOnlyWhenSetUp() = runBlocking {
        val net = FakeNet()
        var ready = false
        val ch = HttpChannel("telegram", "Telegram", "Telegram", ChannelKind.TELEGRAM, { ready }, ChannelSetup.Messages, { net },
            { to, msg -> TelegramSend.request("tok", to, msg.text) }, TelegramSend::result)
        assertEquals(SendFailure.SETUP, (ch.send(m.copy(to = listOf("1"))) as SendResult.Failed).failure)
        assertTrue(net.sent.isEmpty())
        ready = true
        assertEquals(SendResult.Sent, ch.send(m.copy(to = listOf("1", "2"))))
        assertEquals(2, net.sent.size)
        net.reply = HttpReply(400, """{"description":"Bad Request: chat not found"}""")
        assertEquals(SendFailure.ADDRESS, (ch.send(m.copy(to = listOf("3"))) as SendResult.Failed).failure)
    }

    @Test fun homeAssistantNotifyCallsTheConnectionsActionAndReadsItsAnswer() = runBlocking {
        val calls = mutableListOf<Map<String, String>>()
        var answer: Pair<Boolean, String>? = true to "notify.mobile_app_pixel"
        val ch = HaNotifyChannel("Home Assistant", { true }) { p -> calls += p; answer }
        assertEquals(SendResult.Sent, ch.send(OutMessage(listOf("notify.Mobile_App_Pixel"), "Home", "On my way")))
        assertEquals(mapOf("service" to "mobile_app_pixel", "title" to "Home", "message" to "On my way"), calls.single())
        answer = false to "Home Assistant: Service notify.x not found."
        assertEquals(SendFailure.ADDRESS, (ch.send(OutMessage(listOf("x"), "", "y")) as SendResult.Failed).failure)
        answer = false to "Home Assistant is not connected"
        assertEquals(SendFailure.NO_NETWORK, (ch.send(OutMessage(listOf("x"), "", "y")) as SendResult.Failed).failure)
        answer = null
        assertEquals(SendFailure.SETUP, (ch.send(OutMessage(listOf("x"), "", "y")) as SendResult.Failed).failure)
    }

    @Test fun whatEachWaysToTakesAndAPhoneNumberNeverInALog() {
        assertEquals(listOf("+32 470 12 34 56", "0470/123456"), ChannelKind.SMS.recipients("+32 470 12 34 56, 0470/123456"))
        assertTrue(ChannelKind.SMS.valid("+32 470 12 34 56"))
        assertFalse(ChannelKind.SMS.valid("call me"))
        assertEquals("+32470123456", Phone.clean("+32 (470) 12-34-56"))
        assertEquals("+•••••••••56", Phone.mask("+32 470 12 34 56"))
        assertEquals("number +•••••••••56 refused", Phone.hide("number +32 470 12 34 56 refused"))
        assertTrue(ChannelKind.HA.valid("notify.mobile_app_pixel"))
        assertFalse(ChannelKind.HA.valid("light.kitchen"))
        assertTrue(ChannelKind.TELEGRAM.valid("-1001234") && ChannelKind.TELEGRAM.valid("@family_chat"))
        assertTrue(ChannelKind.NTFY.valid("my-topic_1"))
        assertFalse(ChannelKind.NTFY.valid("my topic"))
        assertEquals(listOf("https://x.org/a?b=1,2"), ChannelKind.WEB.recipients(" https://x.org/a?b=1,2 "))
        assertTrue(ChannelKind.WEB.valid("https://x.org/a?b=1,2"))
        assertFalse(ChannelKind.WEB.valid("x.org"))
        assertTrue(ChannelKind.NCTALK.valid("k3y9t0ken"))
        // The step's log line holds no number even when a reason quotes one.
        val line = MessageSend.line("Watch button", "SMS", 1, "off", SendResult.Failed(SendFailure.ADDRESS, "refused +32470123456"), true)
        assertFalse(line, line.contains("470123"))
    }
}
