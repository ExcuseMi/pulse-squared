package io.github.excusemi.pulsesquared.messages

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Messages page's accounts: the Telegram bot's token and the Nextcloud Talk server, user and app password. Kept in
 * their own preference file ([MessagesRunner.SECRETS]): out of backups, exports, Remote help and logs.
 */
data class MessagesSettings(
    val telegramToken: String? = null,
    val talkServer: String? = null,
    val talkUser: String? = null,
    val talkPassword: String? = null,
) {
    val telegramReady: Boolean get() = !telegramToken.isNullOrBlank()
    val talkReady: Boolean get() = TalkSend.server(talkServer) != null && !talkUser.isNullOrBlank() && !talkPassword.isNullOrBlank()
}

class MessagesStore(private val kv: KeyValueStore) {
    fun get() = MessagesSettings(kv.get(TELEGRAM_TOKEN), kv.get(TALK_SERVER), kv.get(TALK_USER), kv.get(TALK_PASSWORD))

    /** Sets [key] to [value]; blank removes it. */
    fun set(key: String, value: String?) {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) kv.delete(key) else kv.put(key, v)
    }

    companion object {
        const val TELEGRAM_TOKEN = "telegram.token"
        const val TALK_SERVER = "talk.server"
        const val TALK_USER = "talk.user"
        const val TALK_PASSWORD = "talk.password"
    }
}

/** ntfy: a JSON publish to the server of the person's ntfy settings (their token or user and password), to a topic. Pure. */
object NtfySend {
    /** The server and its authorization for [topic]: the subscription of that topic, else the first one, else ntfy.sh without. */
    fun target(topic: String, subs: List<io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription>): Pair<String, Map<String, String>> {
        val s = subs.firstOrNull { it.topic == topic } ?: subs.firstOrNull()
        val server = s?.server?.let(io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRequest::server)
            ?: io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRequest.DEFAULT_SERVER
        return server to (s?.let(io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRequest::headers) ?: emptyMap())
    }

    fun request(server: String, headers: Map<String, String>, topic: String, title: String, text: String): HttpRequest {
        val body = buildString {
            append("{\"topic\":").append(HttpResults.json(topic)).append(",\"message\":").append(HttpResults.json(text))
            if (title.isNotBlank()) append(",\"title\":").append(HttpResults.json(title))
            append('}')
        }
        return HttpRequest("POST", server.trimEnd('/'), headers, body)
    }
}

/** Telegram: the bot's sendMessage to a chat, and getUpdates for "Find my chat". The token is in the URL: never logged. Pure. */
object TelegramSend {
    const val API = "https://api.telegram.org"

    fun request(token: String, chat: String, text: String): HttpRequest {
        val id = if (chat.startsWith("@")) HttpResults.json(chat) else chat
        return HttpRequest("POST", "$API/bot${token.trim()}/sendMessage", body = "{\"chat_id\":$id,\"text\":${HttpResults.json(text)}}")
    }

    fun updates(token: String): HttpRequest = HttpRequest("GET", "$API/bot${token.trim()}/getUpdates")

    /** Telegram's own reason ("Bad Request: chat not found"), else the HTTP code. */
    fun detail(r: HttpReply): String = runCatching {
        JsonParser.parseString(r.body).asJsonObject.get("description")?.asString
    }.getOrNull()?.take(100) ?: "HTTP ${r.code}"

    fun result(r: HttpReply): SendResult = HttpResults.of(r, addressCodes = setOf(400, 404), detail = ::detail).let {
        // 403: the bot may not write to that chat (blocked, never started): the chat, not the token.
        if (r.code == 403) SendResult.Failed(SendFailure.ADDRESS, detail(r)) else it
    }

    /** A chat the bot has seen: its id and a name to show. */
    data class Chat(val id: String, val name: String)

    /** The chats of getUpdates' answer, newest first, each once. */
    fun chats(body: String): List<Chat> = runCatching {
        val out = LinkedHashMap<String, Chat>()
        JsonParser.parseString(body).asJsonObject.getAsJsonArray("result").reversed().forEach { u ->
            val o = u.asJsonObject
            val msg = listOf("message", "edited_message", "channel_post", "my_chat_member").firstNotNullOfOrNull { k -> o.get(k)?.takeIf { it.isJsonObject }?.asJsonObject }
            val chat = msg?.get("chat")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val id = chat.get("id")?.asString ?: return@forEach
            fun s(k: String) = chat.get(k)?.takeIf { it.isJsonPrimitive }?.asString
            val name = s("title") ?: listOfNotNull(s("first_name"), s("last_name")).joinToString(" ").ifBlank { null } ?: s("username") ?: id
            out.putIfAbsent(id, Chat(id, name))
        }
        out.values.toList()
    }.getOrDefault(emptyList())
}

