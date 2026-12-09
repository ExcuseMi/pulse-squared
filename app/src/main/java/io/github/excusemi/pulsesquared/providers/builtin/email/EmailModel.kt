package io.github.excusemi.pulsesquared.providers.builtin.email

/**
 * The mail services with known IMAP and sending (SMTP) servers; [CUSTOM]: any other, hosts and ports typed. Sending
 * uses the same address and app password: Gmail TLS at once on 465, Outlook and iCloud STARTTLS on 587.
 */
enum class EmailPreset(val host: String?, val label: String, val smtp: SmtpServer? = null) {
    GMAIL("imap.gmail.com", "Gmail", SmtpServer("smtp.gmail.com", 465, SmtpSecurity.TLS)),
    OUTLOOK("outlook.office365.com", "Outlook", SmtpServer("smtp-mail.outlook.com", 587, SmtpSecurity.STARTTLS)),
    ICLOUD("imap.mail.me.com", "iCloud", SmtpServer("smtp.mail.me.com", 587, SmtpSecurity.STARTTLS)),
    CUSTOM(null, "Mail");

    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: CUSTOM
    }
}

/**
 * One mail account: IMAP over TLS at [host]:[port] with [user] and an app [password] (both secrets: kept in their own
 * prefs file, out of backups, exports, logs and Remote help). [name] is what the person calls it ("Work"), shown as
 * the app on the watch. [instant]: IDLE on the Inbox while the app's service holds the watch link.
 */
data class EmailAccount(
    val id: String,
    val name: String = "",
    val preset: EmailPreset = EmailPreset.CUSTOM,
    val host: String = "",
    val port: Int = DEFAULT_PORT,
    val user: String? = null,
    val password: String? = null,
    val instant: Boolean = false,
    val rules: List<EmailRule> = listOf(EmailRule.inbox()),
    /** The sending server of a custom account ([EmailPreset.CUSTOM]); a preset has its own. 0: [SmtpServer.SUBMISSION_PORT]. */
    val smtpHost: String = "",
    val smtpPort: Int = 0,
) {
    /** Where mail is sent from: the preset's server, or the one typed; null when none is set. */
    val smtp: SmtpServer? get() = preset.smtp ?: smtpHost.trim().takeIf { it.isNotEmpty() }?.let { SmtpServer.of(it, smtpPort.takeIf { p -> p in 1..65535 } ?: SmtpServer.SUBMISSION_PORT) }

    /** The name on the watch and in lists: the person's, else the service's ("Gmail"), else "Mail". */
    val shown: String get() = name.trim().ifEmpty { preset.label }

    fun rule(id: String) = rules.firstOrNull { it.id == id }

    companion object {
        const val DEFAULT_PORT = 993
    }
}

/** What a rule matches; each rule is a source of its own. */
enum class RuleKind { INBOX, SENDERS, FOLDER, SUBJECT }

/**
 * One rule of an account, a source of its own: new mail in [folder] that matches [values] (senders: addresses or
 * domains; subject: words; inbox and folder: any).
 */
data class EmailRule(
    val id: String,
    val kind: RuleKind,
    val folder: String = INBOX,
    val values: List<String> = emptyList(),
) {
    /** Whether a new message in [folder] from [from] with [subject] matches. */
    fun matches(from: MailAddress?, subject: String): Boolean = when (kind) {
        RuleKind.INBOX, RuleKind.FOLDER -> true
        RuleKind.SENDERS -> from != null && EmailRules.senderMatches(values, from.address)
        RuleKind.SUBJECT -> EmailRules.subjectMatches(values, subject)
    }

    companion object {
        const val INBOX = "INBOX"
        /** The default rule of a new account: new mail in the Inbox (its source starts off). */
        const val INBOX_ID = "inbox"

        fun inbox() = EmailRule(INBOX_ID, RuleKind.INBOX)
    }
}

/** Pure matching of the rules. */
object EmailRules {
    /** "ann@example.org" exactly, or a domain ("example.org", "@example.org") and its subdomains. */
    fun senderMatches(entries: List<String>, address: String): Boolean {
        val a = address.trim().lowercase()
        if (a.isEmpty()) return false
        val domain = a.substringAfterLast('@', "")
        return entries.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.any { e ->
            when {
                e.startsWith("@") -> domain == e.drop(1) || domain.endsWith("." + e.drop(1))
                '@' in e -> a == e
                else -> domain == e || domain.endsWith(".$e")
            }
        }
    }

    /** Any of [words] in [subject], ignoring case; no words: nothing matches. */
    fun subjectMatches(words: List<String>, subject: String): Boolean =
        words.map { it.trim() }.filter { it.isNotEmpty() }.any { subject.contains(it, ignoreCase = true) }

    /** "ann@x.org, example.org; bob@y" to its entries. */
    fun split(text: String): List<String> = text.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

/** What the app keeps per folder: its UIDVALIDITY and the highest UID already looked at. */
data class FolderState(val uidValidity: Long, val lastUid: Long)

/**
 * What the app keeps per account between polls: per folder ([FolderState], keyed by the folder's raw name), the last
 * error (a failure is logged once, not every poll), the last poll and the unread-important count.
 */
data class EmailState(
    val folders: Map<String, FolderState> = emptyMap(),
    val lastError: String? = null,
    val lastPollMs: Long? = null,
    val lastOkMs: Long? = null,
    val unreadImportant: Int? = null,
)

/** How a poll went. */
sealed interface EmailOutcome {
    /** [new]: messages handed on; [seen]: new but already read elsewhere; [old]: new here but older than a day. */
    data class Ok(val new: Int, val seen: Int, val old: Int, val skipped: Int, val resets: List<String>, val missing: List<String>) : EmailOutcome
    /** The server refused the user or the app password. */
    data class AuthFailed(val why: String) : EmailOutcome
    data class NoConnection(val why: String) : EmailOutcome
    data class Failed(val why: String) : EmailOutcome
    /** The account itself is not usable (no host, user or password). */
    data class Invalid(val why: String) : EmailOutcome
}

/** A message to hand on, for the rule it matched. */
data class EmailHit(val ruleId: String, val message: io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage)

data class EmailPollResult(val hits: List<EmailHit>, val state: EmailState, val outcome: EmailOutcome, val unreadImportant: Boolean?)

/** What a test of the connection found: the folders, or why it failed. */
sealed interface EmailTest {
    data class Ok(val folders: List<ImapFolder>, val idle: Boolean) : EmailTest
    data class Failed(val outcome: EmailOutcome) : EmailTest
}
