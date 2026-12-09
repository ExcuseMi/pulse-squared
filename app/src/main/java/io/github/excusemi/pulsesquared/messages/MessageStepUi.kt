package io.github.excusemi.pulsesquared.messages

import android.Manifest
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.ui.FieldRows
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.RestrictedSettings
import io.github.excusemi.pulsesquared.ui.design.RestrictedSettingsDialog
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens a source page by its key (the Email "add account" page); the app's navigation provides it. */
val LocalOpenSource = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Opens where a way to send is set up (an Email page, the Messages page, a plugin's page); the app's navigation provides it. */
val LocalOpenSetup = staticCompositionLocalOf<(ChannelSetup) -> Unit> { {} }

/** What "Send a test" does with the step's fields; null: the app's own send (tests give their own). */
val LocalSendTest = staticCompositionLocalOf<(suspend (Map<String, String>) -> SendOutcome)?> { null }

/** The ways to send by id ([MessageChannels]); tests give their own. */
val LocalMessageChannel = staticCompositionLocalOf<(String?) -> MessageChannel?> { { MessageChannels.of(it) } }

const val MSG_NO_CHANNEL_TAG = "msg-no-channel"
const val MSG_TEST_TAG = "msg-test"
const val MSG_TEXT_TAG = "msg-text"
const val MSG_PREVIEW_TAG = "msg-preview"
const val MSG_CONTACT_TAG = "msg-contact"
const val MSG_FIND_CHAT_TAG = "msg-find-chat"
const val MSG_TALK_PICK_TAG = "msg-talk-pick"
fun msgChipTag(name: String) = "msg-chip:$name"

/** The kind of the way to send [id]: its channel's, else by its id ("email:<account>" is email). */
fun kindOf(id: String?, channel: MessageChannel?): ChannelKind = channel?.kind ?: ChannelKind.of(id?.substringBefore(':')) ?: ChannelKind.EMAIL

/** The step's result as the person reads it. */
@Composable
fun sendText(o: SendOutcome): String = when (val r = o.result) {
    SendResult.Sent -> pluralStringResource(R.plurals.msg_sent, o.recipients, o.recipients)
    is SendResult.Failed -> when (r.failure) {
        SendFailure.NO_NETWORK -> stringResource(R.string.msg_fail_network)
        SendFailure.AUTH -> stringResource(R.string.msg_fail_auth)
        SendFailure.ADDRESS -> stringResource(R.string.msg_fail_address)
        SendFailure.SERVER -> stringResource(R.string.msg_fail_server, r.detail.ifBlank { "?" })
        SendFailure.SETUP -> stringResource(R.string.msg_fail_setup)
        SendFailure.PERMISSION -> stringResource(R.string.msg_fail_permission)
    }
}

/** What "To" is called for [kind]. */
fun toLabel(kind: ChannelKind): Int = toWords(kind).first

/** What "To" is called, and the line under it, for [kind]. */
private fun toWords(kind: ChannelKind): Pair<Int, Int> = when (kind) {
    ChannelKind.EMAIL -> R.string.bind_f_to to R.string.bind_f_to_about
    ChannelKind.NTFY -> R.string.msg_to_ntfy to R.string.msg_to_ntfy_about
    ChannelKind.HA -> R.string.msg_to_ha to R.string.msg_to_ha_about
    ChannelKind.SMS -> R.string.msg_to_sms to R.string.msg_to_sms_about
    ChannelKind.TELEGRAM -> R.string.msg_to_telegram to R.string.msg_to_telegram_about
    ChannelKind.NCTALK -> R.string.msg_to_talk to R.string.msg_to_talk_about
    ChannelKind.WEB -> R.string.msg_to_web to R.string.msg_to_web_about
}

/**
 * The rows of a "Send a message" step: the way to send, then what that way needs set up (an email account, the SMS
 * permission, an account on the Messages page), "To" as that way calls it (with Pick a contact or Find my chat), the
 * subject or title where it has one, the text with its placeholders as chips and a preview, a web link's method and
 * body, the location switch, whether the watch is told when sent or not, each with its pattern while on ([FieldRows]),
 * then "Send a test" with its result.
 */
fun messageStepRows(fields: List<FieldSpec>, step: ActionStep, onChange: (ActionStep) -> Unit): List<@Composable () -> Unit> {
    val channelField = fields.firstOrNull { it.id == MessageStep.CHANNEL }
    val set: (String, String) -> Unit = { id, v -> onChange(step.copy(params = step.params + (id to v))) }
    val chosenId = step.params[MessageStep.CHANNEL] ?: channelField?.default
    val f = fields.associateBy { it.id }
    val rows = mutableListOf<@Composable () -> Unit>()
    // A "permission given" tick: the SMS rows read the permission again after the request.
    val granted = mutableIntStateOf(0)
    if (channelField == null || channelField.choices.isEmpty()) rows += {
        val open = LocalOpenSource.current
        SwListRow(stringResource(R.string.msg_no_channel), Modifier.testTag(MSG_NO_CHANNEL_TAG), subtitle = stringResource(R.string.msg_no_channel_sub),
            icon = Icons.Filled.Add, iconTint = Sw.colors.signal, onClick = { open(io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_ADD_KEY) })
    } else rows += { ChannelRow(channelField, chosenId, granted) { onChange(step.copy(params = step.params + (MessageStep.CHANNEL to it) - MessageStep.TO_NAME)) } }
    rows += { SetupRow(chosenId, granted) }
    f[MessageStep.TO]?.let { to ->
        rows += {
            val ch = LocalMessageChannel.current(chosenId)
            val kind = kindOf(chosenId, ch)
            val (name, about) = toWords(kind)
            val v = step.params[to.id].orEmpty()
            val bad = kind.recipients(v).any { !kind.valid(it) }
            if (kind == ChannelKind.NCTALK) TalkConversationRows(ch, v, step.params[MessageStep.TO_NAME]) { token, label ->
                onChange(step.copy(params = step.params + (to.id to token) - MessageStep.TO_NAME + (label?.let { mapOf(MessageStep.TO_NAME to it) } ?: emptyMap())))
            } else SettingTextRow(RowText(stringResource(name), stringResource(about),
                error = when { v.isBlank() -> stringResource(R.string.required_field); bad -> stringResource(R.string.msg_to_not_valid); else -> null }),
                v, { set(to.id, it.trim()) }, maxLength = if (kind == ChannelKind.WEB) 500 else 200)
        }
        rows += { RecipientHelpers(chosenId, step.params[to.id].orEmpty()) { set(to.id, it) } }
    }
    f[MessageStep.SUBJECT]?.let { s ->
        rows += {
            val kind = kindOf(chosenId, LocalMessageChannel.current(chosenId))
            if (kind.subject) SettingTextRow(RowText(stringResource(if (kind == ChannelKind.EMAIL) R.string.bind_f_subject else R.string.msg_f_title)),
                step.params[s.id].orEmpty(), { set(s.id, it.trim()) }, maxLength = 120)
        }
    }
    f[MessageStep.TEXT]?.let { t ->
        val travel = Travel.of(step.params[MessageStep.TRAVEL])
        rows += { MessageTextRow(t.name, step.params[t.id].orEmpty(), travel) { set(t.id, it) } }
        // How the way home goes, for {eta}: only while the text has it.
        if (MessagePlaceholders.token(MessagePlaceholders.ETA) in step.params[t.id].orEmpty()) rows += { TravelRow(travel) { set(MessageStep.TRAVEL, it.id) } }
    }
    listOfNotNull(f[MessageStep.METHOD], f[MessageStep.BODY]).let { web ->
        val webRows = FieldRows(web.filter { it.id == MessageStep.METHOD }, step.params, set)
        rows += {
            if (kindOf(chosenId, LocalMessageChannel.current(chosenId)) == ChannelKind.WEB) {
                Column {
                    webRows.forEach { it() }
                    web.firstOrNull { it.id == MessageStep.BODY }?.let { b ->
                        SettingTextRow(RowText(b.name, b.description), step.params[b.id].orEmpty(), { set(b.id, it) }, maxLength = 1000)
                    }
                }
            }
        }
    }
    // Each result's choice: None, or how the watch alerts (older steps' switches read as None when off).
    rows += FieldRows(fields.filter { it.id !in STEP_OWN }, MessageStep.shown(step.params)) { id, v -> onChange(step.copy(params = MessageStep.choose(step.params, id, v))) }
    rows += {
        val context = LocalContext.current
        val custom = LocalSendTest.current
        val ch = LocalMessageChannel.current(chosenId)
        val kind = kindOf(chosenId, ch)
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<SendOutcome?>(null) }
        val chosen = channelField?.choices?.any { it.first == chosenId } == true
        val ready = chosen && (ch?.ready ?: true) && kind.recipients(step.params[MessageStep.TO]).isNotEmpty()
        val values = (channelField?.default?.let { mapOf(MessageStep.CHANNEL to it) } ?: emptyMap()) + step.params
        SwListRow(stringResource(R.string.msg_test), Modifier.testTag(MSG_TEST_TAG),
            subtitle = when {
                busy -> stringResource(R.string.msg_test_busy)
                result != null -> sendText(result!!)
                ready -> stringResource(R.string.msg_test_sub)
                else -> stringResource(R.string.msg_test_not_ready)
            },
            icon = Icons.AutoMirrored.Filled.Send,
            iconTint = if (result?.result is SendResult.Failed) Sw.colors.signal else MaterialTheme.colorScheme.onSurface,
            onClick = if (!ready || busy) null else ({
                busy = true
                scope.launch {
                    result = try {
                        custom?.invoke(values)
                            ?: io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings.messageSend(context, null).run(values, "test", feedback = false)
                    } finally { busy = false }
                }
            }))
    }
    return rows
}

