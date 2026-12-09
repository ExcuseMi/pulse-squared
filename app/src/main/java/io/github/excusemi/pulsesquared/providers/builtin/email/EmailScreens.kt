package io.github.excusemi.pulsesquared.providers.builtin.email

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenSection
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.ui.GenericSourceViewModel
import io.github.excusemi.pulsesquared.providers.ui.SourcePage
import io.github.excusemi.pulsesquared.providers.ui.SourcePageUi
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Sources page's "Add account" key: not a source, the add page. */
val EMAIL_ADD_KEY = SourceKeys.of(EmailSupplier.ID, "+add")
/** An account's page: "app:email/+acct:<id>". */
fun emailAccountKey(id: String) = SourceKeys.of(EmailSupplier.ID, "+acct:$id")

/** Routes the Email keys: the add page, an account's page, or a rule's source page. */
@Composable
fun EmailRoute(key: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val source = SourceKeys.source(key)
    when {
        key == EMAIL_ADD_KEY -> EmailAccountScreen(null, onBack, onOpen)
        source.startsWith("+acct:") -> EmailAccountScreen(source.removePrefix("+acct:"), onBack, onOpen)
        else -> EmailSourceScreen(key, onBack, onOpen)
    }
}

/** The account page, for a new account ([isNew]: a draft, saved with Add) or a saved one (saved at each change). */
data class EmailAccountUi(
    val account: EmailAccount,
    val isNew: Boolean,
    val testing: Boolean = false,
    val test: EmailTest? = null,
) {
    val folders: List<ImapFolder> get() = (test as? EmailTest.Ok)?.folders.orEmpty()
    val canSave: Boolean get() = EmailPoller.invalid(account) == null
}

/** A host name as typed: no scheme, no path, no spaces. */
fun hostOk(h: String): Boolean = Regex("""^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+$""").matches(h.trim())

@HiltViewModel
class EmailAccountViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow<EmailAccountUi?>(null)
    val ui: StateFlow<EmailAccountUi?> = _ui

    fun open(id: String?) {
        if (id == null) {
            if (_ui.value == null) _ui.value = EmailAccountUi(EmailAccount(EmailRunner.newId(), preset = EmailPreset.GMAIL, host = EmailPreset.GMAIL.host!!), isNew = true)
            return
        }
        viewModelScope.launch {
            val a = withContext(Dispatchers.IO) { runCatching { EmailRunner.store(context).account(id) }.getOrNull() }
            _ui.value = a?.let { EmailAccountUi(it, isNew = false, test = _ui.value?.test) }
        }
    }

    /** A change; [what] for the log (never a secret). The server or sign-in changed: the test result goes. */
    fun set(a: EmailAccount, what: String) {
        val u = _ui.value ?: return
        val reset = a.host != u.account.host || a.port != u.account.port || a.user != u.account.user || a.password != u.account.password
        _ui.value = u.copy(account = a, test = if (reset) null else u.test)
        if (!u.isNew) viewModelScope.launch(Dispatchers.IO) { EmailRunner.update(context, a, what) }
    }

    fun test() {
        val u = _ui.value ?: return
        _ui.value = u.copy(testing = true)
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { EmailRunner.test(u.account) }
            _ui.value = _ui.value?.copy(testing = false, test = r)
        }
    }

    fun save(onDone: () -> Unit) {
        val u = _ui.value ?: return
        if (!u.canSave) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { EmailRunner.add(context, u.account) }
            onDone()
        }
    }

    fun remove(onDone: () -> Unit) {
        val u = _ui.value ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { EmailRunner.remove(context, u.account.id) }
            onDone()
        }
    }
}

@Composable
fun EmailAccountScreen(id: String?, onBack: () -> Unit, onOpen: (String) -> Unit, viewModel: EmailAccountViewModel = hiltViewModel(key = "email-acct-${id ?: "new"}")) {
    LaunchedEffect(id) { viewModel.open(id) }
    val ui by viewModel.ui.collectAsState()
    val u = ui ?: run { SwScreen("", onBack = onBack) {}; return }
    EmailAccountContent(u, viewModel::set, viewModel::test, { viewModel.save(onBack) }, { viewModel.remove(onBack) },
        onOpenRule = { onOpen(EmailSupplier.key(u.account.id, it)) }, onBack = onBack)
}