/** Nextcloud Talk: a chat message to a conversation by its token, with the user and an app password (Basic). Pure. */
object TalkSend {
    /** "cloud.example.org/" to "https://cloud.example.org"; null when it is not an http(s) address. */
    fun server(raw: String?): String? {
        val s = raw?.trim().orEmpty().trimEnd('/')
        if (s.isEmpty() || ' ' in s) return null
        val withScheme = if ("://" in s) s else "https://$s"
        val scheme = withScheme.substringBefore("://").lowercase()
        if (scheme != "https" && scheme != "http") return null
        val host = withScheme.substringAfter("://").substringBefore('/')
        return if (host.isBlank() || '@' in host) null else withScheme
    }

    private fun headers(user: String, password: String) = mapOf(
        "OCS-APIRequest" to "true",
        "Accept" to "application/json",
        "Authorization" to "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8)),
    )

    fun request(server: String, user: String, password: String, conversation: String, text: String): HttpRequest = HttpRequest(
        "POST", "${server.trimEnd('/')}/ocs/v2.php/apps/spreed/api/v1/chat/${URLEncoder.encode(conversation, "UTF-8")}",
        headers(user, password),
        "{\"message\":${HttpResults.json(text)}}",
    )

    /** The user's conversations, for "Pick a conversation". */
    fun rooms(server: String, user: String, password: String): HttpRequest =
        HttpRequest("GET", "${server.trimEnd('/')}/ocs/v2.php/apps/spreed/api/v4/room", headers(user, password), maxReply = ROOMS_MAX_REPLY)

    /** The list is long (each room carries its last message): cut at 4000 characters it was no JSON and read as "not Talk". */
    const val ROOMS_MAX_REPLY = 4_000_000

    /** A conversation: its token (the last part of its link) and its name. */
    data class Room(val token: String, val name: String)

    enum class RoomsProblem { NETWORK, LOGIN, NOT_TALK }

    /** The room list's answer: the conversations, or why there are none ([problem]). */
    data class Rooms(val rooms: List<Room>, val problem: RoomsProblem? = null)

    fun rooms(r: HttpReply): Rooms = when {
        r.code == 0 -> Rooms(emptyList(), if (r.failure == "not a valid address") RoomsProblem.NOT_TALK else RoomsProblem.NETWORK)
        r.code == 401 || r.code == 403 -> Rooms(emptyList(), RoomsProblem.LOGIN)
        !r.ok -> Rooms(emptyList(), RoomsProblem.NOT_TALK)
        else -> parseRooms(r.body)?.let { Rooms(it) } ?: Rooms(emptyList(), RoomsProblem.NOT_TALK)
    }

    /** ocs.data[] of the room list as conversations (token, displayName), each once; null when it is not Talk's answer. */
    fun parseRooms(body: String): List<Room>? = runCatching {
        val root = JsonParser.parseString(body.trimStart('\uFEFF')).takeIf { it.isJsonObject }?.asJsonObject ?: return@runCatching null
        // OCS v2 nests the list in ocs.data; take a bare data[] too.
        val ocs = root.get("ocs")?.takeIf { it.isJsonObject }?.asJsonObject ?: root
        val data = ocs.get("data")?.takeIf { it.isJsonArray }?.asJsonArray ?: return@runCatching null
        data.mapNotNull { e ->
            val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            fun s(k: String) = o.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
            val token = s("token") ?: return@mapNotNull null
            Room(token, s("displayName") ?: s("name") ?: token)
        }.distinctBy { it.token }
    }.getOrNull()

    /** The name of the conversation [token] names, null when it is not in [rooms] or has no name of its own. */
    fun nameOf(rooms: List<Room>, token: String): String? = rooms.firstOrNull { it.token == token.trim() }?.name?.takeIf { it != token.trim() }

    /**
     * Why the list read as "not Talk", for the App log: the code, the type, the length and the shape of the body, never
     * its words (a room list cut short or of a changed shape starts with conversation names and tokens).
     */
    fun notTalkWhy(r: HttpReply): String = "HTTP ${r.code}" + (r.failure?.let { " ($it)" } ?: "") +
        ", ${r.contentType ?: "no content type"}, ${r.body.length} chars" + (shape(r.body)?.let { ", $it" } ?: "")

    private fun shape(body: String): String? {
        val t = body.trimStart()
        return when {
            t.isEmpty() -> null
            t.startsWith("<") -> "starts as HTML or XML"
            t.startsWith("{") || t.startsWith("[") -> "starts as JSON"
            else -> "starts as text"
        }
    }

