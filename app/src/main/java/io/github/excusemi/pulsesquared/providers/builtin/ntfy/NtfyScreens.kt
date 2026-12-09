package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.ui.FieldRows
import io.github.excusemi.pulsesquared.providers.ui.GenericSourceViewModel
import io.github.excusemi.pulsesquared.providers.ui.SourcePage
import io.github.excusemi.pulsesquared.providers.ui.SourcePageUi
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.TextDialog
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Sources page's "Add subscription" key: not a source, the add page. */
val NTFY_ADD_KEY = SourceKeys.of(NtfySupplier.ID, "+add")

/** How a subscription signs in: the choice's position. */
enum class SignIn { NONE, TOKEN, USER }

fun signInOf(s: NtfySubscription) = when {
    !s.token.isNullOrBlank() -> SignIn.TOKEN
    !s.user.isNullOrBlank() -> SignIn.USER
    else -> SignIn.NONE
}

/** The add page: server, sign-in, the topics found on the account (or typed), instant. */
data class NtfyAddUi(
    val server: String = NtfyRequest.DEFAULT_SERVER,
    val signIn: SignIn = SignIn.NONE,
    val token: String = "",
    val user: String = "",
    val password: String = "",
    val instant: Boolean = false,
    val finding: Boolean = false,
    /** Null: not looked up yet. */
    val topics: NtfyTopics? = null,
    val picked: Set<String> = emptySet(),
    val other: String = "",
) {
    val serverOk get() = NtfyRequest.server(server) != null
    val otherOk get() = other.isBlank() || NtfyRequest.topicValid(other.trim())
    /** The topics that become subscriptions, in order. */
    val chosen: List<String> get() = (picked.sorted() + listOfNotNull(other.trim().takeIf { it.isNotEmpty() && otherOk })).distinct()
    val canSave get() = serverOk && otherOk && chosen.isNotEmpty()

    /** A subscription with this sign-in (also for the account lookup). */
    fun sub(id: String, topic: String, name: String? = null, nowSec: Long = System.currentTimeMillis() / 1000) = NtfySubscription(
        id = id, topic = topic, server = NtfyRequest.server(server) ?: NtfyRequest.DEFAULT_SERVER, name = name,
        token = token.trim().takeIf { signIn == SignIn.TOKEN && it.isNotEmpty() },
        user = user.trim().takeIf { signIn == SignIn.USER && it.isNotEmpty() },
        password = password.takeIf { signIn == SignIn.USER && it.isNotEmpty() },
        instant = instant, createdAtSec = nowSec,
    )

    /** One subscription per chosen topic, named as the account names it. */
    fun subscriptions(newId: () -> String): List<NtfySubscription> {
        val names = (topics as? NtfyTopics.Found)?.topics.orEmpty().associate { it.topic to it.name }
        return chosen.map { sub(newId(), it, names[it]) }
    }
}

@HiltViewModel
class NtfyAddViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(NtfyAddUi())
    val ui: StateFlow<NtfyAddUi> = _ui

    fun set(u: NtfyAddUi) {
        // Another server or sign-in: the topics found are not this account's.
        val reset = u.server != _ui.value.server || u.signIn != _ui.value.signIn || u.token != _ui.value.token || u.user != _ui.value.user || u.password != _ui.value.password
        _ui.value = if (reset) u.copy(topics = null, picked = emptySet()) else u
    }

    fun find() {
        val u = _ui.value
        if (!u.serverOk) return
        _ui.value = u.copy(finding = true)
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { NtfyAccount.fetch(u.server, u.sub("lookup", "x"), NtfyRunner.transport) }
            val host = NtfyRequest.server(u.server)?.let(NtfyRequest::host)
            NtfyRunner.log("ntfy $host: topic list " + when (r) {
                is NtfyTopics.Found -> "found (topics: ${r.topics.size})"
                is NtfyTopics.Refused -> "refused (HTTP ${r.http})"
                is NtfyTopics.Unavailable -> "not available (${r.why})"
            })
            _ui.value = _ui.value.copy(finding = false, topics = r)
        }
    }

    fun save(onDone: () -> Unit) {
        val u = _ui.value
        if (!u.canSave) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { NtfyRunner.add(context, u.subscriptions { NtfyRunner.newId() }) }
            onDone()
        }
    }
}

@Composable
fun NtfyAddScreen(onBack: () -> Unit, viewModel: NtfyAddViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsState()
    NtfyAddContent(ui, viewModel::set, viewModel::find, { viewModel.save(onBack) }, onBack)
}

/** A row of a secret: "Set" or "Not set", never the value; a tap asks for a new one. */
@Composable
private fun SecretRow(title: String, set: Boolean, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRowFrame(RowText(title), onClick = { open = true }) { RowValue(if (set) stringResource(R.string.ntfy_secret_set) else null) }
    if (open) TextDialog(title, "", false, { null }, { open = false; onChange(it.trim()) }, { open = false })
}