/** A text dialog for longer values (lists of senders) or a secret (shown as dots). */
@Composable
fun EmailTextDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit, secret: Boolean = false, number: Boolean = false,
    check: (String) -> String? = { null }) {
    var value by remember { mutableStateOf(initial) }
    val problem = check(value)
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { onConfirm(value) }, dismiss = stringResource(R.string.cancel), confirmEnabled = problem == null) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = if (number) it.filter(Char::isDigit).take(5) else it.take(MAX_TEXT) },
            singleLine = secret || number,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = when { secret -> KeyboardType.Password; number -> KeyboardType.Number; else -> KeyboardType.Email }),
            supportingText = problem?.let { { Text(it) } },
            isError = problem != null,
            modifier = Modifier.testTag(EMAIL_DIALOG_TAG),
        )
    }
}

/** A row that opens [EmailTextDialog]; [shown] is its value (null: "Not set"). */
@Composable
private fun EditRow(title: String, sub: String?, shown: String?, initial: String, tag: String, secret: Boolean = false, number: Boolean = false,
    check: (String) -> String? = { null }, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRowFrame(RowText(title, sub), Modifier.testTag(tag), onClick = { open = true }) { RowValue(shown) }
    if (open) EmailTextDialog(title, initial, { open = false; onChange(it.trim().takeIf { !secret } ?: it) }, { open = false }, secret, number, check)
}

@Composable
fun presetNote(p: EmailPreset): String = stringResource(when (p) {
    EmailPreset.GMAIL -> R.string.email_note_gmail
    EmailPreset.OUTLOOK -> R.string.email_note_outlook
    EmailPreset.ICLOUD -> R.string.email_note_icloud
    EmailPreset.CUSTOM -> R.string.email_note_custom
})

@Composable
fun testText(t: EmailTest): String = when (t) {
    is EmailTest.Ok -> pluralStringResource(R.plurals.email_test_ok, t.folders.size, t.folders.size)
    is EmailTest.Failed -> when (val o = t.outcome) {
        is EmailOutcome.AuthFailed -> stringResource(R.string.email_test_auth)
        is EmailOutcome.NoConnection -> stringResource(R.string.email_test_net, o.why)
        is EmailOutcome.Failed -> stringResource(R.string.email_test_failed, o.why)
        is EmailOutcome.Invalid -> stringResource(R.string.email_test_invalid)
        is EmailOutcome.Ok -> ""
    }
}

