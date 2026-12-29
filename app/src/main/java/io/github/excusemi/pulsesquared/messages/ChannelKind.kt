package io.github.excusemi.pulsesquared.messages

/**
 * The kinds of ways to send, each with what its "To" holds: email addresses, ntfy topics, a Home Assistant notify
 * service, phone numbers, Telegram chats, a Nextcloud Talk conversation or one web address. [id] is the channel id of
 * the Messages page's ways (email accounts keep "email:<account>"). Pure.
 */
enum class ChannelKind(val id: String) {
    EMAIL("email"), NTFY("ntfy"), HA("ha"), SMS("sms"), TELEGRAM("telegram"), NCTALK("nctalk"), WEB("web");

    /** Whether the step's subject is sent (as the subject, or as a title). */
    val subject: Boolean get() = this == EMAIL || this == NTFY || this == HA

    /** Its recipient is a code picked by name: only here a kept [MessageStep.TO_NAME] is shown, beside the code. */
    val named: Boolean get() = this == TELEGRAM || this == NCTALK

    /** A message without any text cannot be sent this way (the others send a title, a subject or an empty body). */
    val needsText: Boolean get() = this == SMS || this == TELEGRAM || this == NCTALK

    /** The recipients as typed: several (comma separated) or one whole text (a web address may hold commas). */
    fun recipients(text: String?): List<String> = when (this) {
        WEB -> listOfNotNull(text?.trim()?.takeIf { it.isNotEmpty() })
        // A number is often written with spaces: only commas, semicolons and lines part numbers.
        SMS -> text.orEmpty().split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        else -> Recipients.split(text)
    }

    fun valid(to: String): Boolean = when (this) {
        EMAIL -> Recipients.valid(to)
        NTFY -> NTFY_TOPIC.matches(to)
        HA -> HA_SERVICE.matches(to.lowercase())
        SMS -> Phone.valid(to)
        TELEGRAM -> TELEGRAM_CHAT.matches(to)
        NCTALK -> TALK_TOKEN.matches(to)
        WEB -> WEB_URL.matches(to)
    }

    companion object {
        private val NTFY_TOPIC = Regex("^[-_A-Za-z0-9]{1,64}$")
        private val HA_SERVICE = Regex("^(notify\\.)?[a-z0-9_]{1,100}$")
        private val TELEGRAM_CHAT = Regex("^(-?[0-9]{1,20}|@[A-Za-z0-9_]{5,32})$")
        private val TALK_TOKEN = Regex("^[A-Za-z0-9]{4,32}$")
        private val WEB_URL = Regex("^(?i)https?://[^\\s/?#]+[^\\s]*$")

        fun of(id: String?): ChannelKind? = entries.firstOrNull { it.id == id }
    }
}

/** Phone numbers as typed ("+32 470 12 34 56", "0470/12.34.56"): checked, cleaned for sending, masked for a log. Pure. */
object Phone {
    /** The number with only its digits and a leading "+". */
    fun clean(raw: String): String {
        val t = raw.trim()
        val digits = t.filter(Char::isDigit)
        return if (t.startsWith("+")) "+$digits" else digits
    }

    fun valid(raw: String): Boolean {
        if (raw.any { !(it.isDigit() || it in " +-./()") }) return false
        if (raw.trim().drop(1).contains('+')) return false
        return clean(raw).count(Char::isDigit) in 3..20
    }

    /** "+32470123456" to "+•••••••••56": only the last two digits, so a log never holds a number. */
    fun mask(raw: String): String {
        val c = clean(raw)
        val plus = if (c.startsWith("+")) "+" else ""
        val d = c.removePrefix("+")
        return if (d.length <= 2) plus + "•".repeat(d.length) else plus + "•".repeat(d.length - 2) + d.takeLast(2)
    }

    /** Every number of 8 or more digits in a text masked (a server's words that quote one; not a "550 5.1.1" code). */
    fun hide(text: String): String = text.replace(Regex("""\+?[0-9][0-9 ()./-]{4,}[0-9]""")) { m ->
        if (m.value.count(Char::isDigit) >= 8) mask(m.value) else m.value
    }
}