/** A text row whose dialog says why a value is not taken. */
@Composable
private fun TextRow(title: String, value: String, check: (String) -> String?, tag: String? = null, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRowFrame(RowText(title), if (tag != null) Modifier.testTag(tag) else Modifier, onClick = { open = true }) { RowValue(value.ifBlank { null }) }
    if (open) TextDialog(title, value, false, check, { open = false; onChange(it.trim()) }, { open = false })
}

/** Server and sign-in rows, the same on the add page and a subscription's page. */
private fun signInRows(
    signIn: SignIn, tokenSet: Boolean, user: String, passwordSet: Boolean,
    onSignIn: (SignIn) -> Unit, onToken: (String) -> Unit, onUser: (String) -> Unit, onPassword: (String) -> Unit,
): List<@Composable () -> Unit> {
    val rows = mutableListOf<@Composable () -> Unit>({
        SettingChoiceRow(RowText(stringResource(R.string.ntfy_signin)), listOf(stringResource(R.string.ntfy_signin_none), stringResource(R.string.ntfy_signin_token),
            stringResource(R.string.ntfy_signin_user)), signIn.ordinal) { onSignIn(SignIn.entries[it]) }
    })
    when (signIn) {
        SignIn.TOKEN -> rows += { SecretRow(stringResource(R.string.ntfy_token), tokenSet, onToken) }
        SignIn.USER -> {
            rows += { TextRow(stringResource(R.string.ntfy_user), user, { null }, onChange = onUser) }
            rows += { SecretRow(stringResource(R.string.ntfy_password), passwordSet, onPassword) }
        }
        SignIn.NONE -> Unit
    }
    return rows
}

@Composable
fun NtfyAddContent(ui: NtfyAddUi, onChange: (NtfyAddUi) -> Unit = {}, onFind: () -> Unit = {}, onSave: () -> Unit = {}, onBack: () -> Unit = {}) {
    val invalidServer = stringResource(R.string.ntfy_server_invalid)
    val invalidTopic = stringResource(R.string.ntfy_topic_invalid)
    SwScreen(stringResource(R.string.ntfy_add), onBack = onBack) {
        GroupCard(note = stringResource(R.string.ntfy_secrets_note), rows = listOf<@Composable () -> Unit>(
            { TextRow(stringResource(R.string.ntfy_server), ui.server, { if (NtfyRequest.server(it) == null) invalidServer else null }, NTFY_SERVER_TAG) { onChange(ui.copy(server = it)) } },
        ) + signInRows(ui.signIn, ui.token.isNotBlank(), ui.user, ui.password.isNotEmpty(),
            { onChange(ui.copy(signIn = it)) }, { onChange(ui.copy(token = it)) }, { onChange(ui.copy(user = it)) }, { onChange(ui.copy(password = it)) }))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            SwButton(stringResource(R.string.ntfy_find), onFind, Modifier.testTag(NTFY_FIND_TAG), enabled = ui.serverOk, busy = ui.finding)
        }
        val found = ui.topics as? NtfyTopics.Found
        val note = when (val t = ui.topics) {
            null -> stringResource(R.string.ntfy_topics_note)
            is NtfyTopics.Found -> stringResource(if (t.topics.isEmpty()) R.string.ntfy_topics_none else R.string.ntfy_topics_found)
            is NtfyTopics.Refused -> stringResource(R.string.ntfy_topics_refused, t.http)
            is NtfyTopics.Unavailable -> stringResource(R.string.ntfy_topics_unavailable)
        }
        val rows = found?.topics.orEmpty().map<NtfyTopic, @Composable () -> Unit> { t ->
            {
                val on = t.topic in ui.picked
                val toggle = { onChange(ui.copy(picked = if (on) ui.picked - t.topic else ui.picked + t.topic)) }
                SwListRow(t.name ?: t.topic, Modifier.testTag(NTFY_TOPIC_TAG + t.topic),
                    subtitle = listOfNotNull(t.topic.takeIf { t.name != null }, if (t.reserved) stringResource(R.string.ntfy_reserved) else null).joinToString(", ").ifEmpty { null },
                    onClick = toggle, trailing = { Checkbox(on, { toggle() }) })
            }
        } + {
            TextRow(stringResource(if (found?.topics.isNullOrEmpty()) R.string.ntfy_topic else R.string.ntfy_other), ui.other,
                { if (it.isBlank() || NtfyRequest.topicValid(it.trim())) null else invalidTopic }, NTFY_OTHER_TAG) { onChange(ui.copy(other = it)) }
        }
        GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.ntfy_topics), note = note, rows = rows)
        GroupCard(Modifier.padding(top = 8.dp), rows = listOf {
            SettingSwitchRow(RowText(stringResource(R.string.ntfy_instant), stringResource(R.string.ntfy_instant_sub)), ui.instant) { onChange(ui.copy(instant = it)) }
        })
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
            SwButton(stringResource(R.string.ntfy_save), onSave, Modifier.testTag(NTFY_SAVE_TAG), kind = ButtonKind.FILLED, enabled = ui.canSave)
        }
    }
}

