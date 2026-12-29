package io.github.excusemi.pulsesquared.ui.routine

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessagePlaceholders
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.MessageText
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.messages.SendFailure
import io.github.excusemi.pulsesquared.messages.SendOutcome
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.messages.TalkSend
import io.github.excusemi.pulsesquared.messages.TelegramSend
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routine.engine.RoutineText
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Problem
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.ProblemText
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What "Send a message" does outside the page: a test send, the bot's chats and the Talk conversations each only after a
 * tap; [where] the phone is for the preview, read only while the message says it.
 */
class SendTools(
    val test: suspend (fields: Map<String, String>, title: String) -> SendOutcome,
    val chats: suspend () -> Result<List<TelegramSend.Chat>>,
    val rooms: suspend () -> TalkSend.Rooms,
    val where: suspend () -> MessagesRunner.Where? = { null },
) {
    companion object {
        fun of(c: Context) = SendTools(
            // The routine's own send, without the buzz after it.
            test = { p, title -> io.github.excusemi.pulsesquared.routine.live.AppActions.messageSend(c, null, p).run(p, "test", feedback = false, title = title) },
            chats = { withContext(Dispatchers.IO) { MessagesRunner.findChats(c) } },
            rooms = { withContext(Dispatchers.IO) { MessagesRunner.findTalkRooms(c) } },
            where = { withContext(Dispatchers.IO) { MessagesRunner.where(c) } },
        )
    }
}

/** null: the app's own; tests give theirs. */
val LocalSendTools = staticCompositionLocalOf<SendTools?> { null }

@Composable
private fun sendTools(): SendTools {
    val context = LocalContext.current
    return LocalSendTools.current ?: remember(context) { SendTools.of(context.applicationContext) }
}

/** Whether a message can carry the location: Android allows it always, only while the app is open (a routine runs without it), or not. */
enum class LocationAccess {
    ALWAYS, WHILE_OPEN, NONE;

    companion object {
        fun of(c: Context): LocationAccess = when {
            !AppPermissions.granted(c, AppPermission.LOCATION) -> NONE
            !AppPermissions.granted(c, AppPermission.BACKGROUND_LOCATION) -> WHILE_OPEN
            else -> ALWAYS
        }
    }
}

const val SEND_CONTACT_TAG = "routine-send-contact"
const val SEND_FIND_CHAT_TAG = "routine-send-find-chat"
const val SEND_ROOM_TAG = "routine-send-room"
const val SEND_PREVIEW_TAG = "routine-send-preview"
const val SEND_ZONE_TAG = "routine-send-zone"
const val SEND_ALLOW_TAG = "routine-send-allow-location"
const val SEND_TEST_TAG = "routine-send-test"

/** The keyboard for what this way sends to. */
val ChannelKind.keyboard: KeyboardType get() = when (this) {
    ChannelKind.SMS -> KeyboardType.Phone
    ChannelKind.WEB -> KeyboardType.Uri
    ChannelKind.EMAIL -> KeyboardType.Email
    else -> KeyboardType.Text
}

/** Pick a contact: the system's phone number picker, which needs no contacts permission; [onNumber] gets the number picked. */
@Composable
private fun ContactButton(onNumber: (String) -> Unit) {
    val context = LocalContext.current
    val add by rememberUpdatedState(onNumber)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    FieldButton(stringResource(R.string.msg_pick_contact), Icons.Filled.Contacts, SEND_CONTACT_TAG) { runCatching { launcher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) } }
}

/** The chats that wrote to the bot, by name. */
@Composable
fun ChatDialog(onPick: (id: String, name: String) -> Unit, onDismiss: () -> Unit) {
    val tools = sendTools()
    FindDialog(stringResource(R.string.msg_find_chat_pick), {
        tools.chats().fold({ l -> Found(l.map { it.id to it.name }, R.string.msg_find_chat_none.takeIf { l.isEmpty() }) },
            { e -> Found(problem = if (e.message == "token") R.string.msg_find_chat_token else R.string.msg_find_chat_network) })
    }, onPick, onDismiss)
}

