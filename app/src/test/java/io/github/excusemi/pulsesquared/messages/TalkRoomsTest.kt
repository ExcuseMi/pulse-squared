package io.github.excusemi.pulsesquared.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Nextcloud Talk's room list: the request, the conversations read from its answer, and why there are none. */
class TalkRoomsTest {
    private val body = """{"ocs":{"meta":{"status":"ok","statuscode":200},"data":[
        {"id":1,"token":"k3y9t0ken","type":2,"name":"family","displayName":"Family"},
        {"id":2,"token":"abc123","type":1,"name":"ann","displayName":"Ann"},
        {"id":3,"token":"abc123","displayName":"Ann again"},
        {"id":4,"token":"","displayName":"No token"},
        {"id":5,"token":"n0name","name":"plain"},
        "not an object"
    ]}}"""

    @Test fun request() {
        val r = TalkSend.rooms("https://cloud.example.org/", "ann", "app-pw")
        assertEquals("GET", r.method)
        assertEquals("https://cloud.example.org/ocs/v2.php/apps/spreed/api/v4/room", r.url)
        assertEquals("true", r.headers["OCS-APIRequest"])
        assertEquals("application/json", r.headers["Accept"])
        assertEquals("Basic " + java.util.Base64.getEncoder().encodeToString("ann:app-pw".toByteArray()), r.headers["Authorization"])
        assertNull(r.body)
    }

    @Test fun parsesTokensAndNames() {
        assertEquals(listOf(TalkSend.Room("k3y9t0ken", "Family"), TalkSend.Room("abc123", "Ann"), TalkSend.Room("n0name", "plain")),
            TalkSend.parseRooms(body))
        assertEquals(emptyList<TalkSend.Room>(), TalkSend.parseRooms("""{"ocs":{"data":[]}}"""))
    }

    @Test fun notTalk() {
        assertNull(TalkSend.parseRooms("<html>Nextcloud</html>"))
        assertNull(TalkSend.parseRooms("""{"status":"ok"}"""))
        assertEquals(TalkSend.RoomsProblem.NOT_TALK, TalkSend.rooms(HttpReply(200, "<html></html>")).problem)
        assertEquals(TalkSend.RoomsProblem.NOT_TALK, TalkSend.rooms(HttpReply(404, "")).problem)
    }

    /** A real v4 answer: numeric ids, nulls, nested lastMessage objects, unicode names, and far longer than a send's answer. */
    private fun room(id: Int, token: String, display: String?, name: String?) = """{"id":$id,"token":"$token","type":${if (id % 2 == 0) 1 else 2},
        "name":${name?.let { "\"$it\"" } ?: "null"},"displayName":${display?.let { "\"$it\"" } ?: "null"},"objectType":"","objectId":"",
        "participantType":1,"readOnly":0,"hasPassword":false,"hasCall":false,"lastActivity":1733480000,"unreadMessages":${id * 3},
        "description":null,"status":null,"statusIcon":null,"statusMessage":null,"lastReadMessage":${id * 100},
        "lastMessage":{"id":${id * 100},"token":"$token","actorType":"users","actorId":"ann","actorDisplayName":"Ann",
          "timestamp":1733480000,"message":"Hallo {mention-user1} 👋 ${"x".repeat(300)}","messageParameters":{"mention-user1":{"type":"user","id":"bob","name":"Bob"}},
          "systemMessage":"","messageType":"comment","isReplyable":true,"reactions":{"👍":2},"markdown":true,"parent":null},
        "capabilities":{"config":{"chat":{"max-length":32000}}},"attendeePermissions":0,"breakoutRoomMode":0,"recordingConsent":0}"""
    private val v4 = """{"ocs":{"meta":{"status":"ok","statuscode":200,"message":"OK"},"data":[""" + listOf(
        room(11, "abcd2345", "Family 🏠", "family"), room(12, "a1b2c3d4", "Jürgen Müller", "jurgen"), room(13, "zz9yy8xx", null, "groepje"),
        room(14, "t0k3n000", "Ëlla & Zoë", null), room(15, "noname00", null, null),
    ).joinToString(",") + """]}}"""

    @Test fun readsARealListLongerThanASendsAnswer() {
        assert(v4.length > 4000)
        assertEquals(listOf(TalkSend.Room("abcd2345", "Family 🏠"), TalkSend.Room("a1b2c3d4", "Jürgen Müller"), TalkSend.Room("zz9yy8xx", "groepje"),
            TalkSend.Room("t0k3n000", "Ëlla & Zoë"), TalkSend.Room("noname00", "noname00")), TalkSend.parseRooms(v4))
        // The list request keeps the whole answer; cut at a send's 4000 characters it was no JSON ("not Talk").
        val r = TalkSend.rooms("https://cloud.example.org", "ann", "app-pw")
        assert(r.maxReply >= 1_000_000)
        assertEquals(TalkSend.RoomsProblem.NOT_TALK, TalkSend.rooms(HttpReply(200, v4.take(4000))).problem)
        assertEquals(5, TalkSend.rooms(HttpReply(200, v4)).rooms.size)
        // A byte order mark before the JSON is no reason to fail.
        assertEquals(5, TalkSend.parseRooms("﻿" + v4)?.size)
    }

    @Test fun aRoomsNameForItsCode() {
        val rooms = TalkSend.parseRooms(v4)!!
        assertEquals("Family 🏠", TalkSend.nameOf(rooms, "abcd2345"))
        assertEquals("Family 🏠", TalkSend.nameOf(rooms, " abcd2345 "))
        assertNull(TalkSend.nameOf(rooms, "noname00"))
        assertNull(TalkSend.nameOf(rooms, "unknown1"))
    }

    @Test fun notTalkSaysWhyWithoutTheWholeReply() {
        val why = TalkSend.notTalkWhy(HttpReply(200, "<html>\n<head><title>Login</title></head>" + "y".repeat(500), contentType = "text/html; charset=UTF-8"))
        assertEquals("HTTP 200, text/html; charset=UTF-8, 540 chars, starts as HTML or XML", why)
        // Review 12-18 05-M6: a room list cut short names no conversation in the log.
        val cut = TalkSend.notTalkWhy(HttpReply(200, """{"ocs":{"data":[{"token":"abc123","displayName":"Family chat""", contentType = "application/json"))
        assertEquals("HTTP 200, application/json, 60 chars, starts as JSON", cut)
        assertEquals("HTTP 404, no content type, 0 chars", TalkSend.notTalkWhy(HttpReply(404)))
    }

    @Test fun problems() {
        assertEquals(TalkSend.RoomsProblem.NETWORK, TalkSend.rooms(HttpReply(0, failure = "UnknownHostException")).problem)
        assertEquals(TalkSend.RoomsProblem.LOGIN, TalkSend.rooms(HttpReply(401)).problem)
        assertEquals(TalkSend.RoomsProblem.LOGIN, TalkSend.rooms(HttpReply(403)).problem)
        val ok = TalkSend.rooms(HttpReply(200, body))
        assertNull(ok.problem)
        assertEquals(3, ok.rooms.size)
    }
}
