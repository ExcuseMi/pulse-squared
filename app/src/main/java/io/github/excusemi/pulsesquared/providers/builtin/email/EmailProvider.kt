package io.github.excusemi.pulsesquared.providers.builtin.email

import android.content.res.Resources
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.providers.core.ConditionSpec
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * Where Email keeps its accounts and their state. [secrets] holds the user and the app password: a private prefs file
 * outside backups, exports and Remote help ([EmailRunner.SECRETS]), as ntfy's tokens.
 */
class EmailStore(private val kv: KeyValueStore, private val secrets: KeyValueStore) {
    private val gson = Gson()
    private val listType = object : TypeToken<List<EmailAccount>>() {}.type

    fun accounts(): List<EmailAccount> =
        runCatching { gson.fromJson<List<EmailAccount>>(kv.get(LIST) ?: "[]", listType) }.getOrNull().orEmpty().map { a ->
            // Gson leaves fields it did not find null, whatever Kotlin says: the defaults again.
            @Suppress("SENSELESS_COMPARISON")
            val rules = if (a.rules == null) listOf(EmailRule.inbox()) else a.rules.map { r -> if (r.values == null || r.folder == null) r.copy(values = r.values ?: emptyList(), folder = r.folder ?: EmailRule.INBOX) else r }
            @Suppress("SENSELESS_COMPARISON")
            a.copy(name = a.name ?: "", host = a.host ?: "", smtpHost = a.smtpHost ?: "", preset = a.preset ?: EmailPreset.CUSTOM, rules = rules,
                user = secrets.get("$SECRET${a.id}.user"), password = secrets.get("$SECRET${a.id}.password"))
        }

    fun account(id: String): EmailAccount? = accounts().firstOrNull { it.id == id }

    fun saveAccounts(list: List<EmailAccount>) {
        list.forEach { a ->
            a.user?.takeIf { it.isNotBlank() }?.let { secrets.put("$SECRET${a.id}.user", it.trim()) } ?: secrets.delete("$SECRET${a.id}.user")
            a.password?.takeIf { it.isNotEmpty() }?.let { secrets.put("$SECRET${a.id}.password", it) } ?: secrets.delete("$SECRET${a.id}.password")
        }
        kv.put(LIST, gson.toJson(list.map { it.copy(user = null, password = null) }))
    }

    /** Forgets account [id]: its secrets and its state. */
    fun remove(id: String) {
        saveAccounts(accounts().filter { it.id != id })
        listOf("user", "password").forEach { secrets.delete("$SECRET$id.$it") }
        kv.delete("$STATE$id")
    }

    fun state(id: String): EmailState = runCatching { gson.fromJson(kv.get("$STATE$id"), EmailState::class.java) }.getOrNull()?.let {
        @Suppress("SENSELESS_COMPARISON")
        if (it.folders == null) it.copy(folders = emptyMap()) else it
    } ?: EmailState()

    fun saveState(id: String, state: EmailState) = kv.put("$STATE$id", gson.toJson(state))

    companion object {
        const val LIST = "email.accounts"
        const val STATE = "email.state."
        const val SECRET = "email.secret."
    }
}

/** Email as a provider (app:email): one source per rule of each account, and one fact per account with senders. */
class EmailSupplier(private val res: () -> Resources?, private val accounts: () -> List<EmailAccount>) : ProviderSupplier {
    override fun providers(): List<Provider> = listOf(provider(res(), accounts()))

    companion object {
        val ID = ProviderId("app:email")
        const val LOG_LABEL = "Email"
        /** "unread_important:<account id>". */
        const val UNREAD = "unread_important"
        /** Fact validity: two polls and a bit; a missed poll makes it unknown, never false. */
        const val FACT_MINUTES = 45

        fun sourceId(accountId: String, ruleId: String) = "$accountId.$ruleId"
        fun key(accountId: String, ruleId: String) = SourceKeys.of(ID, sourceId(accountId, ruleId))
        fun accountOf(key: String) = SourceKeys.source(key).substringBefore('.')
        fun ruleOf(key: String) = SourceKeys.source(key).substringAfter('.', "")
        fun factId(accountId: String) = "$UNREAD:$accountId"
        fun factKey(accountId: String) = SourceKeys.of(ID, factId(accountId))

        private fun s(res: Resources?, id: Int, en: String) = res?.getString(id) ?: en

        /** "New mail in Inbox", "Important senders", "Folder: Work", "Subject contains: invoice, alarm". */
        fun ruleName(res: Resources?, r: EmailRule): String = when (r.kind) {
            RuleKind.INBOX -> s(res, R.string.email_rule_inbox, "New mail in Inbox")
            RuleKind.SENDERS -> s(res, R.string.email_rule_senders, "Important senders")
            RuleKind.FOLDER -> res?.getString(R.string.email_rule_folder_named, ModifiedUtf7.decode(r.folder)) ?: "Folder: ${ModifiedUtf7.decode(r.folder)}"
            RuleKind.SUBJECT -> if (r.values.isEmpty()) s(res, R.string.email_rule_subject, "Subject contains")
                else res?.getString(R.string.email_rule_subject_named, r.values.joinToString(", ")) ?: "Subject contains: ${r.values.joinToString(", ")}"
        }

        fun spec(res: Resources?, a: EmailAccount, r: EmailRule, several: Boolean) = SourceSpec(
            id = sourceId(a.id, r.id),
            name = if (several) "${a.shown}: ${ruleName(res, r)}" else ruleName(res, r),
            description = listOf(a.shown, a.host.trim()).filter { it.isNotEmpty() }.distinct().joinToString(", "),
            kind = NotificationKind.EMAIL,
            // The Inbox rule is there from the start and stays off until turned on; a rule the person adds is on.
            defaultOn = r.kind != RuleKind.INBOX,
        )

        fun condition(res: Resources?, a: EmailAccount) =
            ConditionSpec(factId(a.id), s(res, R.string.email_fact_unread, "Unread mail from important senders"), validMinutes = FACT_MINUTES, group = a.shown)

        fun provider(res: Resources?, accounts: List<EmailAccount>) = Provider(
            ID, s(res, R.string.email_name, "Email"), setOf(Role.SOURCE, Role.CONDITION),
            accounts.flatMap { a -> a.rules.map { spec(res, a, it, accounts.size > 1) } },
            logLabel = LOG_LABEL,
            conditions = accounts.filter { a -> a.rules.any { it.kind == RuleKind.SENDERS } }.map { condition(res, it) },
        )
    }
}