@Composable
fun EmailAccountContent(
    ui: EmailAccountUi,
    onChange: (EmailAccount, String) -> Unit = { _, _ -> },
    onTest: () -> Unit = {},
    onSave: () -> Unit = {},
    onRemove: () -> Unit = {},
    onOpenRule: (String) -> Unit = {},
    onBack: () -> Unit = {},
) {
    val a = ui.account
    var confirm by remember { mutableStateOf(false) }
    val invalidHost = stringResource(R.string.email_server_invalid)
    SwScreen(if (ui.isNew) stringResource(R.string.email_add_title) else a.shown, onBack = onBack) {
        InfoNote(presetNote(a.preset), Modifier.padding(bottom = 8.dp).testTag(EMAIL_NOTE_TAG))
        val presets = EmailPreset.entries
        val rows = mutableListOf<@Composable () -> Unit>(
            {
                SettingChoiceRow(RowText(stringResource(R.string.email_service)), presets.map { if (it == EmailPreset.CUSTOM) stringResource(R.string.email_service_other) else it.label },
                    presets.indexOf(a.preset)) { i ->
                    val p = presets[i]
                    onChange(a.copy(preset = p, host = p.host ?: a.host.takeIf { a.preset == EmailPreset.CUSTOM }.orEmpty(), port = if (p == EmailPreset.CUSTOM) a.port else EmailAccount.DEFAULT_PORT), "service: ${p.name.lowercase()}")
                }
            },
            { EditRow(stringResource(R.string.email_account_name), stringResource(R.string.email_account_name_sub), a.name.ifBlank { a.preset.label }, a.name, EMAIL_NAME_TAG) { onChange(a.copy(name = it), "renamed") } },
        )
        if (a.preset == EmailPreset.CUSTOM) {
            rows += { EditRow(stringResource(R.string.email_server), null, a.host.ifBlank { null }, a.host, EMAIL_HOST_TAG, check = { if (it.isBlank() || hostOk(it)) null else invalidHost }) { onChange(a.copy(host = it), "server changed") } }
            rows += { EditRow(stringResource(R.string.email_port), null, a.port.toString(), a.port.toString(), EMAIL_PORT_TAG, number = true,
                check = { if ((it.toIntOrNull() ?: 0) in 1..65535) null else "1-65535" }) { onChange(a.copy(port = it.toIntOrNull() ?: EmailAccount.DEFAULT_PORT), "port changed") } }
            // Sending ("Send a message"): the same address and app password; 465 is TLS at once, else STARTTLS.
            rows += { EditRow(stringResource(R.string.email_smtp_server), stringResource(R.string.email_smtp_server_sub), a.smtpHost.ifBlank { null }, a.smtpHost, EMAIL_SMTP_HOST_TAG,
                check = { if (it.isBlank() || hostOk(it)) null else invalidHost }) { onChange(a.copy(smtpHost = it), "sending server changed") } }
            rows += { EditRow(stringResource(R.string.email_smtp_port), stringResource(R.string.email_smtp_port_sub), (a.smtp?.port ?: SmtpServer.SUBMISSION_PORT).toString(),
                (a.smtp?.port ?: SmtpServer.SUBMISSION_PORT).toString(), EMAIL_SMTP_PORT_TAG, number = true,
                check = { if ((it.toIntOrNull() ?: 0) in 1..65535) null else "1-65535" }) { onChange(a.copy(smtpPort = it.toIntOrNull() ?: 0), "sending port changed") } }
        } else {
            rows += { SettingRowFrame(RowText(stringResource(R.string.email_server))) { RowValue(a.host) } }
            rows += { SettingRowFrame(RowText(stringResource(R.string.email_smtp_server))) { RowValue(a.smtp?.host) } }
        }
        rows += { EditRow(stringResource(R.string.email_user), null, a.user?.ifBlank { null }, a.user.orEmpty(), EMAIL_USER_TAG) { onChange(a.copy(user = it.ifEmpty { null }), "address changed") } }
        rows += { EditRow(stringResource(R.string.email_password), null, if (a.password.isNullOrEmpty()) null else stringResource(R.string.email_secret_set), "", EMAIL_PASSWORD_TAG, secret = true) {
            onChange(a.copy(password = it.ifEmpty { null }), "app password changed") } }
        GroupCard(note = stringResource(R.string.email_secrets_note), rows = rows)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            SwButton(stringResource(R.string.email_test), onTest, Modifier.testTag(EMAIL_TEST_TAG), busy = ui.testing)
            if (ui.isNew) SwButton(stringResource(R.string.email_save), onSave, Modifier.testTag(EMAIL_SAVE_TAG), kind = ButtonKind.FILLED, enabled = ui.canSave)
        }
        ui.test?.let { InfoNote(testText(it), Modifier.padding(top = 8.dp).testTag(EMAIL_RESULT_TAG), signal = it is EmailTest.Failed) }
        GroupCard(Modifier.padding(top = 8.dp), rows = listOf {
            Box(Modifier.testTag(EMAIL_INSTANT_TAG)) {
                SettingSwitchRow(RowText(stringResource(R.string.email_instant), stringResource(R.string.email_instant_sub)), a.instant) { onChange(a.copy(instant = it), "instant ${if (it) "on" else "off"}") }
            }
        })
        if (!ui.isNew) {
            GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.email_rules), note = stringResource(R.string.email_rules_note),
                rows = a.rules.map<EmailRule, @Composable () -> Unit> { r ->
                    { SwListRow(EmailSupplier.ruleName(androidx.compose.ui.platform.LocalContext.current.resources, r), Modifier.testTag(EMAIL_RULE_TAG + r.id), onClick = { onOpenRule(r.id) }) }
                } + addRuleRows(a, ui.folders) { r -> onChange(a.copy(rules = a.rules + r), "source added (${EmailLog.ruleWord(r.kind)})") })
            GroupCard(Modifier.padding(top = 8.dp), rows = listOf { SwListRow(stringResource(R.string.email_remove), Modifier.testTag(EMAIL_REMOVE_TAG), onClick = { confirm = true }) })
        }
    }
    if (confirm) SwDialog(stringResource(R.string.email_remove), { confirm = false }, stringResource(R.string.email_remove_ok), { confirm = false; onRemove() },
        dismiss = stringResource(R.string.cancel), destructive = true) { Text(stringResource(R.string.email_remove_q)) }
}