/** The Talk user's conversations, by name. */
@Composable
fun RoomDialog(onPick: (id: String, name: String) -> Unit, onDismiss: () -> Unit) {
    val tools = sendTools()
    FindDialog(stringResource(R.string.msg_talk_pick_title), {
        val r = tools.rooms()
        Found(r.rooms.map { it.token to it.name }, when (r.problem) {
            TalkSend.RoomsProblem.NETWORK -> R.string.msg_talk_pick_network
            TalkSend.RoomsProblem.LOGIN -> R.string.msg_talk_pick_login
            TalkSend.RoomsProblem.NOT_TALK -> R.string.msg_talk_pick_not_talk
            null -> R.string.msg_talk_pick_none.takeIf { r.rooms.isEmpty() }
        })
    }, onPick, onDismiss)
}

private class Found(val items: List<Pair<String, String>> = emptyList(), val problem: Int? = null)

/** Asks a server once when it opens (after a tap), then lists what it said by name, or says why not with "Try again". */
@Composable
private fun FindDialog(title: String, find: suspend () -> Found, onPick: (String, String) -> Unit, onDismiss: () -> Unit) {
    var tries by remember { mutableIntStateOf(0) }
    val found by produceState<Found?>(null, tries) { value = null; value = find() }
    val f = found
    when {
        f == null -> SwDialog(title, onDismiss, confirm = stringResource(R.string.cancel), onConfirm = onDismiss) { Text(stringResource(R.string.load_loading)) }
        f.problem != null -> SwDialog(title, onDismiss, confirm = stringResource(R.string.load_try_again), onConfirm = { tries++ }, dismiss = stringResource(R.string.cancel)) {
            Text(stringResource(f.problem))
        }
        else -> ChoiceDialog(title, f.items.map { it.second }, -1, { i -> onPick(f.items[i].first, f.items[i].second) }, onDismiss)
    }
}

/** "Distance to": the place of the person's the text's distance is to; Home for none kept or one since removed, as when it is sent. */
@Composable
fun ZoneRow(places: List<Ref>, zone: String?, onAdd: () -> Unit, onPick: (String) -> Unit) {
    val title = stringResource(R.string.msg_ph_distance)
    if (places.isEmpty()) {
        SwListRow(title, Modifier.testTag(SEND_ZONE_TAG), subtitle = stringResource(R.string.rp_no_places_tap),
            icon = Icons.Filled.Add, iconTint = Sw.colors.signal, opens = true, onClick = onAdd)
        return
    }
    val home = stringResource(R.string.phoneev_place_home)
    val at = places.indexOfFirst { it.id == zone }.takeIf { it >= 0 } ?: places.indexOfFirst { it.id == PhonePlaces.HOME_ID }
    Column(Modifier.testTag(SEND_ZONE_TAG)) {
        SettingChoiceRow(RowText(title), places.map { if (it.id == PhonePlaces.HOME_ID) home else it.label }, at.takeIf { it >= 0 },
            unlisted = stringResource(R.string.not_set)) { onPick(places[it].id) }
    }
}

/** Android keeps the location from the app: what the message does then, and a tap to allow it. */
@Composable
private fun LocationNote(access: LocationAccess, onAllow: (AppPermission) -> Unit) {
    val open = access == LocationAccess.WHILE_OPEN
    ProblemText(stringResource(if (open) R.string.msg_loc_open else R.string.msg_loc_none), Modifier.padding(top = 8.dp), tint = Sw.colors.signal)
    SwTextButton(stringResource(R.string.perm_allow), { onAllow(if (open) AppPermission.BACKGROUND_LOCATION else AppPermission.LOCATION) }, Modifier.testTag(SEND_ALLOW_TAG))
}

/**
 * The texts of one step while they are typed: each field's cursor, and the text field [last] in use, where a value goes.
 * What is typed goes to the routine at once; what comes back from it is not put over newer typing.
 */
@Stable
class SendDraft(last: String = MessageStep.TEXT, private val cursors: Map<String, TextRange> = emptyMap()) {
    var last by mutableStateOf(last)
    private val typed = mutableStateMapOf<String, TextFieldValue>()
    /** By field, what went to the routine and has not come back yet. */
    private val sent = HashMap<String, ArrayDeque<String>>()

    /** The field [param] with the routine's text [kept] until something is typed. */
    fun value(param: String, kept: String): TextFieldValue = typed[param] ?: TextFieldValue(kept, (cursors[param] ?: TextRange(kept.length)).let { TextRange(it.start.coerceAtMost(kept.length), it.end.coerceAtMost(kept.length)) })

