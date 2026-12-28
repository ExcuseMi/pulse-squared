package io.github.excusemi.pulsesquared.messages

import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** The fields of the "Send a message" step (kept as text in the step, like every action's fields). */
object MessageStep {
    const val CHANNEL = "channel"
    const val TO = "to"
    /** The name of the picked recipient (a Talk conversation's or a Telegram chat's name for its code in [TO]), shown beside the code; never taken from a shared setup. */
    const val TO_NAME = "to_name"
    const val SUBJECT = "subject"
    const val TEXT = "text"
    const val LOCATION = "location"
    /** The place {distance} is to (a place id of [io.github.excusemi.pulsesquared.phoneevents.PhonePlaces]); none kept: Home. */
    const val ZONE = "zone"
    /** A web link's method (GET or POST) and its body template (`{text}` is the message). */
    const val METHOD = "method"
    const val BODY = "body"

    /** A switch of older steps: "false" keeps the watch out of that result, read as the pattern None. */
    const val TELL_SENT = "tell_sent"
    const val TELL_FAILED = "tell_failed"

    /**
     * How the watch is told after the send (pattern ids): when it went, when it failed. A new step is made with None
     * for sent (the action's default); a step without the field reads Normal and Important ([patternOf]).
     * [io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE]: not told.
     */
    const val SENT_PATTERN = "pattern_sent"
    const val FAILED_PATTERN = "pattern_failed"

    /** Whether the watch is told of the result. */
    fun tells(params: Map<String, String>, ok: Boolean): Boolean = choiceOf(params, ok) != io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE

    /** The step's choice for the result: None, or the pattern (Normal when sent, Important when not, unless set). */
    fun choiceOf(params: Map<String, String>, ok: Boolean): String =
        if (params[if (ok) TELL_SENT else TELL_FAILED] == "false") io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE
        else patternOf(params, ok)

    /** The params with each result's choice as its pattern field, for the rows. */
    fun shown(params: Map<String, String>): Map<String, String> = params + mapOf(SENT_PATTERN to choiceOf(params, true), FAILED_PATTERN to choiceOf(params, false))

    /** [params] with the result's choice [value] set: the pattern field holds it, an older switch goes. */
    fun choose(params: Map<String, String>, field: String, value: String): Map<String, String> = when (field) {
        SENT_PATTERN -> params - TELL_SENT + (SENT_PATTERN to value)
        FAILED_PATTERN -> params - TELL_FAILED + (FAILED_PATTERN to value)
        else -> params + (field to value)
    }

    /** The pattern of the step's [params] for the result: Normal when sent, Important when not, unless set. */
    fun patternOf(params: Map<String, String>, ok: Boolean): String =
        if (ok) params[SENT_PATTERN] ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL
        else params[FAILED_PATTERN] ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT
}

/** A map link to [lat],[lon] (OpenStreetMap: no account, opens in any browser or map app). Pure. */
object MapLink {
    fun of(lat: Double, lon: Double): String {
        val a = String.format(Locale.ROOT, "%.5f", lat)
        val o = String.format(Locale.ROOT, "%.5f", lon)
        return "https://www.openstreetmap.org/?mlat=$a&mlon=$o#map=17/$a/$o"
    }
}

/**
 * "Add location": the phone's position as a map link, by how old it is. A current one alone; one up to [RECENT_MS]
 * old with its age said, so the recipient knows it may be behind; an older one is not sent as where the phone is. Pure.
 */
object MessageLocation {
    /** As fresh as the placeholders' location ([MessagesRunner.FRESH_MS]): the link alone. */
    const val FRESH_MS = MessagesRunner.FRESH_MS
    /** The oldest position that is sent, with its age. */
    const val RECENT_MS = 30 * 60_000L

    /** The link for a position [ageMs] old (null: not known, taken as current), with [ageLine] (its minutes) when older than [FRESH_MS]; null when too old. */
    fun text(lat: Double, lon: Double, ageMs: Long?, ageLine: (Long) -> String): String? = when {
        ageMs == null || ageMs <= FRESH_MS -> MapLink.of(lat, lon)
        ageMs <= RECENT_MS -> MapLink.of(lat, lon) + "\n" + ageLine((ageMs + 59_999) / 60_000)
        else -> null
    }
}

/**
 * What a "Send a message" step sends, made of its fields and what the phone knows of its place. The one maker: a send
 * ([MessageSend]) and the preview on the routine's page both use it, so they cannot differ. Pure.
 */
object MessageText {
    /**
     * [left]: the placeholders not known, whose part of the sentence is out; [filled]: the same for the log; [nothing]:
     * a text is needed and there is none left to send.
     */
    data class Made(val subject: String, val text: String, val options: Map<String, String>, val left: Set<String>, val filled: String?, val nothing: Boolean)

    /** A web body's "{text}" is the message, filled by the web link, not a placeholder. */
    private val KEEP_BODY = setOf(WebSend.TEXT.removeSurrounding("{", "}"))

    /** A subject or body this way of sending does not use (hidden on the step) asks for no location. */
    private fun subject(params: Map<String, String>, kind: ChannelKind) = if (kind.subject) params[MessageStep.SUBJECT].orEmpty().trim() else ""
    private fun body(params: Map<String, String>, kind: ChannelKind) = if (kind == ChannelKind.WEB) params[MessageStep.BODY].orEmpty() else ""

    /** Whether the texts say where the phone is or how far. */
    fun asksPlace(params: Map<String, String>, kind: ChannelKind): Boolean =
        listOf(params[MessageStep.TEXT].orEmpty(), subject(params, kind), body(params, kind)).any { t -> MessagePlaceholders.NAMES.any { MessagePlaceholders.token(it) in t } }

    /** Whether the map link goes with it. */
    fun asksLink(params: Map<String, String>): Boolean = params[MessageStep.LOCATION].toBoolean()

    /** [why]: an email's subject when it has none; [values]: the placeholders' (null: no location); [link]: the map link (null: none). */
    fun make(params: Map<String, String>, kind: ChannelKind, why: String, values: Map<String, String>?, link: String?): Made {
        var text = params[MessageStep.TEXT].orEmpty().trim()
        var subject = subject(params, kind)
        var body = body(params, kind)
        val hadPlaceholders = MessagePlaceholders.uses(text)
        val used = MessagePlaceholders.tokens(text) + MessagePlaceholders.tokens(subject) + MessagePlaceholders.tokens(body, KEEP_BODY)
        val left = used.filterTo(LinkedHashSet()) { values?.get(it).isNullOrEmpty() }
        val v = values ?: emptyMap()
        text = MessagePlaceholders.fill(text, v)
        subject = MessagePlaceholders.fill(subject, v)
        body = MessagePlaceholders.fill(body, v, KEEP_BODY)
        if (link != null) text = if (text.isEmpty()) link else "$text\n\n$link"
        if (kind == ChannelKind.EMAIL) subject = subject.ifEmpty { why }
        return Made(subject, text,
            options = if (kind == ChannelKind.WEB) mapOf(MessageStep.METHOD to (params[MessageStep.METHOD] ?: WebSend.POST), MessageStep.BODY to body) else emptyMap(),
            left = left,
            filled = when {
                used.isEmpty() -> null
                values == null -> "placeholders left out (no location)"
                left.isEmpty() -> "placeholders filled"
                else -> "placeholders filled, ${left.joinToString("/")} left out (not known)"
            },
            // Every clause held a placeholder not known now: an empty message is no message. Only the location was
            // asked for and there is none: nothing left either, where a text is needed.
            nothing = text.isBlank() && (hadPlaceholders || (asksLink(params) && link == null && kind.needsText)))
    }

    /** [made] as the receiver at [to] gets it: its subject or title (empty: none) and its text; for a web link what is posted, or the address asked for. */
    fun received(made: Made, kind: ChannelKind, to: String): Pair<String, String> =
        if (kind != ChannelKind.WEB) made.subject to made.text
        else WebSend.request(to, made.options[MessageStep.METHOD] ?: WebSend.POST, made.options[MessageStep.BODY], made.text).let { "" to (it.body ?: it.url) }
}

/** How one send went: the result, how many recipients, and the buzz on the watch (null: none asked, false: not written). */
data class SendOutcome(val result: SendResult, val recipients: Int, val buzzed: Boolean? = null)

/**
 * Runs the "Send a message" step: the chosen way to send, the recipients, the text (with a map link to the phone's
 * place when asked and allowed), then the watch buzzes by the step's pattern for sent or not sent where its switch says so, then one App log line (way to
 * send, recipient count, result; never the text, an address or a password). Pure but for what is passed in.
 */
class MessageSend(
    private val channel: (String?) -> MessageChannel?,
    /** The phone's place as a map link; null without location access or a fix. */
    private val location: suspend () -> String?,
    /** Buzzes the watch by the pattern for the result; false when it could not (no watch connected). */
    private val buzz: suspend (SendResult) -> Boolean,
    private val log: (String) -> Unit,
    /** The placeholders' values ({near}, {distance} to the step's place id, null: Home; an unknown one empty); null without a location. Asked only when the text has one. */
    private val placeholders: suspend (String?) -> Map<String, String>? = { null },
) {
    /** [why]: the routine's trigger ("Phone Finder") or "test"; [feedback]: buzz the watch after it; [title]: an email's subject when it has none. */
    suspend fun run(params: Map<String, String>, why: String, feedback: Boolean = true, title: String = why): SendOutcome {
        val ch = channel(params[MessageStep.CHANNEL])
        val kind = ch?.kind ?: ChannelKind.EMAIL
        val to = kind.recipients(params[MessageStep.TO])
        var place = "off"
        var filled: String? = null
        val result: SendResult = when {
            ch == null -> SendResult.Failed(SendFailure.SETUP, "no way to send chosen")
            !ch.ready -> if (kind == ChannelKind.SMS) SendResult.Failed(SendFailure.PERMISSION, "sending SMS is not allowed")
                else SendResult.Failed(SendFailure.SETUP, "${ch.logLabel} is not set up")
            to.isEmpty() -> SendResult.Failed(SendFailure.SETUP, "no recipient")
            to.any { !kind.valid(it) } -> SendResult.Failed(SendFailure.ADDRESS,
                "${to.count { !kind.valid(it) }} " + if (kind == ChannelKind.EMAIL) "not an address" else "not valid")
            else -> {
                val values = if (!MessageText.asksPlace(params, kind)) emptyMap() else try { placeholders(params[MessageStep.ZONE]) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                val link = if (!MessageText.asksLink(params)) null else try { location() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                val made = MessageText.make(params, kind, title, values, link)
                filled = made.filled
                if (MessageText.asksLink(params)) place = if (link == null) "not available" else "added"
                if (made.nothing) SendResult.Failed(SendFailure.NO_TEXT, "every part of the message needs what is not known")
                else try { ch.send(OutMessage(to, made.subject, made.text, made.options)) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                    SendResult.Failed(SendFailure.SERVER, e.javaClass.simpleName)
                }
            }
        }
        // Not known: neither "sent" nor "not sent" is true on the watch.
        val tell = feedback && result !is SendResult.Unknown && MessageStep.tells(params, result.ok)
        val buzzed = if (tell) {
            try { buzz(result) } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
        } else null
        log(line(why, ch?.logLabel, to.size, place, result, buzzed, filled, untold = feedback && !tell))
        return SendOutcome(result, to.size, buzzed)
    }

    companion object {
        /** "Send a message (Phone Finder): email Work, 2 recipients, location added: sent; watch buzzed (sent pattern)". */
        /** [untold]: the step's switch keeps the watch out of it ("watch not told (sent)"). */
        fun line(why: String, channel: String?, recipients: Int, place: String, result: SendResult, buzzed: Boolean?, placeholders: String? = null,
            untold: Boolean = false): String = buildString {
            append("Send a message ($why): ${channel ?: "no way to send"}, $recipients recipient${if (recipients == 1) "" else "s"}")
            if (place != "off") append(", location $place")
            placeholders?.let { append(", ").append(it) }
            append(": ").append(Phone.hide(Recipients.hide(result.log)))
            when (buzzed) {
                null -> if (untold) append("; watch not told (${if (result.ok) "sent" else if (result is SendResult.Unknown) "not known" else "not sent"})")
                true -> append("; watch buzzed (${if (result.ok) "sent" else "not sent"} pattern)")
                false -> append("; watch not buzzed (not connected)")
            }
        }
    }
}
