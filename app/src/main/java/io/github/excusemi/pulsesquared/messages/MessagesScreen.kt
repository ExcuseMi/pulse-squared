package io.github.excusemi.pulsesquared.messages

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Search
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen

const val MESSAGES_PAGE_TAG = "messages-page"
const val MESSAGES_ROW_TAG = "connection-messages"

/** What the Messages page shows: the accounts as set, and whether this phone may send SMS. */
data class MessagesUi(val settings: MessagesSettings = MessagesSettings(), val sms: Boolean = false)

/** Routines > Connections > Messages: the ways to send that need an account or a permission. Each change is saved at once. */
@Composable
fun MessagesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { MessagesRunner.store(context) }
    var tick by remember { mutableIntStateOf(0) }
    val ui = remember(tick) {
        MessagesUi(store.get(), context.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED)
    }
    var asking by remember { mutableStateOf(false) }
    MessagesContent(ui, onBack, onSet = { key, v ->
        store.set(key, v)
        // The App log names what changed, never its value.
        AppLog.log(LogSource.App, "Messages: ${key.substringBefore('.')} ${key.substringAfter('.')} " + if (v.isBlank()) "removed" else "set")
        tick++
    }, onSms = { asking = true }, onTalkTest = { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MessagesRunner.findTalkRooms(context) } })
    if (asking) SmsPermissionDialog(onDone = { asking = false; tick++ })
}

@Composable
fun MessagesContent(
    ui: MessagesUi, onBack: () -> Unit = {}, onSet: (String, String) -> Unit = { _, _ -> }, onSms: () -> Unit = {},
    /** "Test the connection" of Talk: reads the conversations (off the main thread); null: the row does nothing. */
    onTalkTest: (suspend () -> TalkSend.Rooms)? = null,
) {
    val set = stringResource(R.string.msg_set)
    val none = stringResource(R.string.not_set)
    val s = ui.settings
    SwScreen(stringResource(R.string.msg_page), onBack = onBack, modifier = Modifier.testTag(MESSAGES_PAGE_TAG)) {
        GroupCard(title = stringResource(R.string.msg_way_sms), rows = listOf<@Composable () -> Unit>({
            SettingRowFrame(RowText(stringResource(R.string.msg_sms_row), stringResource(if (ui.sms) R.string.msg_sms_on_sub else R.string.msg_sms_off_sub)),
                Modifier.testTag("messages-sms"), onClick = if (ui.sms) null else onSms) {
                RowValue(stringResource(if (ui.sms) R.string.msg_allowed else R.string.msg_not_allowed))
            }
        }))
        GroupCard(title = stringResource(R.string.msg_way_telegram), rows = listOf<@Composable () -> Unit>({
            SettingTextRow(RowText(stringResource(R.string.msg_telegram_token), stringResource(R.string.msg_telegram_token_sub)), s.telegramToken.orEmpty(),
                { onSet(MessagesStore.TELEGRAM_TOKEN, it) }, maxLength = 100, shownAs = if (s.telegramReady) set else none, secret = true,
                modifier = Modifier.testTag("messages-telegram-token"))
        }))
        GroupCard(title = stringResource(R.string.msg_way_talk), rows = listOf<@Composable () -> Unit>(
            {
                SettingTextRow(RowText(stringResource(R.string.msg_talk_server), stringResource(R.string.msg_talk_server_sub),
                    error = if (!s.talkServer.isNullOrBlank() && TalkSend.server(s.talkServer) == null) stringResource(R.string.msg_talk_server_bad) else null),
                    s.talkServer.orEmpty(), { onSet(MessagesStore.TALK_SERVER, it) }, maxLength = 200,
                    shownAs = if (s.talkServer.isNullOrBlank()) none else null)
            },
            {
                SettingTextRow(RowText(stringResource(R.string.msg_talk_user)), s.talkUser.orEmpty(), { onSet(MessagesStore.TALK_USER, it) }, maxLength = 100,
                    shownAs = if (s.talkUser.isNullOrBlank()) none else null)
            },
            {
                SettingTextRow(RowText(stringResource(R.string.msg_talk_password), stringResource(R.string.msg_talk_password_sub)), s.talkPassword.orEmpty(),
                    { onSet(MessagesStore.TALK_PASSWORD, it) }, maxLength = 100, shownAs = if (!s.talkPassword.isNullOrBlank()) set else none, secret = true)
            },
            { TalkTestRow(s.talkReady, onTalkTest) },
        ))
        InfoNote(stringResource(R.string.msg_page_note))
        InfoNote(stringResource(R.string.msg_page_others))
    }
}

/** Talk's "Test the connection": reads the conversation list and says OK with the count, or why not. */
@Composable
private fun TalkTestRow(ready: Boolean, test: (suspend () -> TalkSend.Rooms)?) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TalkSend.Rooms?>(null) }
    val r = result
    val sub = when {
        !ready -> stringResource(R.string.msg_talk_test_not_ready)
        busy -> stringResource(R.string.msg_test_busy)
        r == null -> stringResource(R.string.msg_talk_test_sub)
        else -> when (r.problem) {
            null -> androidx.compose.ui.res.pluralStringResource(R.plurals.msg_talk_test_ok, r.rooms.size, r.rooms.size)
            TalkSend.RoomsProblem.NETWORK -> stringResource(R.string.msg_talk_pick_network)
            TalkSend.RoomsProblem.LOGIN -> stringResource(R.string.msg_talk_pick_login)
            TalkSend.RoomsProblem.NOT_TALK -> stringResource(R.string.msg_talk_pick_not_talk)
        }
    }
    io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.msg_talk_test), Modifier.testTag(MESSAGES_TALK_TEST_TAG), subtitle = sub,
        icon = Icons.Filled.Search,
        iconTint = if (r?.problem != null) io.github.excusemi.pulsesquared.theme.Sw.colors.signal else androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
        onClick = if (!ready || busy || test == null) null else ({
            busy = true
            scope.launch { result = try { test() } finally { busy = false } }
        }))
}

const val MESSAGES_TALK_TEST_TAG = "messages-talk-test"

/** The Messages row of Connections: what is set up there. */
@Composable
fun MessagesConnectionRow(onOpen: () -> Unit) {
    val context = LocalContext.current
    val ui = remember {
        MessagesUi(runCatching { MessagesRunner.store(context).get() }.getOrDefault(MessagesSettings()),
            context.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED)
    }
    MessagesConnectionRowContent(ui, onOpen)
}

@Composable
fun MessagesConnectionRowContent(ui: MessagesUi, onOpen: () -> Unit = {}) {
    val names = listOfNotNull(
        stringResource(R.string.msg_way_sms).takeIf { ui.sms },
        stringResource(R.string.msg_way_telegram).takeIf { ui.settings.telegramReady },
        stringResource(R.string.msg_way_talk).takeIf { ui.settings.talkReady },
    )
    SwListRow(stringResource(R.string.msg_page), Modifier.testTag(MESSAGES_ROW_TAG),
        subtitle = if (names.isEmpty()) stringResource(R.string.msg_page_row_none) else stringResource(R.string.msg_page_row_set, names.joinToString(", ")),
        icon = Icons.Filled.Forum, opens = true, onClick = onOpen)
}