    /** [v] is in the field now; whether its text is a new one, to be kept. */
    fun type(param: String, v: TextFieldValue, kept: String): Boolean {
        val new = v.text != value(param, kept).text
        typed[param] = v
        if (new) sent.getOrPut(param) { ArrayDeque() }.addLast(v.text)
        return new
    }

    /** The routine has [kept] now: typed here, or set elsewhere (a picked contact), which the field takes over. */
    fun kept(param: String, kept: String) {
        val q = sent[param]
        if (q != null && kept in q) { while (q.removeFirst() != kept) Unit; return }
        if (typed[param]?.text?.let { it != kept } == true) { q?.clear(); typed[param] = TextFieldValue(kept, TextRange(kept.length)) }
    }

    companion object {
        /** The cursors and the field last in use; the texts themselves are the routine's. */
        val Saver = listSaver<SendDraft, Any>(
            save = { d -> listOf<Any>(d.last) + d.typed.flatMap { (k, v) -> listOf(k, v.selection.start, v.selection.end) } },
            restore = { l -> SendDraft(l[0] as String, l.drop(1).chunked(3).associate { (k, a, b) -> k as String to TextRange(a as Int, b as Int) }) })
    }
}

/** What the rows of a "Send a message" step are made of. [title]: the routine's, an email's subject when it has none. */
class SendStepUi(val routine: Routine, val step: StepCall, val shown: List<ParamSpec>, val values: List<ValueSpec>, val openValues: Boolean, val title: String,
    val problems: List<Problem>, val env: RoutinePageEnv, val say: RoutineSay, val links: RoutinePageLinks)

/**
 * "Send a message" in its step, all of it on the page: the way to send, then the message in the order it is read, each
 * text a field to type in; under the text its values and the place a distance is to; then the preview, "Send a test",
 * and how the watch is told. [typeIn]: the field that gets the cursor.
 */
