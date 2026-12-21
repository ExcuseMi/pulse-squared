package io.github.excusemi.pulsesquared.providers.builtin.email

/**
 * The App log lines of Email, pure. A line names the server's host and the account's name ("Email imap.gmail.com
 * Work"). Never the user, the password, a sender, a subject or a folder's messages.
 */
object EmailLog {
    fun label(a: EmailAccount): String = "Email ${a.host.trim().ifEmpty { "?" }} ${a.shown}"

    fun ruleWord(k: RuleKind): String = when (k) {
        RuleKind.INBOX -> "inbox"
        RuleKind.SENDERS -> "important senders"
        RuleKind.FOLDER -> "folder"
        RuleKind.SUBJECT -> "subject words"
    }

    /** A short key of a failure, kept in the state: the same failure again is not logged again. Null for success. */
    fun errorKey(o: EmailOutcome): String? = when (o) {
        is EmailOutcome.Ok -> null
        is EmailOutcome.AuthFailed -> "auth"
        is EmailOutcome.NoConnection -> "net ${o.why}"
        is EmailOutcome.Failed -> "failed"
        is EmailOutcome.Invalid -> "invalid ${o.why}"
    }

    /** The line for a poll, or null when nothing is worth a line (nothing new, or the same failure as last time). */
    fun poll(a: EmailAccount, before: EmailState, o: EmailOutcome, unread: Int?): String? {
        val who = label(a)
        return when (o) {
            is EmailOutcome.Ok -> {
                val quiet = o.new == 0 && o.skipped == 0 && o.resets.isEmpty() && o.missing.isEmpty() && before.lastError == null &&
                    unread == before.unreadImportant && before.folders.isNotEmpty()
                if (quiet) null else buildString {
                    append("$who: ${o.new} new")
                    if (o.seen > 0) append(", ${o.seen} already read")
                    if (o.old > 0) append(", ${o.old} older than a day")
                    if (o.skipped > 0) append(", ${o.skipped} skipped (more than ${EmailPoller.MAX_NEW} at once)")
                    if (o.resets.isNotEmpty()) append(", ${o.resets.size} folder(s) renumbered by the server (UIDVALIDITY), started again from the newest")
                    if (o.missing.isNotEmpty()) append(", ${o.missing.size} folder(s) not found")
                    if (before.folders.isEmpty()) append(" (first look: only mail from now on)")
                    if (unread != null) append(", unread from important senders: $unread")
                    if (before.lastError != null) append(" (working again)")
                }
            }
            else -> if (errorKey(o) == before.lastError) null else failure(who, o)
        }
    }

    fun failure(who: String, o: EmailOutcome): String = when (o) {
        // The server's own words may name the user's address: hidden in the line.
        is EmailOutcome.AuthFailed -> "$who: the server refused the sign-in (${io.github.excusemi.pulsesquared.messages.Recipients.hide(o.why)}), check the user and app password"
        is EmailOutcome.NoConnection -> "$who: no connection (${o.why}), polled again as planned"
        is EmailOutcome.Failed -> "$who: failed (${io.github.excusemi.pulsesquared.messages.Recipients.hide(o.why)}), polled again as planned"
        is EmailOutcome.Invalid -> "$who: not polled, the ${o.why} is missing"
        is EmailOutcome.Ok -> "$who: ok"
    }

    fun test(a: EmailAccount, t: EmailTest): String = "${label(a)}: connection test " + when (t) {
        is EmailTest.Ok -> "ok (folders: ${t.folders.size}, IDLE ${if (t.idle) "yes" else "no"})"
        is EmailTest.Failed -> "failed (" + failure("", t.outcome).removePrefix(": ") + ")"
    }

    fun instantOn(a: EmailAccount) = "${label(a)}: instant on (IDLE on the Inbox) while the app's service runs"
    fun instantRetry(a: EmailAccount, why: String, delayMs: Long) = "${label(a)}: IDLE closed ($why), again in ${delayMs / 1000} s"
    fun instantOff(a: EmailAccount, why: String) = "${label(a)}: instant off ($why), polling only"
}