    /** 201 is Talk's "sent"; 404: no such conversation (or not in it); 412: the conversation is read-only or a lobby. */
    fun result(r: HttpReply): SendResult = HttpResults.of(r, addressCodes = setOf(404, 412))
}

/** A web link: GET or POST to the address; `{text}` in it (URL encoded) or in the body template is the message. Pure. */
object WebSend {
    const val GET = "GET"
    const val POST = "POST"
    const val TEXT = "{text}"

    fun request(url: String, method: String, bodyTemplate: String?, text: String): HttpRequest {
        val u = url.trim().replace(TEXT, URLEncoder.encode(text, "UTF-8").replace("+", "%20"))
        if (method.uppercase() == GET) return HttpRequest(GET, u)
        val t = bodyTemplate?.trim().orEmpty()
        return when {
            t.isEmpty() -> HttpRequest(POST, u, body = text, contentType = "text/plain; charset=utf-8")
            // A JSON body gets the text as a JSON string's inside.
            isJson(t) -> HttpRequest(POST, u, body = t.replace(TEXT, HttpResults.json(text).removeSurrounding("\"")))
            else -> HttpRequest(POST, u, body = t.replace(TEXT, text), contentType = "text/plain; charset=utf-8")
        }
    }

    /**
     * Whether body template [t] is JSON: an object or array once `{text}` is a letter. "{text}" or "{text} (from my
     * watch)" starts with a brace but is plain text.
     */
    fun isJson(t: String): Boolean {
        if (!t.startsWith("{") && !t.startsWith("[")) return false
        return runCatching { JsonParser.parseString(t.replace(TEXT, "x")).let { it.isJsonObject || it.isJsonArray } }.getOrDefault(false)
    }

    /** The host alone, for the log: a web link's path and query may hold a key. */
    fun host(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?').substringAfter('@')
}

/** A way to send over HTTP: each recipient one request, built by [build]; the first failure is the result. */
class HttpChannel(
    override val id: String,
    override val label: String,
    override val logLabel: String,
    override val kind: ChannelKind,
    private val isReady: () -> Boolean,
    override val setup: ChannelSetup?,
    private val transport: () -> HttpTransport,
    private val build: (to: String, m: OutMessage) -> HttpRequest?,
    private val result: (HttpReply) -> SendResult = { HttpResults.of(it) },
) : MessageChannel {
    override val ready: Boolean get() = isReady()

    override suspend fun send(message: OutMessage): SendResult = withContext(Dispatchers.IO) {
        if (!ready) return@withContext SendResult.Failed(SendFailure.SETUP, "$logLabel is not set up")
        HttpResults.all(message.to.map { to ->
            val r = build(to, message) ?: return@map SendResult.Failed(SendFailure.SETUP, "$logLabel is not set up")
            result(transport().send(r))
        })
    }
}

/**
 * Home Assistant notify: the Home Assistant connection's notify action (`notify.<service>`) through its websocket.
 * [run] calls it with the service, title and message; null when the connection is off.
 */
class HaNotifyChannel(
    override val label: String,
    private val isReady: () -> Boolean,
    private val run: suspend (Map<String, String>) -> Pair<Boolean, String>?,
) : MessageChannel {
    override val id = ChannelKind.HA.id
    override val logLabel = "Home Assistant notify"
    override val kind = ChannelKind.HA
    override val ready: Boolean get() = isReady()
    override val setup: ChannelSetup = ChannelSetup.Plugin(HA_PLUGIN)

    override suspend fun send(message: OutMessage): SendResult = HttpResults.all(message.to.map { to ->
        val r = run(params(to, message)) ?: return@map SendResult.Failed(SendFailure.SETUP, "the Home Assistant connection is off")
        when {
            r.first -> SendResult.Sent
            r.second.contains("not connected", ignoreCase = true) || r.second.contains("not reached", ignoreCase = true) ->
                SendResult.Failed(SendFailure.NO_NETWORK, r.second.take(100))
            r.second.contains("not found", ignoreCase = true) -> SendResult.Failed(SendFailure.ADDRESS, r.second.take(100))
            else -> SendResult.Failed(SendFailure.SERVER, r.second.take(100))
        }
    })

    companion object {
        const val HA_PLUGIN = "home_assistant_mqtt"
        /** The Home Assistant connection's notify action (not listed as a step of its own). */
        const val ACTION = "notify"

        /** The action's fields: the service without "notify.", the title, the message. */
        fun params(to: String, m: OutMessage): Map<String, String> =
            mapOf("service" to to.trim().lowercase().removePrefix("notify."), "title" to m.subject, "message" to m.text)
    }
}