@Composable
fun sendStepRows(ui: SendStepUi, typeIn: ArgPath?, onTypeIn: () -> Unit, onTyping: (Boolean) -> Unit, onPick: (ArgPath) -> Unit, onFindChat: (ArgPath) -> Unit,
    onChange: (Routine) -> Unit, onType: (Routine, ArgPath) -> Unit): List<@Composable () -> Unit> {
    val draft = rememberSaveable(saver = SendDraft.Saver) { SendDraft() }
    val r = ui.routine
    val call = ui.step.call
    val words = ui.say.send
    val env = ui.env
    val channel = SendRows.channel(call, ui.shown)
    val kind = SendRows.kind(channel)
    val ready = channel !in env.waysToSetUp
    fun path(param: String) = ArgPath(Part.Step(ui.step.id), param)
    fun kept(param: String) = Params.text(call.arg(param)).orEmpty()
    fun set(param: String, text: String) = SendRows.set(r, path(param), text.takeIf { it.isNotEmpty() }?.let { Arg.Scalar(it) })
    fun type(p: ParamSpec, v: TextFieldValue) { if (draft.type(p.id, v, kept(p.id))) onType(set(p.id, v.text), path(p.id)) }
    fun insert(p: ParamSpec, value: ValueSpec) { ValueTokens.insert(draft.value(p.id, kept(p.id)), value, (p.type as ParamType.Text).max)?.let { type(p, it) } }
    val field: @Composable (ParamSpec) -> Unit = { p ->
        SendField(p, draft, kept(p.id), SendRows.values(call, p.id, ui.values, words), kind, ui.openValues, ui.problems.any { it.part == path(p.id).part && it.param == p.id },
            name = if (p.id == MessageStep.TO && kind?.named == true) kept(MessageStep.TO_NAME).takeIf { it.isNotBlank() && kept(p.id).isNotBlank() } else null,
            focus = typeIn == path(p.id), onTypeIn, onTyping) { type(p, it) }
    }
    fun row(param: String): (@Composable () -> Unit)? = ui.shown.firstOrNull { it.id == param }?.let { p -> { ParamRow(p, call, path(param), ui.problems, ui.say, onPick) { at, a -> onChange(RoutineEdit.set(r, at, a)) } } }
    fun spec(param: String) = ui.shown.firstOrNull { it.id == param && it.type is ParamType.Text }
    return buildList {
        row(MessageStep.CHANNEL)?.let(::add)
        // The way picked is not set up yet: what it needs, a tap opens where that is done.
        channel?.let(env.waysToSetUp::get)?.let { way -> add @Composable {
            WaySetupRow(way) { RefReturn.start(r.id, path(MessageStep.CHANNEL).code, RefAdd.EMAIL.kind, env.all(RefAdd.EMAIL.kind).map { it.id }.toSet()) }
        } }
        // The message as it is read, one block: its fields are boxes, no lines between them.
        add @Composable {
            Column {
                FieldColumn {
                    spec(MessageStep.TO)?.let { p -> key(p.id) {
                        field(p)
                        when (kind) {
                            ChannelKind.SMS -> ContactButton { onChange(set(p.id, SendRows.addNumber(kept(p.id), it))) }
                            ChannelKind.TELEGRAM -> if (ready) FieldButton(stringResource(R.string.msg_find_chat), Icons.Filled.Search, SEND_FIND_CHAT_TAG) { onFindChat(path(p.id)) }
                            ChannelKind.NCTALK -> if (ready) FieldButton(stringResource(R.string.msg_talk_pick), Icons.Filled.Search, SEND_ROOM_TAG) { onPick(path(p.id)) }
                            else -> Unit
                        }
                    } }
                    spec(MessageStep.SUBJECT)?.let { p -> key(p.id) { field(p) } }
                    spec(MessageStep.TEXT)?.let { p -> key(p.id) {
                        field(p)
                        // Into the text field last in use; a way without that field: the text. A start's own "text" too: in
                        // a web body its {text} is the message.
                        ValueChips(SendRows.values(call, MessageStep.TEXT, ui.values, words)) { v -> insert(spec(draft.last)?.takeUnless { it.id == MessageStep.BODY && v.id in RoutineText.BODY_KEEP } ?: p, v) }
                    } }
                }
                if (MessagePlaceholders.DISTANCE in SendRows.places(call, ui.shown, ui.values)) ZoneRow(remember(env) { env.all(RefKinds.PLACE) }, Params.ids(call.arg(MessageStep.ZONE)).firstOrNull(),
                    onAdd = { ui.links.addNew(RefAdd.PLACE) }) { onChange(RoutineEdit.set(r, path(MessageStep.ZONE), Arg.Scalar(it))) }
            }
        }
        row(MessageStep.METHOD)?.let(::add)
        spec(MessageStep.BODY)?.let { p -> add @Composable {
            FieldColumn {
                field(p)
                ValueChips(listOfNotNull(words.message)) { v -> draft.last = p.id; insert(p, v) }
            }
        } }
        row(MessageStep.LOCATION)?.let(::add)
        val said = listOf(MessageStep.SUBJECT, MessageStep.TEXT, MessageStep.BODY).any { spec(it) != null && kept(it).isNotBlank() } || Params.switch(call.arg(MessageStep.LOCATION))
        if (said) add @Composable {
            SendPreview(r.id + "/" + ui.step.id, SendRows.fields(call, ui.shown, ui.values, ui.openValues, ui.title), ui.title, kind ?: ChannelKind.EMAIL, env, words.places, ui.links.askAccess)
        }
        // Once it can be sent: a real send, now.
        if (ready) SendRows.test(call, ui.shown, ui.values, ui.openValues, ui.title)?.let { fields -> add @Composable {
            TestRow(r.id + "/" + ui.step.id, fields, SendRows.named(kind, fields[MessageStep.TO], fields[MessageStep.TO_NAME]) ?: kind?.recipients(fields[MessageStep.TO]).orEmpty().joinToString(", "), ui.title)
        } }
        ui.shown.filter { it.id !in OWN }.forEach { p -> row(p.id)?.let(::add) }
    }
}

/** The fields [sendStepRows] places itself; the rest (how the watch is told) come last. */
private val OWN = SendRows.TYPED + setOf(MessageStep.CHANNEL, MessageStep.METHOD, MessageStep.LOCATION)

