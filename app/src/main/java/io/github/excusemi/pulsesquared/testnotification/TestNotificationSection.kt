package io.github.excusemi.pulsesquared.testnotification

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationDelivery
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender

/** What the section shows: the form, whether a watch is connected (and shows notifications), and the last send. */
data class TestNotificationUi(
    val form: TestNotificationForm = TestNotificationForm(),
    val connected: Boolean = false,
    /** Null until known (the watch connected). */
    val supported: Boolean? = null,
    val sending: Boolean = false,
    val result: TestResult? = null,
    /** The alert patterns (app-wide) to pick the test's from. */
    val patterns: List<io.github.excusemi.pulsesquared.notifications.BuzzPattern> = io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS,
)

@HiltViewModel
class TestNotificationViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: GShockRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(TestNotificationUi(TestNotificationForm(
        app = context.getString(R.string.app_name),
        title = context.getString(R.string.testnotif_default_title),
        text = context.getString(R.string.testnotif_default_text),
    )))
    val ui: StateFlow<TestNotificationUi> = _ui

    /** The connection is no flow here: read again now and then while the section shows. */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val connected = SmartAlarmRunner.live != null
            val supported = if (connected) runCatching { repository.supportsAppNotifications() }.getOrNull() else null
            val patterns = io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(context).all()
            _ui.value = _ui.value.copy(connected = connected, supported = supported, patterns = patterns)
        }
    }

    fun change(f: TestNotificationForm) { _ui.value = _ui.value.copy(form = f) }

    fun send() {
        // The time is the moment of sending, as for a phone notification.
        val f = _ui.value.form.toSend(context)
        if (_ui.value.sending || f.problem != null) return
        _ui.value = _ui.value.copy(sending = true, result = null)
        viewModelScope.launch(Dispatchers.IO) {
            val result = when {
                SmartAlarmRunner.live == null -> TestResult.NotConnected
                !runCatching { repository.supportsAppNotifications() }.getOrDefault(false) -> TestResult.NotSupported
                else -> {
                    // Queued like a phone notification, so it takes its turn with the real ones; a throw is no crash.
                    supervisorScope {
                        val sent = PhoneNotificationDelivery.queueNow(this) {
                            // The chosen pattern through the one player; a watch without vibration beeps it (WatchNotifications).
                            repository.sendAppNotificationAndWait(f.build(), io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(context).get(f.pattern),
                                // A test plays as chosen, also during Do Not Disturb.
                                io.github.excusemi.pulsesquared.notifications.DndWay.ALWAYS)
                        }
                        TestResult.of(runCatching { sent.await() }.getOrNull())
                    }
                }
            }
            AppLog.log(LogSource.App, TestNotificationForm.logLine(f.type, result, f.pattern))
            _ui.value = _ui.value.copy(sending = false, result = result)
        }
    }
}

/** Watch > Send a test notification: its own page with the form. */
@Composable
fun TestNotificationScreen(onBack: () -> Unit) {
    io.github.excusemi.pulsesquared.ui.design.SwScreen(stringResource(R.string.testnotif_page), onBack = onBack) { TestNotificationSection() }
}

/** A notification of a kind, with a title, a text and an alert pattern, sent to the watch for testing. */
@Composable
fun TestNotificationSection(viewModel: TestNotificationViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) {
        while (isActive) { viewModel.refresh(); delay(3_000) }
    }
    val ui by viewModel.ui.collectAsState()
    TestNotificationContent(ui, viewModel::change, viewModel::send)
}

private val TYPES = listOf(
    NotificationType.GENERIC to R.string.testnotif_type_generic,
    NotificationType.PHONE_CALL_URGENT to R.string.testnotif_type_call_urgent,
    NotificationType.PHONE_CALL to R.string.testnotif_type_call,
    NotificationType.EMAIL to R.string.testnotif_type_email,
    NotificationType.MESSAGE to R.string.testnotif_type_message,
    NotificationType.CALENDAR to R.string.testnotif_type_calendar,
    NotificationType.EMAIL_SMS to R.string.testnotif_type_email_sms,
)