/** A subscription's page: the generic source page, with the subscription's own rows under the provider's fields. */
@HiltViewModel
class NtfySubViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _sub = MutableStateFlow<NtfySubscription?>(null)
    val sub: StateFlow<NtfySubscription?> = _sub

    fun open(id: String) {
        viewModelScope.launch { _sub.value = withContext(Dispatchers.IO) { runCatching { NtfyRunner.store(context).subscriptions().firstOrNull { it.id == id } }.getOrNull() } }
    }

    fun update(s: NtfySubscription, what: String) {
        _sub.value = s
        viewModelScope.launch(Dispatchers.IO) { NtfyRunner.update(context, s, what) }
    }

    fun remove(onDone: () -> Unit) {
        val s = _sub.value ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { NtfyRunner.remove(context, s.id) }
            onDone()
        }
    }
}

@Composable
fun NtfyRoute(key: String, onBack: () -> Unit) {
    if (key == NTFY_ADD_KEY) NtfyAddScreen(onBack) else NtfySourceScreen(key, onBack)
}

@Composable
fun NtfySourceScreen(
    key: String,
    onBack: () -> Unit,
    viewModel: GenericSourceViewModel = hiltViewModel(key = "source-$key"),
    subModel: NtfySubViewModel = hiltViewModel(key = "ntfy-$key"),
) {
    LaunchedEffect(key) { viewModel.open(key); subModel.open(SourceKeys.source(key)) }
    val ui by viewModel.ui.collectAsState()
    val sub by subModel.sub.collectAsState()
    val ref = ui.ref
    val page = ui.page
    val s = sub
    if (ref == null || page == null || s == null) { SwScreen("", onBack = onBack) {}; return }
    NtfySourceContent(page, ref.spec, s, viewModel::setup, viewModel::shared, { n, what -> subModel.update(n, what) }, { subModel.remove(onBack) }, onBack) { note ->
        WhenSection(ref.whenRef.feature, ref.whenRef.scope, ref.spec.name, note, watch = if (page.shared) SourceStore.ALL else null,
            fallback = WhenChoice(on = true, preset = SourceSetup.defaultWhen(ref.spec)))
    }
}

@Composable
fun NtfySourceContent(
    page: SourcePageUi,
    spec: SourceSpec,
    sub: NtfySubscription,
    onSetup: (SourceSetup) -> Unit = {},
    onShared: (Boolean) -> Unit = {},
    onSub: (NtfySubscription, String) -> Unit = { _, _ -> },
    onRemove: () -> Unit = {},
    onBack: () -> Unit = {},
    whenCard: @Composable (String) -> Unit = {},
) {
    var confirm by remember { mutableStateOf(false) }
    val host = NtfyRequest.server(sub.server)?.let(NtfyRequest::host) ?: sub.server
    val rows = FieldRows(spec.fields, page.setup.fields) { id, v -> onSetup(page.setup.copy(fields = page.setup.fields + (id to v))) } +
        listOf<@Composable () -> Unit>(
            { SettingRowFrame(RowText(stringResource(R.string.ntfy_server))) { RowValue(host) } },
            { SettingRowFrame(RowText(stringResource(R.string.ntfy_topic))) { RowValue(sub.topic) } },
        ) + signInRows(signInOf(sub), !sub.token.isNullOrBlank(), sub.user.orEmpty(), !sub.password.isNullOrEmpty(),
            { onSub(when (it) { SignIn.NONE -> sub.copy(token = null, user = null, password = null); SignIn.TOKEN -> sub.copy(user = null, password = null); SignIn.USER -> sub.copy(token = null) }, "sign-in: ${it.name.lowercase()}") },
            { onSub(sub.copy(token = it.ifEmpty { null }), "access token changed") },
            { onSub(sub.copy(user = it.ifEmpty { null }), "user changed") },
            { onSub(sub.copy(password = it.ifEmpty { null }), "password changed") }) +
        listOf<@Composable () -> Unit>({
            androidx.compose.foundation.layout.Box(Modifier.testTag(NTFY_INSTANT_TAG)) {
                SettingSwitchRow(RowText(stringResource(R.string.ntfy_instant), stringResource(R.string.ntfy_instant_sub)), sub.instant) {
                    onSub(sub.copy(instant = it), "instant ${if (it) "on" else "off"}")
                }
            }
        })
    SourcePage(page, onBack, onSetup, onShared, onAbout = spec.description, whenCard = whenCard, providerRows = rows,
        providerNote = stringResource(R.string.ntfy_secrets_note), providerLink = stringResource(R.string.ntfy_remove) to { confirm = true })
    if (confirm) SwDialog(stringResource(R.string.ntfy_remove), { confirm = false }, stringResource(R.string.ntfy_remove_ok), { confirm = false; onRemove() },
        dismiss = stringResource(R.string.cancel), destructive = true) { androidx.compose.material3.Text(stringResource(R.string.ntfy_remove_q)) }
}

const val NTFY_SERVER_TAG = "ntfy-server"
const val NTFY_FIND_TAG = "ntfy-find"
const val NTFY_TOPIC_TAG = "ntfy-topic:"
const val NTFY_OTHER_TAG = "ntfy-other"
const val NTFY_SAVE_TAG = "ntfy-save"
const val NTFY_INSTANT_TAG = "ntfy-instant"