/** The fields the step draws itself; the rest go through [FieldRows]. */
private val STEP_OWN = setOf(MessageStep.CHANNEL, MessageStep.TO, MessageStep.SUBJECT, MessageStep.TEXT, MessageStep.METHOD, MessageStep.BODY)

/** "Send with": a choice of the ways; choosing SMS without its permission explains it and asks for it. */
@Composable
private fun ChannelRow(field: FieldSpec, chosen: String?, granted: androidx.compose.runtime.MutableIntState, onPick: (String) -> Unit) {
    var explain by remember { mutableStateOf(false) }
    val lookup = LocalMessageChannel.current
    io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow(RowText(field.name), field.choices.map { it.second },
        field.choices.indexOfFirst { it.first == chosen }.coerceAtLeast(0)) { i ->
        val id = field.choices[i].first
        onPick(id)
        val ch = lookup(id)
        if (kindOf(id, ch) == ChannelKind.SMS && ch?.ready == false) explain = true
    }
    // Blocked by Android: sending by email instead, where the step offers email.
    val email = field.choices.firstOrNull { kindOf(it.first, lookup(it.first)) == ChannelKind.EMAIL }?.first
    if (explain) SmsPermissionDialog(onDone = { explain = false; granted.intValue++ }, onEmail = email?.let { e -> { explain = false; onPick(e) } })
}

