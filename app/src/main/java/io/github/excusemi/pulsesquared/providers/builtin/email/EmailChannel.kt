package io.github.excusemi.pulsesquared.providers.builtin.email

import io.github.excusemi.pulsesquared.messages.MessageChannel
import io.github.excusemi.pulsesquared.messages.OutMessage
import io.github.excusemi.pulsesquared.messages.Recipients
import io.github.excusemi.pulsesquared.messages.SendFailure
import io.github.excusemi.pulsesquared.messages.SendResult
import java.io.IOException
import java.security.SecureRandom
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sending one message from an account over SMTP, with the account's address and app password. Blocking. */
object EmailSend {
    fun send(a: EmailAccount, m: OutMessage, connector: SmtpConnector, now: ZonedDateTime = ZonedDateTime.now()): SendResult {
        val server = a.smtp ?: return SendResult.Failed(SendFailure.SETUP, "no sending server")
        val user = a.user?.trim()?.takeIf { it.isNotEmpty() } ?: return SendResult.Failed(SendFailure.SETUP, "the address is missing")
        val password = a.password?.takeIf { it.isNotEmpty() } ?: return SendResult.Failed(SendFailure.SETUP, "the app password is missing")
        if (m.to.isEmpty()) return SendResult.Failed(SendFailure.SETUP, "no recipient")
        val from = if ('@' in user) user else "$user@${server.host.substringAfter('.')}"
        return try {
            SmtpClient(connector.open(server)).use { c ->
                c.greet()
                c.ehlo()
                if (server.security == SmtpSecurity.STARTTLS) c.startTls(server.host)
                c.login(user, password)
                c.mailFrom(from)
                m.to.forEach(c::rcptTo)
                c.data(MailText.build(from, m.to, m.subject, m.text, now, messageId(from)))
                c.quit()
            }
            SendResult.Sent
        } catch (e: Throwable) { failure(e) }
    }

    /** A failure as the person reads it; the server's words without any address. */
    fun failure(e: Throwable): SendResult.Failed = when {
        e is SmtpException && e.kind == SmtpException.Kind.AUTH -> SendResult.Failed(SendFailure.AUTH, detail(e))
        e is SmtpException && e.kind == SmtpException.Kind.ADDRESS -> SendResult.Failed(SendFailure.ADDRESS, detail(e))
        e is SmtpException -> SendResult.Failed(SendFailure.SERVER, detail(e))
        e is javax.net.ssl.SSLException -> SendResult.Failed(SendFailure.SERVER, "TLS: ${e.javaClass.simpleName}")
        e is IOException -> SendResult.Failed(SendFailure.NO_NETWORK, e.javaClass.simpleName)
        else -> SendResult.Failed(SendFailure.SERVER, e.javaClass.simpleName)
    }

    private fun detail(e: Throwable) = Recipients.hide(e.message.orEmpty()).take(120)

    private fun messageId(from: String): String = "%016x".format(SecureRandom().nextLong()) + "@" + from.substringAfter('@', "pulse-squared.local")
}

/**
 * An email account as a way to send ("Email: Work"): SMTP with its address and app password. The log names the account
 * by its own name only, never the address.
 */
class EmailChannel(private val account: EmailAccount, override val label: String, private val connector: () -> SmtpConnector) : MessageChannel {
    override val id: String = id(account.id)
    override val logLabel: String = "email ${account.shown}"

    override suspend fun send(message: OutMessage): SendResult = withContext(Dispatchers.IO) { EmailSend.send(account, message, connector()) }

    /** "Email" while there is no account: not ready, set up by adding one. */
    class NoAccount(override val label: String) : MessageChannel {
        override val id: String = OWNER
        override val logLabel: String = "email"
        override val ready: Boolean = false
        override val setup: io.github.excusemi.pulsesquared.messages.ChannelSetup = io.github.excusemi.pulsesquared.messages.ChannelSetup.Source(EMAIL_ADD_KEY)
        override suspend fun send(message: OutMessage): SendResult = SendResult.Failed(io.github.excusemi.pulsesquared.messages.SendFailure.SETUP, "no email account")
    }

    companion object {
        const val OWNER = "email"
        fun id(accountId: String) = "$OWNER:$accountId"
    }
}