@Composable
private fun FieldColumn(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** One text of the message, typed on the page. [name]: who a code is; [focus]: it gets the cursor now. */
@Composable
private fun SendField(p: ParamSpec, draft: SendDraft, kept: String, values: List<ValueSpec>, kind: ChannelKind?, openValues: Boolean, problem: Boolean, name: String?,
    focus: Boolean, onFocus: () -> Unit, onTyping: (Boolean) -> Unit, onType: (TextFieldValue) -> Unit) {
    val to = p.id == MessageStep.TO
    val v = draft.value(p.id, kept)
    LaunchedEffect(kept) { draft.kept(p.id, kept) }
    val cursor = remember { FocusRequester() }
    LaunchedEffect(focus) { if (focus) { cursor.requestFocus(); onFocus() } }
    var focused by remember { mutableStateOf(false) }
    // Half a number is not a wrong one yet: said once typing rests.
    var rests by remember { mutableStateOf(true) }
    LaunchedEffect(v.text) { if (!rests) { delay(WRONG_MS); rests = true } }
    ValueField(v, { n -> if (n.text != v.text) rests = false; onType(if (p.id == MessageStep.TEXT || p.id == MessageStep.BODY) n else oneLine(n, if (!to) " " else if (kind == ChannelKind.WEB) "" else ", ")) },
        p.type as ParamType.Text, values, Modifier.testTag(SEND_FIELD_TAG + p.id).focusRequester(cursor)
            .onFocusChanged { f -> if (f.isFocused != focused) { focused = f.isFocused; onTyping(focused); if (focused && !to) draft.last = p.id } },
        label = p.label, help = name ?: p.help,
        keyboard = KeyboardOptions(keyboardType = if (to) kind?.keyboard ?: KeyboardType.Text else KeyboardType.Text,
            capitalization = if (p.id == MessageStep.TEXT || p.id == MessageStep.SUBJECT) KeyboardCapitalization.Sentences else KeyboardCapitalization.None),
        wrong = if (to && rests) SendRows.wrong(kind, v.text, values, openValues) else emptyList(), openValues = openValues, problem = problem && v.text.isBlank())
    // A number may come with the start; offered while it is typed here.
    if (to && focused) ValueChips(values) { value -> ValueTokens.insert(v, value, p.type.max)?.let(onType) }
}

/** [v] without line ends, each [by] this: a field that is one line, however long, pasted lists too. */
private fun oneLine(v: TextFieldValue, by: String): TextFieldValue = if ('\n' !in v.text) v
    else TextFieldValue(v.text.replace("\n", by), TextRange(v.text.take(v.selection.end).replace("\n", by).length))

private const val WRONG_MS = 1200L

/** A field of a message step: "<tag><param id>". */
const val SEND_FIELD_TAG = "routine-send-field:"

/** What fills in the field above it in another way than typing. */
@Composable
private fun FieldButton(text: String, icon: ImageVector, tag: String, onClick: () -> Unit) = SwTextButton(text, onClick, Modifier.testTag(tag), icon = icon)

/** What was read of where the phone is; [where] null: not known. */
private class Read(val where: MessagesRunner.Where?)

/**
 * The message as the receiver gets it, made as a send makes it ([MessageText]). Where the phone is is read once, only
 * while the page is on the screen and the message says it; until then its parts are by name, as a start's values are.
 * What is not known now is left out, as it would be when sent, and said under it; an email's subject with nothing left
 * is [title], the routine's.
 */
@Composable
fun SendPreview(step: String, fields: Map<String, String>, title: String, kind: ChannelKind, env: RoutinePageEnv, words: List<ValueSpec>, onAllow: (AppPermission) -> Unit) {
    val tools = sendTools()
    val link = MessageText.asksLink(fields)
    val asks = link || MessageText.asksPlace(fields, kind)
    val places = remember(env) { env.all(RefKinds.PLACE).map { it.id } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var read by remember(env.location, places) { mutableStateOf(if (env.location == LocationAccess.NONE) Read(null) else null) }
    // Once; not known then: asked again when the page comes back on screen, never by itself.
    LaunchedEffect(asks, lifecycle, env.location, places) {
        if (asks && env.location != LocationAccess.NONE) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { if (read?.where == null) read = Read(tools.where()) }
    }
    // A test looked for a newer position than the last known one here: the preview then shows the place it was sent with.
    val sentAt = TestSends.doneAt(step)
    val seen = remember { longArrayOf(sentAt) }
    LaunchedEffect(sentAt) { if (sentAt != seen[0]) { seen[0] = sentAt; if (read != null && asks && env.location != LocationAccess.NONE) tools.where()?.let { read = Read(it) } } }
    val now = read
    val linkName = stringResource(R.string.msg_preview_link)
    val values = if (now != null) now.where?.values(fields[MessageStep.ZONE]) else MessagePlaceholders.preview(null, words.associate { it.id to "[${it.label}]" })
    val made = MessageText.make(fields, kind, title, if (MessageText.asksPlace(fields, kind)) values else emptyMap(),
        if (!link) null else if (now != null) now.where?.link else "[$linkName]")
    val (subject, text) = MessageText.received(made, kind, fields[MessageStep.TO].orEmpty())
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp)) {
        Text(stringResource(R.string.msg_preview), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(Modifier.fillMaxWidth().padding(top = 6.dp).testTag(SEND_PREVIEW_TAG), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (made.nothing) Text(stringResource(R.string.msg_fail_no_text), style = MaterialTheme.typography.bodyMedium)
                else {
                    if (subject.isNotBlank()) Text(subject, style = MaterialTheme.typography.titleSmall)
                    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (asks && env.location != LocationAccess.ALWAYS) LocationNote(env.location, onAllow)
        val left = words.filter { it.id in made.left }.map { it.label } + listOfNotNull(linkName.takeIf { link && now != null && now.where?.link == null })
        if (left.isNotEmpty() && env.location != LocationAccess.NONE)
            Text(stringResource(R.string.msg_preview_left, left.joinToString(", ")), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The test sends, by step: they go on when their page is left, and their result is still there on the way back. One at a
 * time per step, so coming back while one goes sends nothing twice. In memory only; used on the main thread.
 */
internal object TestSends {
    /** [result] null: still on its way; [at]: when it came (elapsed ms). */
    private class Test(val fields: Map<String, String>, val result: SendOutcome? = null, val at: Long = 0)

    /** A result older than this is no news any more. */
    private const val SHOWN_MS = 10 * 60_000L
    private val tests = mutableStateMapOf<String, Test>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun busy(step: String): Boolean = tests[step]?.let { it.result == null } == true

    /** When the last test of [step] ended (elapsed ms); 0: none did. */
    fun doneAt(step: String): Long = tests[step]?.takeIf { it.result != null }?.at ?: 0L

    /** How the last test of [step] went; none once its [fields] are others. */
    fun result(step: String, fields: Map<String, String>): SendOutcome? =
        tests[step]?.takeIf { it.fields == fields && SystemClock.elapsedRealtime() - it.at < SHOWN_MS }?.result

    fun send(step: String, fields: Map<String, String>, test: suspend (Map<String, String>) -> SendOutcome) {
        if (busy(step)) return
        tests[step] = Test(fields)
        scope.launch {
            val out = try { test(fields) } catch (e: Exception) { SendOutcome(SendResult.Failed(SendFailure.SERVER, e.javaClass.simpleName), 0) }
            tests[step] = Test(fields, out, SystemClock.elapsedRealtime())
        }
    }

    @VisibleForTesting fun clear() = tests.clear()
}

/** "Send a test" of [step] (routine and step): one tap really sends [fields] once, to [to]; then how it went. */
@Composable
fun TestRow(step: String, fields: Map<String, String>, to: String, title: String) {
    val tools = sendTools()
    val busy = TestSends.busy(step)
    val r = TestSends.result(step, fields)
    SwListRow(stringResource(R.string.msg_test), Modifier.testTag(SEND_TEST_TAG), subtitleLines = 3,
        subtitle = if (busy) stringResource(R.string.msg_test_busy) else if (r != null) sendText(r) else stringResource(R.string.msg_test_sub, to),
        icon = Icons.AutoMirrored.Filled.Send, iconTint = if (r?.result is SendResult.Failed) Sw.colors.signal else MaterialTheme.colorScheme.primary,
        onClick = { TestSends.send(step, fields) { tools.test(it, title) } })
}

/** How a send went, as the person reads it. */
@Composable
fun sendText(o: SendOutcome): String = when (val r = o.result) {
    SendResult.Sent -> pluralStringResource(R.plurals.msg_sent, o.recipients, o.recipients)
    is SendResult.Unknown -> stringResource(R.string.msg_sent_unknown)
    is SendResult.Failed -> when (r.failure) {
        SendFailure.NO_NETWORK -> stringResource(R.string.msg_fail_network)
        SendFailure.AUTH -> stringResource(R.string.msg_fail_auth)
        SendFailure.ADDRESS -> stringResource(R.string.msg_fail_address)
        SendFailure.SERVER -> stringResource(R.string.msg_fail_server, r.detail.ifBlank { "?" })
        SendFailure.SETUP -> stringResource(R.string.msg_fail_setup)
        SendFailure.PERMISSION -> stringResource(R.string.msg_fail_permission)
        SendFailure.NO_TEXT -> stringResource(R.string.msg_fail_no_text)
    }
}