/**
 * Why the app asks to send SMS, then Android's own request. Refused at once without Android's dialog (restricted
 * settings of an app installed from a file): the steps to allow it, and back from App info the request once more.
 */
@Composable
fun SmsPermissionDialog(onDone: () -> Unit, onEmail: (() -> Unit)? = null) {
    val context = LocalContext.current
    var asked by remember { mutableStateOf(0L) }
    var restricted by remember { mutableStateOf(false) }
    var retried by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val rationale = RestrictedSettings.activity(context)?.let {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.SEND_SMS)
        } ?: false
        if (!retried && RestrictedSettings.refusedUnseen(android.os.Build.VERSION.SDK_INT, ok, rationale,
                android.os.SystemClock.elapsedRealtime() - asked, RestrictedSettings.restricted(context))) restricted = true
        else onDone()
    }
    val ask = { asked = android.os.SystemClock.elapsedRealtime(); launcher.launch(Manifest.permission.SEND_SMS) }
    if (restricted) RestrictedSettingsDialog(onRetry = { retried = true; ask() }, onDismiss = { restricted = false; if (!retried) onDone() }, sms = true, onEmail = onEmail)
    else if (!retried) SwDialog(stringResource(R.string.msg_sms_why_title), onDone, confirm = stringResource(R.string.msg_sms_why_go),
        onConfirm = ask, dismiss = stringResource(R.string.cancel)) {
        Text(stringResource(R.string.msg_sms_why), style = MaterialTheme.typography.bodyMedium)
    }
}