/** The form as it goes out: the type in words and the time filled in. */
internal fun TestNotificationForm.toSend(context: Context): TestNotificationForm =
    copy(timestamp = TestNotificationForm.now(), typeName = TYPES.firstOrNull { it.first == type }?.let { context.getString(it.second) }.orEmpty())

@Composable
fun TestNotificationContent(ui: TestNotificationUi, onChange: (TestNotificationForm) -> Unit = {}, onSend: () -> Unit = {}) {
    val f = ui.form
    val labels = TYPES.map { stringResource(it.second) }
    val rows = listOf<@Composable () -> Unit>(
        {
            androidx.compose.foundation.layout.Box(Modifier.searchTarget("testnotif/type")) {
                SettingChoiceRow(RowText(stringResource(R.string.testnotif_type)), labels,
                    TYPES.indexOfFirst { it.first == f.type }.coerceAtLeast(0)) { onChange(f.copy(type = TYPES[it].first)) }
            }
        },
        { Field(stringResource(R.string.testnotif_field_title), f.title, TestNotificationForm.NAME_MAX) { onChange(f.copy(title = it)) } },
        { Field(stringResource(R.string.testnotif_text), f.text, null, single = false) { onChange(f.copy(text = it)) } },
        {
            io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow(stringResource(R.string.bz_pattern), ui.patterns, f.pattern,
                Modifier.testTag(TEST_PATTERN_TAG).searchTarget("testnotif/pattern")) { onChange(f.copy(pattern = it ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL)) }
        },
        { SendRow(ui, onSend) },
    )
    GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.testnotif_title), note = stringResource(R.string.testnotif_note), rows = rows)
}

/** A text field; over [max] bytes (the watch's limit, null: the watch shortens it) it says it is too long. */
@Composable
private fun Field(label: String, value: String, max: Int?, single: Boolean = true, onChange: (String) -> Unit) {
    val over = max != null && TestNotificationForm.bytes(value) > max
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = single, maxLines = if (single) 1 else 4,
        isError = over,
        // The field's error state is the mark; the words stay in ink.
        supportingText = if (over) ({ Text(stringResource(R.string.testnotif_too_long), color = MaterialTheme.colorScheme.onSurfaceVariant) }) else null,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun SendRow(ui: TestNotificationUi, onSend: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        SwButton(stringResource(if (ui.sending) R.string.testnotif_sending else R.string.testnotif_send), onSend, Modifier.fillMaxWidth(),
            kind = ButtonKind.FILLED, enabled = ui.connected && ui.supported != false && !ui.sending && ui.form.problem == null)
        val line = when {
            ui.result != null -> resultText(ui.result)
            !ui.connected -> stringResource(R.string.testnotif_not_connected)
            ui.supported == false -> stringResource(R.string.testnotif_not_supported)
            else -> null
        }
        if (line != null) {
            Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                color = if (ui.result == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        }
        // The watch took it: its silent mode (which the app cannot see) is the usual reason nothing was heard or lit.
        if (ui.result == TestResult.Sent) {
            Text(stringResource(R.string.silent_mode_test), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp).testTag(TEST_SILENT_TAG))
        }
    }
}

@Composable
private fun resultText(r: TestResult): String = when (r) {
    TestResult.Sent -> stringResource(R.string.testnotif_sent)
    TestResult.NotConnected -> stringResource(R.string.testnotif_not_connected)
    TestResult.NotSupported -> stringResource(R.string.testnotif_not_supported)
    is TestResult.NotDelivered -> stringResource(R.string.testnotif_not_reached, stringResource(when (r.outcome) {
        NotificationSender.Outcome.HELD_TOO_LONG -> R.string.testnotif_why_held
        NotificationSender.Outcome.WRITE_FAILED -> R.string.testnotif_why_write
        NotificationSender.Outcome.EMPTY -> R.string.testnotif_why_empty
        NotificationSender.Outcome.SENT, null -> R.string.testnotif_why_error
    }))
}

const val TEST_SILENT_TAG = "testnotif-silent"

/** The test notification's Alert pattern row. */
const val TEST_PATTERN_TAG = "testnotif-pattern"