/** "Add important senders", "Add folder or label" (from the folders the test found, or typed), "Add subject words". */
private fun addRuleRows(a: EmailAccount, folders: List<ImapFolder>, onAdd: (EmailRule) -> Unit): List<@Composable () -> Unit> = listOf(
    {
        var open by remember { mutableStateOf(false) }
        val title = stringResource(R.string.email_add_senders)
        SwListRow(title, Modifier.testTag(EMAIL_ADD_RULE_TAG + "senders"), icon = Icons.Filled.Add, onClick = { open = true })
        if (open) EmailTextDialog(stringResource(R.string.email_senders_sub), "", { open = false; EmailRules.split(it).takeIf { l -> l.isNotEmpty() }?.let { l -> onAdd(EmailRule(EmailRunner.newId("r"), RuleKind.SENDERS, values = l)) } }, { open = false })
    },
    {
        var open by remember { mutableStateOf(false) }
        val title = stringResource(R.string.email_add_folder)
        SwListRow(title, Modifier.testTag(EMAIL_ADD_RULE_TAG + "folder"), icon = Icons.Filled.Add, onClick = { open = true })
        if (open) FolderDialog(title, folders.filterNot { f -> a.rules.any { it.kind == RuleKind.FOLDER && it.folder == f.raw } }, null, { raw ->
            open = false
            onAdd(EmailRule(EmailRunner.newId("r"), RuleKind.FOLDER, folder = raw))
        }) { open = false }
    },
    {
        var open by remember { mutableStateOf(false) }
        val title = stringResource(R.string.email_add_subject)
        SwListRow(title, Modifier.testTag(EMAIL_ADD_RULE_TAG + "subject"), icon = Icons.Filled.Add, onClick = { open = true })
        if (open) EmailTextDialog(stringResource(R.string.email_words_sub), "", { open = false; EmailRules.split(it).takeIf { l -> l.isNotEmpty() }?.let { l -> onAdd(EmailRule(EmailRunner.newId("r"), RuleKind.SUBJECT, values = l)) } }, { open = false })
    },
)

/** A folder from LIST (a choice), or typed when none were read; gives the raw name to send to the server. */
@Composable
fun FolderDialog(title: String, folders: List<ImapFolder>, current: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    if (folders.isEmpty()) {
        EmailTextDialog(title, current?.let(ModifiedUtf7::decode).orEmpty(), { t -> if (t.isNotBlank()) onPick(ModifiedUtf7.encode(t.trim())) else onDismiss() }, onDismiss)
        return
    }
    ChoiceDialog(title, folders.map { it.name }, folders.indexOfFirst { it.raw == current }.coerceAtLeast(0), { onPick(folders[it].raw) }, onDismiss)
}

/** A rule's page: the generic source page, with the rule's own rows under it. */
@HiltViewModel
class EmailSourceViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _account = MutableStateFlow<EmailAccount?>(null)
    val account: StateFlow<EmailAccount?> = _account
    private val _folders = MutableStateFlow<List<ImapFolder>?>(null)
    val folders: StateFlow<List<ImapFolder>?> = _folders
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    fun open(accountId: String) {
        viewModelScope.launch { _account.value = withContext(Dispatchers.IO) { runCatching { EmailRunner.store(context).account(accountId) }.getOrNull() } }
    }

    /** Reads the folders from the server once (a connection test, logged). */
    fun loadFolders() {
        val a = _account.value ?: return
        if (_folders.value != null || _loading.value) return
        _loading.value = true
        viewModelScope.launch {
            val t = withContext(Dispatchers.IO) { EmailRunner.test(a) }
            _folders.value = (t as? EmailTest.Ok)?.folders.orEmpty()
            _loading.value = false
        }
    }

    fun update(r: EmailRule, what: String) {
        val a = _account.value ?: return
        val n = a.copy(rules = a.rules.map { if (it.id == r.id) r else it })
        _account.value = n
        viewModelScope.launch(Dispatchers.IO) { EmailRunner.update(context, n, what) }
    }

    fun removeRule(id: String, onDone: () -> Unit) {
        val a = _account.value ?: return
        val n = a.copy(rules = a.rules.filter { it.id != id })
        viewModelScope.launch {
            withContext(Dispatchers.IO) { EmailRunner.update(context, n, "source removed") }
            onDone()
        }
    }
}

@Composable
fun EmailSourceScreen(
    key: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    viewModel: GenericSourceViewModel = hiltViewModel(key = "source-$key"),
    emailModel: EmailSourceViewModel = hiltViewModel(key = "email-$key"),
) {
    LaunchedEffect(key) { viewModel.open(key); emailModel.open(EmailSupplier.accountOf(key)) }
    val ui by viewModel.ui.collectAsState()
    val account by emailModel.account.collectAsState()
    val folders by emailModel.folders.collectAsState()
    val loading by emailModel.loading.collectAsState()
    val ref = ui.ref
    val page = ui.page
    val a = account
    val rule = a?.rule(EmailSupplier.ruleOf(key))
    if (ref == null || page == null || a == null || rule == null) { SwScreen("", onBack = onBack) {}; return }
    EmailSourceContent(page, ref.spec, a, rule, folders, loading, viewModel::setup, viewModel::shared, emailModel::update, emailModel::loadFolders,
        { emailModel.removeRule(rule.id, onBack) }, { onOpen(emailAccountKey(a.id)) }, onBack) { note ->
        WhenSection(ref.whenRef.feature, ref.whenRef.scope, ref.spec.name, note, watch = if (page.shared) SourceStore.ALL else null,
            fallback = WhenChoice(on = true, preset = SourceSetup.defaultWhen(ref.spec)))
    }
}