/** What the chosen way still needs, with a tap to where it is set up; nothing when it is ready. */
@Composable
private fun SetupRow(chosen: String?, granted: androidx.compose.runtime.MutableIntState) {
    @Suppress("UNUSED_VARIABLE") val tick = granted.intValue
    val ch = LocalMessageChannel.current(chosen) ?: return
    if (ch.ready) return
    val open = LocalOpenSetup.current
    val openSource = LocalOpenSource.current
    var explain by remember { mutableStateOf(false) }
    val (title, sub) = when (ch.kind) {
        ChannelKind.EMAIL -> stringResource(R.string.msg_no_channel) to stringResource(R.string.msg_no_channel_sub)
        ChannelKind.SMS -> stringResource(R.string.msg_setup_sms) to stringResource(R.string.msg_setup_sms_sub)
        ChannelKind.HA -> stringResource(R.string.msg_setup_ha) to stringResource(R.string.msg_setup_ha_sub)
        else -> stringResource(R.string.msg_setup_messages, ch.label) to stringResource(R.string.msg_setup_messages_sub)
    }
    SwListRow(title, Modifier.testTag(MSG_NO_CHANNEL_TAG), subtitle = sub, icon = Icons.Filled.Add, iconTint = Sw.colors.signal, onClick = {
        when (val s = ch.setup) {
            null -> Unit
            is ChannelSetup.Source -> openSource(s.key)
            else -> if (ch.kind == ChannelKind.SMS) explain = true else open(s)
        }
    })
    if (explain) SmsPermissionDialog(onDone = { explain = false; granted.intValue++ })
}

/** SMS: pick a contact's number; Telegram: find the chat the person wrote to the bot from */
@Composable
private fun RecipientHelpers(chosen: String?, to: String, onTo: (String) -> Unit) {
    val ch = LocalMessageChannel.current(chosen)
    when (kindOf(chosen, ch)) {
        ChannelKind.SMS -> ContactRow(to, onTo)
        ChannelKind.TELEGRAM -> if (ch?.ready != false) FindChatRow(onTo)
        else -> Unit
    }
}

/** Pick a contact: the system's phone picker (no contacts permission), its number added to "To". */
@Composable
private fun ContactRow(to: String, onTo: (String) -> Unit) {
    val context = LocalContext.current
    val current by rememberUpdatedState(to)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        val number = runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.trim()
        if (!number.isNullOrEmpty()) onTo(listOf(current.trim(), number).filter { it.isNotEmpty() }.joinToString(", "))
    }
    SwListRow(stringResource(R.string.msg_pick_contact), Modifier.testTag(MSG_CONTACT_TAG), subtitle = stringResource(R.string.msg_pick_contact_sub),
        icon = Icons.Filled.Contacts, onClick = {
            runCatching { launcher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
        })
}

/** Find my chat: the bot's recent chats (getUpdates); one is picked as "To". */
@Composable
private fun FindChatRow(onTo: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var chats by remember { mutableStateOf<List<TelegramSend.Chat>?>(null) }
    val words = mapOf(
        "token" to stringResource(R.string.msg_find_chat_token), "network" to stringResource(R.string.msg_find_chat_network),
        "none" to stringResource(R.string.msg_find_chat_none),
    )
    SwListRow(stringResource(R.string.msg_find_chat), Modifier.testTag(MSG_FIND_CHAT_TAG),
        subtitle = if (busy) stringResource(R.string.msg_test_busy) else problem ?: stringResource(R.string.msg_find_chat_sub),
        icon = Icons.Filled.Search, onClick = if (busy) null else ({
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { MessagesRunner.findChats(context) }
                busy = false
                r.onSuccess { found -> if (found.isEmpty()) problem = words["none"] else { problem = null; chats = found } }
                    .onFailure { e -> problem = words[e.message] ?: words["network"] }
            }
        }))
    chats?.let { list ->
        MessagePickDialog(stringResource(R.string.msg_find_chat_pick), list.map { it.id to it.name }, { chats = null }) { onTo(it) }
    }
}

/**
 * Talk's "Conversation": a tap lists the user's conversations by name (asked of the server only then) and the row shows
 * the picked one's name; older steps with only a token show the token. Not set up yet: the row says so and a tap opens
 * the setup. Under it "Type a code" for a token typed by hand.
 */
