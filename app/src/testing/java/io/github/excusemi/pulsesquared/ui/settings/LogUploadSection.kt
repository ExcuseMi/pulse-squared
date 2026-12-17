package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.logupload.SharingState
import io.github.excusemi.pulsesquared.logupload.UploadStatus
import io.github.excusemi.pulsesquared.logupload.WatchData
import io.github.excusemi.pulsesquared.remotehelp.RemoteHelp
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.watchhealth.SwitchLine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The row that opens the upload server's address and token, shown while none is set. */
internal const val UPLOAD_SERVER_TAG = "upload-server"

/** One of the three Troubleshooting switches. */
internal enum class Share { Log, Data, Remote }

/**
 * The section's state as it is shown: the switches, each one's last result (null before the first), the Support ID
 * (null while nothing is shared) and whether this build can send at all (a server's address and token are set).
 */
internal data class TroubleshootingUi(
    val sharing: SharingState,
    val logLast: String? = null,
    val dataLast: String? = null,
    val remoteLast: String? = null,
    /** The testing session's end ("14:05") while one is on, else null. */
    val sessionUntil: String? = null,
    val supportId: String? = null,
    val canSend: Boolean = true,
)

/**
 * Settings > Troubleshooting: "Share the app log", "Share watch data" and "Remote help", all off until turned on, each
 * after a dialog that says what it sends; the Support ID the server files this install under. A long press on the
 * Support ID card opens the upload server's address and token; while none is set, a row of its own does.
 */
