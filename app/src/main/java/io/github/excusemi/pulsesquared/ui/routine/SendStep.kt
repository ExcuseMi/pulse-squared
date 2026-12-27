package io.github.excusemi.pulsesquared.ui.routine

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.messages.SendFailure
import io.github.excusemi.pulsesquared.messages.SendOutcome
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.messages.TalkSend
import io.github.excusemi.pulsesquared.messages.TelegramSend
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.ProblemText
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What "Send a message" does outside the page, each only after a tap: a test send, the bot's chats, the Talk conversations. */
class SendTools(
    val test: suspend (Map<String, String>) -> SendOutcome,
    val chats: suspend () -> Result<List<TelegramSend.Chat>>,
    val rooms: suspend () -> TalkSend.Rooms,
) {
    companion object {
        fun of(c: Context) = SendTools(
            // The routine's own send, without the buzz after it.
            test = { p -> io.github.excusemi.pulsesquared.routine.live.AppActions.messageSend(c, null, p).run(p, "test", feedback = false) },
            chats = { withContext(Dispatchers.IO) { MessagesRunner.findChats(c) } },
            rooms = { withContext(Dispatchers.IO) { MessagesRunner.findTalkRooms(c) } },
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
const val SEND_CODE_TAG = "routine-send-code"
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
fun ContactRow(onNumber: (String) -> Unit) {
    val context = LocalContext.current
    val add by rememberUpdatedState(onNumber)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    SwListRow(stringResource(R.string.msg_pick_contact), Modifier.testTag(SEND_CONTACT_TAG), subtitle = stringResource(R.string.msg_pick_contact_sub),
        icon = Icons.Filled.Contacts, onClick = { runCatching { launcher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) } })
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

/** "Add my location": on it says when Android keeps the location from the app, with a tap to allow it. */
@Composable
fun LocationRow(text: RowText, on: Boolean, access: LocationAccess, onAllow: (AppPermission) -> Unit, onChange: (Boolean) -> Unit) =
    SettingRowFrame(text, onClick = { onChange(!on) }, below = if (!on || access == LocationAccess.ALWAYS) null else ({ LocationNote(access, onAllow) })) {
        Switch(checked = on, onCheckedChange = onChange)
    }

/** The same for a text that says where the phone is, without the switch. */
@Composable
fun LocationNoteRow(access: LocationAccess, onAllow: (AppPermission) -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp)) { LocationNote(access, onAllow) }

@Composable
private fun LocationNote(access: LocationAccess, onAllow: (AppPermission) -> Unit) {
    val open = access == LocationAccess.WHILE_OPEN
    ProblemText(stringResource(if (open) R.string.msg_loc_open else R.string.msg_loc_none), Modifier.padding(top = 4.dp), tint = Sw.colors.signal)
    SwTextButton(stringResource(R.string.perm_allow), { onAllow(if (open) AppPermission.BACKGROUND_LOCATION else AppPermission.LOCATION) }, Modifier.testTag(SEND_ALLOW_TAG))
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
fun TestRow(step: String, fields: Map<String, String>, to: String) {
    val tools = sendTools()
    val busy = TestSends.busy(step)
    val r = TestSends.result(step, fields)
    SwListRow(stringResource(R.string.msg_test), Modifier.testTag(SEND_TEST_TAG), subtitleLines = 3,
        subtitle = if (busy) stringResource(R.string.msg_test_busy) else if (r != null) sendText(r) else stringResource(R.string.msg_test_sub, to),
        icon = Icons.AutoMirrored.Filled.Send, iconTint = if (r?.result is SendResult.Failed) Sw.colors.signal else MaterialTheme.colorScheme.primary,
        onClick = { TestSends.send(step, fields, tools.test) })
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
