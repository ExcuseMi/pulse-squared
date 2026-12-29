package io.github.excusemi.pulsesquared.messages

import java.util.concurrent.ConcurrentHashMap

/**
 * A message to send: the recipients (addresses, a topic, a number, a chat ...), a subject (where the way to send has
 * one) and the text. [options]: what only one way to send reads (a web link's method and body).
 */
data class OutMessage(val to: List<String>, val subject: String, val text: String, val options: Map<String, String> = emptyMap())

/** Why a send failed, as the person reads it (and the App log says it). */
enum class SendFailure(val log: String) {
    NO_NETWORK("no network"),
    AUTH("login refused"),
    ADDRESS("address refused"),
    SERVER("server error"),
    /** Not set up: no way to send chosen, no recipient, an account without its password or server. */
    SETUP("not set up"),
    /** Android's permission for it is not given (sending SMS). */
    PERMISSION("permission missing"),
    /** The text was only placeholders that are not known now (no location): nothing left to send. */
    NO_TEXT("nothing to send"),
}

/**
 * How a send went: [Sent] when the server took it (SMTP "250"), [Unknown] when it left the app and nothing said how it
 * went (never said as sent or as not sent), else why not. [detail]: never a password or the text.
 */
sealed interface SendResult {
    data object Sent : SendResult
    data class Unknown(val detail: String = "") : SendResult
    data class Failed(val failure: SendFailure, val detail: String = "") : SendResult

    val ok: Boolean get() = this is Sent

    /** "sent", "login refused (535 5.7.8 ...)". */
    val log: String get() = when (this) {
        Sent -> "sent"
        is Unknown -> "not known whether it was sent" + (if (detail.isNotBlank()) " ($detail)" else "")
        is Failed -> failure.log + (if (detail.isNotBlank()) " ($detail)" else "")
    }
}

/**
 * One way to send a message that a feature owns ("Email: Work"). [id] is kept in the step ("email:<account>"),
 * [label] is shown in the step's editor, [logLabel] names it in the App log (never a user or an address). [send] blocks
 * no thread of the caller: it runs its own I/O.
 */
interface MessageChannel {
    val id: String
    val label: String
    val logLabel: String
    /** What kind it is: what "To" holds and which fields the step shows. */
    val kind: ChannelKind get() = ChannelKind.EMAIL
    /** Set up to send now (an account, a token, a permission); else the step says where to set it up ([setup]). */
    val ready: Boolean get() = true
    /** Where it is set up; null: nothing to set up. */
    val setup: ChannelSetup? get() = null
    suspend fun send(message: OutMessage): SendResult
}

/** Where a way to send is set up: an app page by its source key (Email), the Messages page, or a plugin's page. */
sealed interface ChannelSetup {
    data class Source(val key: String) : ChannelSetup
    data object Messages : ChannelSetup
    data class Plugin(val id: String) : ChannelSetup
}

/**
 * The ways to send that exist now, from every feature that owns an account: Email ("email"), and the Messages page's
 * ways ("messages": ntfy, Home Assistant notify, SMS, Telegram, Nextcloud Talk, a web link).
 */
object MessageChannels {
    private val sources = ConcurrentHashMap<String, () -> List<MessageChannel>>()

    /** [owner]'s channels ("email"); registering again replaces them. */
    fun register(owner: String, channels: () -> List<MessageChannel>) { sources[owner] = channels }

    fun unregister(owner: String) { sources.remove(owner) }

    /** Every channel now, by owner name then as each owner lists them. */
    fun all(): List<MessageChannel> = sources.toSortedMap().values.flatMap { runCatching { it() }.getOrDefault(emptyList()) }

    fun of(id: String?): MessageChannel? = id?.takeIf { it.isNotBlank() }?.let { k -> all().firstOrNull { it.id == k } }

    /** The step editor's choices: id to label. */
    fun choices(): List<Pair<String, String>> = all().map { it.id to it.label }
}

/** Recipients as typed: "ann@x.org, bob@y.org; carl@z.org". Pure. */
object Recipients {
    private val ADDRESS = Regex("""^[^\s@<>,;"()\[\]\\]+@[^\s@<>,;"()\[\]\\]+\.[^\s@<>,;"()\[\]\\]+$""")

    fun split(text: String?): List<String> = text.orEmpty().split(',', ';', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun valid(address: String): Boolean = ADDRESS.matches(address)

    /** A server's words with every address in them hidden: an App log line never holds a recipient. */
    fun hide(text: String): String = text.replace(Regex("""[^\s<>"',;:()]+@[^\s<>"',;:()]+"""), "<address>")
}