@Composable
private fun TalkConversationRows(ch: MessageChannel?, token: String, name: String?, onPick: (String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openSetup = LocalOpenSetup.current
    val find = LocalFindTalkRooms.current
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var rooms by remember { mutableStateOf<List<TalkSend.Room>?>(null) }
    val ready = ch?.ready != false
    val words = mapOf(
        TalkSend.RoomsProblem.NETWORK to stringResource(R.string.msg_talk_pick_network),
        TalkSend.RoomsProblem.LOGIN to stringResource(R.string.msg_talk_pick_login),
        TalkSend.RoomsProblem.NOT_TALK to stringResource(R.string.msg_talk_pick_not_talk),
    )
    val none = stringResource(R.string.msg_talk_pick_none)
    // A code typed by hand (or a step from before names were kept): its name is looked up once and kept next to it.
    androidx.compose.runtime.LaunchedEffect(token, ready) {
        if (!ready || token.isBlank() || !name.isNullOrBlank()) return@LaunchedEffect
        val r = runCatching { find?.invoke() ?: withContext(Dispatchers.IO) { MessagesRunner.findTalkRooms(context) } }.getOrNull() ?: return@LaunchedEffect
        TalkSend.nameOf(r.rooms, token)?.let { onPick(token, it) }
    }
    val sub = when {
        !ready -> stringResource(R.string.msg_talk_pick_setup)
        busy -> stringResource(R.string.msg_test_busy)
        else -> problem ?: stringResource(R.string.msg_talk_pick_sub)
    }
    Column {
        Column(Modifier.testTag(MSG_TALK_PICK_TAG)) { io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(
            RowText(stringResource(R.string.msg_to_talk), sub, error = if (ready && token.isBlank() && problem == null) stringResource(R.string.required_field) else null),
            onClick = when {
                !ready -> ({ ch?.setup?.let(openSetup); Unit })
                busy -> null
                else -> ({
                    busy = true
                    scope.launch {
                        val r = find?.invoke() ?: withContext(Dispatchers.IO) { MessagesRunner.findTalkRooms(context) }
                        busy = false
                        problem = r.problem?.let { words[it] } ?: if (r.rooms.isEmpty()) none else null
                        if (problem == null) rooms = r.rooms
                    }
                })
            },
        ) { io.github.excusemi.pulsesquared.ui.design.RowValue(name?.takeIf { token.isNotBlank() } ?: token.ifBlank { null }) } }
        if (ready) SettingTextRow(RowText(stringResource(R.string.msg_talk_type_code), stringResource(R.string.msg_to_talk_about)),
            token, { onPick(it.trim(), null) }, maxLength = 200, shownAs = if (token.isBlank()) stringResource(R.string.not_set) else token)
    }
    rooms?.let { list ->
        MessagePickDialog(stringResource(R.string.msg_talk_pick_title), list.map { it.token to it.name }, { rooms = null }) { picked ->
            onPick(picked, list.firstOrNull { it.token == picked }?.name)
        }
    }
}

/** What "Conversation" asks for the Talk user's conversations; null: the server (tests give their own). */
val LocalFindTalkRooms = staticCompositionLocalOf<(suspend () -> TalkSend.Rooms)?> { null }

/** One of [items] (id to name) picked with radio buttons; OK hands its id to [onPick]. Scrolls when long. */
@Composable
fun MessagePickDialog(title: String, items: List<Pair<String, String>>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var pick by remember(items) { mutableStateOf(items.first().first) }
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok),
        onConfirm = { onDismiss(); onPick(pick) }, dismiss = stringResource(R.string.cancel)) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            items.forEach { (id, name) ->
                Row(Modifier.fillMaxWidth().selectable(id == pick, role = Role.RadioButton) { pick = id }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(id == pick, onClick = null)
                    Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

/** The preview's values where the phone is now ([MessagesRunner.placeholderValues]); null until read, or without a location. */
val LocalPreviewValues = staticCompositionLocalOf<(suspend (Travel) -> Map<String, String>?)?> { null }

const val MSG_TRAVEL_TAG = "msg-travel"

/** "Travel by": Automatic (what the phone saw today), car, bike or on foot. */
@Composable
private fun TravelRow(travel: Travel, onPick: (Travel) -> Unit) {
    val all = Travel.entries
    Column(Modifier.testTag(MSG_TRAVEL_TAG)) {
        io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow(RowText(stringResource(R.string.msg_travel),
            if (travel == Travel.AUTO) stringResource(R.string.msg_travel_auto_line) else stringResource(R.string.msg_travel_sub)),
            all.map { stringResource(travelWord(it)) }, all.indexOf(travel)) { onPick(all[it]) }
    }
}

private fun travelWord(t: Travel): Int = when (t) {
    Travel.AUTO -> R.string.msg_travel_auto
    Travel.CAR -> R.string.msg_travel_car
    Travel.BIKE -> R.string.msg_travel_bike
    Travel.WALK -> R.string.msg_travel_walk
}

/** "by car": the way the preview's arrival time took; null for none known. */
@Composable
private fun travelBy(id: String?): String? = when (id) {
    Travel.CAR.id -> stringResource(R.string.msg_travel_by_car)
    Travel.BIKE.id -> stringResource(R.string.msg_travel_by_bike)
    Travel.WALK.id -> stringResource(R.string.msg_travel_by_walk)
    else -> null
}

/** The preview's values: the real ones where known (the last location), "[area]" style marks for the rest. */
@Composable
private fun previewValues(travel: Travel): Map<String, String> {
    val context = LocalContext.current
    val read = LocalPreviewValues.current
    val real by androidx.compose.runtime.produceState<Map<String, String>?>(null, travel) {
        value = runCatching { if (read != null) read(travel) else withContext(Dispatchers.IO) { MessagesRunner.placeholderValues(context, MessagesRunner.PREVIEW_MS, staleOk = true, travel = travel) } }.getOrNull()
    }
    val marks = mapOf(MessagePlaceholders.NEAR to stringResource(R.string.msg_preview_mark_near),
        MessagePlaceholders.DISTANCE to stringResource(R.string.msg_preview_mark_distance), MessagePlaceholders.ETA to stringResource(R.string.msg_preview_mark_eta))
    // The way the arrival time takes: as read, else as set (Automatic unknown says none).
    val mode = real?.get(MessagePlaceholders.TRAVEL) ?: travel.takeIf { it != Travel.AUTO }?.id
    return MessagePlaceholders.preview(real, marks) + (mode?.let { mapOf(MessagePlaceholders.TRAVEL to it) } ?: emptyMap())
}

/**
 * The message's text: a field written as it is typed (saved after a short pause and when the page closes), its
 * placeholders as chips under it (a tap puts one at the cursor) and a preview with example values.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageTextRow(name: String, value: String, travel: Travel, onChange: (String) -> Unit) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val save by rememberUpdatedState(onChange)
    val saved by rememberUpdatedState(value)
    LaunchedEffect(field.text) {
        delay(600)
        if (field.text != saved) save(field.text)
    }
    DisposableEffect(Unit) { onDispose { if (field.text != saved) save(field.text) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp)) {
        OutlinedTextField(field, { field = TextFieldValue(it.text.take(1000), it.selection, it.composition) }, Modifier.fillMaxWidth().testTag(MSG_TEXT_TAG),
            label = { Text(name) }, minLines = 2, maxLines = 6)
        Text(stringResource(R.string.msg_ph_title), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            MessagePlaceholders.NAMES.forEach { n ->
                AssistChip(onClick = {
                    val token = MessagePlaceholders.token(n)
                    val t = field.text
                    val at = field.selection.start.coerceIn(0, t.length)
                    val end = field.selection.end.coerceIn(at, t.length)
                    val text = t.substring(0, at) + token + t.substring(end)
                    field = TextFieldValue(text, TextRange(at + token.length))
                }, label = { Text(stringResource(chipWord(n)), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag(msgChipTag(n)))
            }
        }
        if (MessagePlaceholders.uses(field.text)) {
            val values = previewValues(travel)
            val preview = MessagePlaceholders.fill(field.text.trim(), values)
            // With {eta}: the way it took ("Preview (by car): ...").
            val by = travelBy(values[MessagePlaceholders.TRAVEL]).takeIf { MessagePlaceholders.token(MessagePlaceholders.ETA) in field.text }
            Text(if (by != null) stringResource(R.string.msg_preview_by, by, preview) else stringResource(R.string.msg_preview, preview), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp).testTag(MSG_PREVIEW_TAG))
            Text(stringResource(R.string.msg_preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp))
        }
    }
}

private fun chipWord(name: String): Int = when (name) {
    MessagePlaceholders.NEAR -> R.string.msg_ph_near
    MessagePlaceholders.DISTANCE -> R.string.msg_ph_distance
    else -> R.string.msg_ph_eta
}