@Composable
fun LogUploadSection() {
    val context = LocalContext.current
    var sharing by remember { mutableStateOf(LogUpload.sharing(context)) }
    var asking by remember { mutableStateOf<Share?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var canSend by remember { mutableStateOf(LogUpload.canSend(context)) }
    val status by LogUpload.status.collectAsState()
    val dataStatus by WatchData.status.collectAsState()
    val remoteLast by RemoteHelp.last.collectAsState()
    val session by io.github.excusemi.pulsesquared.remotehelp.RemoteSession.window.collectAsState()
    fun set(kind: Share, on: Boolean) {
        when (kind) {
            Share.Log -> LogUpload.setEnabled(context, on)
            Share.Data -> WatchData.setOn(context, on)
            Share.Remote -> RemoteHelp.setOn(context, on)
        }
        sharing = LogUpload.sharing(context)
    }
    LogUploadContent(
        TroubleshootingUi(
            sharing,
            logLast = status?.let { statusText(it.first, it.second) },
            dataLast = dataStatus?.let { statusText(it.first, it.second) },
            remoteLast = remoteLast?.let { stringResource(R.string.remote_help_last, it.first, clockText(it.second)) },
            sessionUntil = session?.let { clockText(it.until) },
            supportId = sharing.supportId(LogUpload.deviceId(context)),
            canSend = canSend,
        ),
        onSwitch = { kind, on -> if (on) asking = kind else set(kind, false) },
        onSendNow = { LogUpload.sendNow(context) },
        onCopy = { id -> copy(context, id) },
        onShareId = { id -> shareId(context, id) },
        onAdvanced = { advanced = true },
        onSession = { on ->
            if (on) io.github.excusemi.pulsesquared.remotehelp.RemoteSession.start(context, "turned on on the phone")
            else io.github.excusemi.pulsesquared.remotehelp.RemoteSession.stop(context, "turned off on the phone")
        },
    )
    asking?.let { kind -> ShareDialog(kind, onDismiss = { asking = null }, onConfirm = { asking = null; set(kind, true) }) }
    if (advanced) AdvancedDialog(LogUpload.overrideAddress(context), LogUpload.overrideToken(context), onDismiss = { advanced = false }) { a, t ->
        advanced = false
        LogUpload.setAddress(context, a)
        LogUpload.setToken(context, t)
        canSend = LogUpload.canSend(context)
    }
}

/** The section's picture: no state of its own (previews and screenshots). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LogUploadContent(
    ui: TroubleshootingUi,
    onSwitch: (Share, Boolean) -> Unit = { _, _ -> },
    onSendNow: () -> Unit = {},
    onCopy: (String) -> Unit = {},
    onShareId: (String) -> Unit = {},
    onAdvanced: () -> Unit = {},
    onSession: (Boolean) -> Unit = {},
) {
    val s = ui.sharing
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val never = stringResource(R.string.log_upload_never)
        // While a switch is on, a line of its own under it says how the last send went.
        val logLast = if (s.log) ui.logLast ?: never else null
        val dataLast = if (s.data) ui.dataLast ?: never else null
        val remoteLast = if (s.remote) ui.remoteLast ?: stringResource(R.string.remote_help_none) else null
        val rows = buildList<@Composable () -> Unit> {
            add { SwitchLine(stringResource(R.string.share_log_title), s.log, note = stringResource(R.string.share_log_note), status = logLast, onChange = { onSwitch(Share.Log, it) }) }
            add { SwitchLine(stringResource(R.string.share_data_title), s.data, note = stringResource(R.string.share_data_note), status = dataLast, onChange = { onSwitch(Share.Data, it) }) }
            add { SwitchLine(stringResource(R.string.remote_help_title), s.remote, note = stringResource(R.string.share_remote_note), status = remoteLast, onChange = { onSwitch(Share.Remote, it) }) }
            // Under Remote help, while it is on: the developer uses the app for 30 minutes (off by default, ends by itself).
            if (s.remote && ui.canSend) add {
                SwitchLine(stringResource(R.string.remote_session_title), ui.sessionUntil != null, note = stringResource(R.string.remote_session_note),
                    status = ui.sessionUntil?.let { stringResource(R.string.remote_session_until, it) }, onChange = onSession)
            }
            if (s.uploads && ui.canSend) add {
                SwListRow(stringResource(R.string.log_upload_send_now), subtitle = stringResource(R.string.log_upload_send_now_sub),
                    onClick = onSendNow, modifier = Modifier.testTag("log-upload-send"))
            }
        }
        GroupCard(title = stringResource(R.string.share_title), rows = rows)
        if (!ui.canSend) {
            // No server entered (the public build has none built in): say so, and a row that opens the address and token.
            InfoNote(stringResource(R.string.share_no_server))
            GroupCard(rows = listOf {
                SwListRow(stringResource(R.string.share_advanced_title), subtitle = stringResource(R.string.share_server_none),
                    onClick = onAdvanced, modifier = Modifier.testTag(UPLOAD_SERVER_TAG))
            })
        }
        SupportIdCard(ui.supportId, onCopy, onShareId, Modifier.combinedClickable(onClick = {}, onLongClick = onAdvanced).testTag("support-id"))
    }
}

/** The Support ID large and spaced for reading out, with Copy and Share; while nothing is shared, a line that says so. */
@Composable
private fun SupportIdCard(id: String?, onCopy: (String) -> Unit, onShare: (String) -> Unit, modifier: Modifier) {
    GroupCard(modifier, title = stringResource(R.string.support_id_title), rows = listOf {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (id == null) {
                Text(stringResource(R.string.support_id_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(id, style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("support-id-value"))
                Text(stringResource(R.string.support_id_mention), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwButton(stringResource(R.string.support_id_copy), { onCopy(id) }, Modifier.testTag("support-id-copy"))
                    SwButton(stringResource(R.string.support_id_share), { onShare(id) }, Modifier.testTag("support-id-share"), kind = ButtonKind.OUTLINED)
                }
            }
        }
    })
}

/** What a switch sends, before it is turned on: Cancel or Turn on. */
@Composable
internal fun ShareDialog(kind: Share, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val (title, body) = when (kind) {
        Share.Log -> R.string.share_log_dialog_title to R.string.share_log_dialog
        Share.Data -> R.string.share_data_dialog_title to R.string.share_data_dialog
        Share.Remote -> R.string.share_remote_dialog_title to R.string.share_remote_dialog
    }
    SwDialog(stringResource(title), onDismiss, confirm = stringResource(R.string.share_turn_on), onConfirm = onConfirm,
        dismiss = stringResource(R.string.share_cancel)) {
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The upload server's address and its token (address empty: the built-in server, when the build has one). */
@Composable
private fun AdvancedDialog(address: String, token: String, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var a by remember { mutableStateOf(address) }
    var t by remember { mutableStateOf(token) }
    SwDialog(stringResource(R.string.share_advanced_title), onDismiss, confirm = stringResource(R.string.ok), onConfirm = { onSave(a, t) },
        dismiss = stringResource(R.string.share_cancel)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.share_advanced_note), style = MaterialTheme.typography.bodySmall)
            Field(stringResource(R.string.log_upload_address), a, { a = it }, secret = false, tag = "log-upload-address")
            Field(stringResource(R.string.log_upload_token), t, { t = it }, secret = true, tag = "log-upload-token")
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, secret: Boolean, tag: String) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
        else KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

private fun copy(context: android.content.Context, id: String) {
    runCatching {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.support_id_title), id))
    }
}

private fun shareId(context: android.content.Context, id: String) {
    runCatching {
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, context.getString(R.string.support_id_share_text, id))
        }
        context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** "Last sent: 21:04" (with the date when it was not today), or what went wrong. */
@Composable
internal fun statusText(status: UploadStatus, atMs: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    val time = clockText(atMs, zone, locale)
    return when (status) {
        UploadStatus.Sent -> stringResource(R.string.log_upload_last_sent, time)
        UploadStatus.Unreachable -> stringResource(R.string.log_upload_failed_net, time)
        UploadStatus.WrongToken -> stringResource(R.string.log_upload_failed_auth, time)
        UploadStatus.TooBig -> stringResource(R.string.log_upload_failed_big, time)
        is UploadStatus.Http -> stringResource(R.string.log_upload_failed_http, time, status.code)
    }
}

/** "21:04" (with the date when it was not today), as the phone shows times (12 or 24 hours), not as the language would. */
@Composable
internal fun clockText(atMs: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    val at = Instant.ofEpochMilli(atMs).atZone(zone)
    val clock = io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, io.github.excusemi.pulsesquared.i18n.hour24(), locale)
    return if (at.toLocalDate() == LocalDate.now(zone)) clock
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(at) + " " + clock
}