@Composable
fun EmailSourceContent(
    page: SourcePageUi,
    spec: SourceSpec,
    account: EmailAccount,
    rule: EmailRule,
    folders: List<ImapFolder>? = null,
    loadingFolders: Boolean = false,
    onSetup: (SourceSetup) -> Unit = {},
    onShared: (Boolean) -> Unit = {},
    onRule: (EmailRule, String) -> Unit = { _, _ -> },
    onLoadFolders: () -> Unit = {},
    onRemove: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onBack: () -> Unit = {},
    whenCard: @Composable (String) -> Unit = {},
) {
    var confirm by remember { mutableStateOf(false) }
    val rows = mutableListOf<@Composable () -> Unit>()
    when (rule.kind) {
        RuleKind.SENDERS -> rows += {
            EditRow(stringResource(R.string.email_senders), stringResource(R.string.email_senders_sub), pluralStringResource(R.plurals.email_senders_n, rule.values.size, rule.values.size),
                rule.values.joinToString(", "), EMAIL_VALUES_TAG) { t -> onRule(rule.copy(values = EmailRules.split(t)), "senders changed (${EmailRules.split(t).size})") }
        }
        RuleKind.SUBJECT -> rows += {
            EditRow(stringResource(R.string.email_words), stringResource(R.string.email_words_sub), rule.values.joinToString(", ").ifEmpty { null },
                rule.values.joinToString(", "), EMAIL_VALUES_TAG) { t -> onRule(rule.copy(values = EmailRules.split(t)), "subject words changed (${EmailRules.split(t).size})") }
        }
        RuleKind.FOLDER -> rows += {
            var open by remember { mutableStateOf(false) }
            val title = stringResource(R.string.email_folder)
            SettingRowFrame(RowText(title, if (loadingFolders) stringResource(R.string.email_folder_loading) else stringResource(R.string.email_folder_sub)), Modifier.testTag(EMAIL_VALUES_TAG),
                onClick = { onLoadFolders(); open = true }) { RowValue(ModifiedUtf7.decode(rule.folder)) }
            if (open && !loadingFolders) FolderDialog(title, folders.orEmpty(), rule.folder, { raw -> open = false; onRule(rule.copy(folder = raw), "folder changed") }) { open = false }
        }
        RuleKind.INBOX -> Unit
    }
    rows += { SwListRow(stringResource(R.string.email_account), Modifier.testTag(EMAIL_ACCOUNT_TAG), subtitle = listOf(account.shown, account.host).distinct().joinToString(", "), onClick = onOpenAccount) }
    SourcePage(page, onBack, onSetup, onShared, onAbout = spec.description, whenCard = whenCard, providerRows = rows,
        providerNote = stringResource(R.string.email_rules_note), providerLink = stringResource(R.string.email_rule_remove) to { confirm = true })
    if (confirm) SwDialog(stringResource(R.string.email_rule_remove), { confirm = false }, stringResource(R.string.email_remove_ok), { confirm = false; onRemove() },
        dismiss = stringResource(R.string.cancel), destructive = true) { Text(spec.name) }
}

const val MAX_TEXT = 1_000
const val EMAIL_NOTE_TAG = "email-note"
const val EMAIL_NAME_TAG = "email-name"
const val EMAIL_HOST_TAG = "email-host"
const val EMAIL_PORT_TAG = "email-port"
const val EMAIL_SMTP_HOST_TAG = "email-smtp-host"
const val EMAIL_SMTP_PORT_TAG = "email-smtp-port"
const val EMAIL_USER_TAG = "email-user"
const val EMAIL_PASSWORD_TAG = "email-password"
const val EMAIL_TEST_TAG = "email-test"
const val EMAIL_SAVE_TAG = "email-save"
const val EMAIL_RESULT_TAG = "email-result"
const val EMAIL_INSTANT_TAG = "email-instant"
const val EMAIL_RULE_TAG = "email-rule:"
const val EMAIL_ADD_RULE_TAG = "email-add-rule:"
const val EMAIL_REMOVE_TAG = "email-remove"
const val EMAIL_VALUES_TAG = "email-values"
const val EMAIL_ACCOUNT_TAG = "email-account"
const val EMAIL_DIALOG_TAG = "email-dialog"
