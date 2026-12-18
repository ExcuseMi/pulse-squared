package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A phone calendar on the Calendars page: [shared] says whether plugins may read it. */
data class PhoneCalendarRow(val id: String, val name: String, val account: String, val shared: Boolean, val work: Boolean = false)

/** An ICS link on the Calendars page: when it was last fetched and, when the last fetch failed, why ([error] is a code, [calendarErrorWords]). */
data class CalendarLinkRow(
    val id: String, val name: String, val fetchedAt: Long?, val error: String?, val work: Boolean = false,
    /** False after a restore of a normal backup (it leaves addresses out): the row offers Enter address. */
    val hasAddress: Boolean = true,
)

/**
 * A calendar a plugin published ([JsRuntimePlugin.pluginCalendars]): [plugin] its plugin's name, [events] how many,
 * [updatedAt] the last publish; [on] false while the plugin is off (listed, not used).
 */
data class PluginCalendarRow(val id: String, val name: String, val plugin: String, val events: Int, val updatedAt: Long, val on: Boolean = true)

/** What the Calendars page shows: whether the phone's calendars may be read, them, and the links. */
data class CalendarView(
    val permission: Boolean = false,
    val phone: List<PhoneCalendarRow> = emptyList(),
    val links: List<CalendarLinkRow> = emptyList(),
    /** A plugin gets reminders before events, but Android does not let the app set exact alarms: they may come late. */
    val exactAlarmsMissing: Boolean = false,
    /** The calendars plugins publish; their group shows only when there are any. */
    val plugins: List<PluginCalendarRow> = emptyList(),
)

/** The reason of a failed fetch ([IcsFetchError]'s codes) in the app's language. */
@Composable
internal fun calendarErrorWords(code: String): String = when {
    code.startsWith("http:") -> stringResource(R.string.jsruntime_cal_err_http, code.removePrefix("http:"))
    code == "too_large" -> stringResource(R.string.jsruntime_cal_err_large)
    code == "not_calendar" -> stringResource(R.string.jsruntime_cal_err_not_calendar)
    code == "offline" -> stringResource(R.string.jsruntime_cal_err_offline)
    code == "too_slow" -> stringResource(R.string.jsruntime_cal_err_too_slow)
    code == "address_missing" -> stringResource(R.string.jsruntime_cal_err_address_missing)
    code == "not_an_address" -> stringResource(R.string.jsruntime_cal_err_address)
    else -> stringResource(R.string.jsruntime_cal_err_failed)
}

/**
 * Calendars: which of the phone's calendars plugins may read (all off until switched on; Android's calendar permission
 * is asked when the first one goes on) and the ICS links the app fetches itself (every 3 hours and when it opens).
 */
@Composable
internal fun CalendarsPage(view: CalendarView, actions: PageActions, onBack: () -> Unit) {
    // One form open at a time: the new link's, or one link's in its own row.
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { actions.refreshCalendars(false) }
    LaunchedEffect(Unit) { actions.refreshCalendars(false) }
    // Back from the system setting: the row goes away when exact alarms are allowed now.
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) actions.refreshCalendars(false) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    PageScreen(stringResource(R.string.jsruntime_cal_title), onBack) {
        if (view.exactAlarmsMissing) PageGroup(null, rows = listOf {
            TapRow(stringResource(R.string.jsruntime_cal_exact), icon = Icons.Filled.Warning, onClick = actions::openExactAlarmSettings, modifier = Modifier.testTag("cal-exact"))
        })
        // The links first, with Add on top: what the person comes here for is in view without scrolling.
        PageGroup(stringResource(R.string.jsruntime_cal_links), note = stringResource(R.string.jsruntime_cal_links_note), rows = buildList {
            if (adding) add { LinkForm(null, "", hasAddress = false, onSave = { n, u -> actions.addCalendarLink(n, u) }, onDone = { adding = false }) }
            else add { TapRow(stringResource(R.string.jsruntime_cal_add_open), subtitle = stringResource(R.string.jsruntime_cal_add_open_sub), icon = Icons.Filled.Add, onClick = { adding = true; editing = null }, modifier = Modifier.testTag("cal-add-open")) }
            view.links.forEach { l ->
                add {
                    if (editing == l.id) LinkForm(l, l.name, l.hasAddress, onSave = { n, u -> actions.editCalendarLink(l.id, n, u) }, onDone = { editing = null })
                    else LinkRow(l, { actions.setCalendarWork("link:" + l.id, it) }, onEdit = { editing = l.id; adding = false }) { actions.removeCalendarLink(l.id) }
                }
            }
            if (view.links.isEmpty() && !adding) add { PageBlock { Text(stringResource(R.string.jsruntime_cal_links_none), style = MaterialTheme.typography.bodySmall) } }
            if (view.links.isNotEmpty()) add { TapRow(stringResource(R.string.jsruntime_cal_refresh), icon = Icons.Filled.Refresh, onClick = { actions.refreshCalendars(true) }, modifier = Modifier.testTag("cal-refresh")) }
        })

        PageGroup(stringResource(R.string.jsruntime_cal_phone), note = stringResource(R.string.jsruntime_cal_phone_note), rows = buildList {
            when {
                !view.permission -> add {
                    TapRow(stringResource(R.string.jsruntime_cal_phone_allow), subtitle = stringResource(R.string.jsruntime_cal_phone_allow_sub), icon = Icons.Filled.Add,
                        onClick = { ask.launch(Manifest.permission.READ_CALENDAR) }, modifier = Modifier.testTag("cal-allow"))
                }
                view.phone.isEmpty() -> add { PageBlock { Text(stringResource(R.string.jsruntime_cal_phone_none), style = MaterialTheme.typography.bodySmall) } }
                else -> view.phone.forEach { c ->
                    add {
                        TapRow(c.name, subtitle = c.account.takeIf { it.isNotBlank() && it != c.name }, onClick = { actions.setPhoneCalendar(c.id, !c.shared) }, modifier = Modifier.testTag("cal-phone:" + c.id),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PageSpace.row)) {
                                    WorkChip("phone:" + c.id, c.work) { actions.setCalendarWork("phone:" + c.id, it) }
                                    Switch(checked = c.shared, onCheckedChange = { actions.setPhoneCalendar(c.id, it) })
                                }
                            })
                    }
                }
            }
        })

        if (view.plugins.isNotEmpty()) PageGroup(stringResource(R.string.jsruntime_cal_plugins), note = stringResource(R.string.jsruntime_cal_plugins_note), rows = view.plugins.map { c ->
            { PluginCalendarItem(c) }
        })
    }
}

/** A plugin's calendar: its name, then whose it is and how many events, or Plugin off (greyed). */
@Composable
private fun PluginCalendarItem(c: PluginCalendarRow) {
    PageBlock(Modifier.testTag("cal-plugin:" + c.id), vertical = PageSpace.row) {
        Text(c.name, style = MaterialTheme.typography.bodyLarge, color = if (c.on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        val line = if (!c.on) stringResource(R.string.jsruntime_cal_plugin_off, c.plugin)
        else stringResource(R.string.jsruntime_cal_plugin_line, c.plugin, androidx.compose.ui.res.pluralStringResource(R.plurals.jsruntime_cal_plugin_events, c.events, c.events, whenWords(c.updatedAt)))
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** When something happened, as the pages say it: the day in words when it is today or yesterday, and the time in the phone's 12 or 24 hour clock. Pure. */
internal object WhenText {
    enum class Day { TODAY, YESTERDAY, OTHER }

    fun day(at: Long, now: Long, zone: ZoneId): Day {
        val d = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (d) { today -> Day.TODAY; today.minusDays(1) -> Day.YESTERDAY; else -> Day.OTHER }
    }

    /** "01:07" or "1:07 AM". */
    fun time(at: Long, zone: ZoneId, locale: Locale, is24h: Boolean): String =
        DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a", locale).format(Instant.ofEpochMilli(at).atZone(zone))

    /** The date in the locale's short form ("27/11/2026"). */
    fun date(at: Long, zone: ZoneId, locale: Locale): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(Instant.ofEpochMilli(at).atZone(zone))
}

/** [at] as "today 01:07", "yesterday 23:40" or "25/11/2026 01:07", in the phone's clock. */
@Composable
internal fun whenWords(at: Long, now: Long = System.currentTimeMillis()): String {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val zone = ZoneId.systemDefault()
    val time = WhenText.time(at, zone, locale, android.text.format.DateFormat.is24HourFormat(LocalContext.current))
    return when (WhenText.day(at, now, zone)) {
        WhenText.Day.TODAY -> stringResource(R.string.jsruntime_when_today, time)
        WhenText.Day.YESTERDAY -> stringResource(R.string.jsruntime_when_yesterday, time)
        WhenText.Day.OTHER -> WhenText.date(at, zone, locale) + " " + time
    }
}

/** "Work": the calendar is for work, so no reminder comes in the weekend or on holiday. */
@Composable
private fun WorkChip(id: String, work: Boolean, onChange: (Boolean) -> Unit) {
    // Selected: filled in the app's colour with a check mark, so it reads at a glance (a light fill alone did not).
    androidx.compose.material3.FilterChip(
        selected = work, onClick = { onChange(!work) }, label = { Text(stringResource(R.string.jsruntime_cal_work)) },
        leadingIcon = if (work) { { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(androidx.compose.material3.FilterChipDefaults.IconSize)) } } else null,
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = Modifier.testTag("cal-work:$id"),
    )
}

/** A link: tap it (or the pencil) to change its name or address; one without an address says so and offers Enter address. */
@Composable
private fun LinkRow(l: CalendarLinkRow, onWork: (Boolean) -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.testTag("cal-link:" + l.id)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(horizontal = PageSpace.inner, vertical = PageSpace.row),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PageSpace.row)) {
            Column(Modifier.weight(1f)) {
                Text(l.name, style = MaterialTheme.typography.bodyLarge)
                val at = l.fetchedAt?.let { whenWords(it) }
                when {
                    !l.hasAddress -> ProblemText(stringResource(R.string.jsruntime_cal_no_address))
                    l.error != null -> {
                        ProblemText(stringResource(R.string.jsruntime_cal_error, calendarErrorWords(l.error)))
                        if (at != null) Text(stringResource(R.string.jsruntime_cal_last_ok, at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    at != null -> Text(stringResource(R.string.jsruntime_cal_updated, at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> Text(stringResource(R.string.jsruntime_cal_not_yet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            WorkChip("link:" + l.id, l.work, onWork)
            if (l.hasAddress) IconButton(onClick = onEdit, modifier = Modifier.testTag("cal-edit:" + l.id)) { Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.jsruntime_cal_edit, l.name)) }
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.jsruntime_cal_remove, l.name)) }
        }
        if (!l.hasAddress) TapRow(stringResource(R.string.jsruntime_cal_enter_address), icon = Icons.Filled.Edit, onClick = onEdit, modifier = Modifier.testTag("cal-enter-address:" + l.id))
    }
}

/**
 * A link's name and address: a new one ([link] null), or [link] changed in place (same id: its reminders and Work mark
 * stay). An address already there is not shown (it may hold a token); left empty, it stays. [onSave] gives the reason
 * when refused; saved, the link is fetched at once and [onDone] closes the form.
 */
@Composable
private fun LinkForm(link: CalendarLinkRow?, initialName: String, hasAddress: Boolean, onSave: (String, String) -> String?, onDone: () -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val canSave = url.isNotBlank() || (link != null && hasAddress)
    PageBlock(Modifier.testTag(if (link == null) "cal-add-form" else "cal-edit-form:" + link.id)) {
        Text(stringResource(if (link == null) R.string.jsruntime_cal_add else R.string.jsruntime_cal_edit_title), style = MaterialTheme.typography.titleSmall)
        if (link == null || !hasAddress) Text(stringResource(R.string.jsruntime_cal_add_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.jsruntime_cal_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("cal-name"))
        OutlinedTextField(
            url, { url = it; error = null }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("cal-url"),
            label = { Text(stringResource(if (link != null && hasAddress) R.string.jsruntime_cal_url_keep else R.string.jsruntime_cal_url)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        error?.let { ProblemText(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { focus.clearFocus(); keyboard?.hide(); onDone() }, modifier = Modifier.testTag("cal-cancel")) { Text(stringResource(R.string.jsruntime_cancel)) }
            TextButton(enabled = canSave, modifier = Modifier.testTag("cal-add"), onClick = {
                error = onSave(name, url)
                // Saved: the keyboard goes and the form closes, so the link and its fetch show.
                if (error == null) { focus.clearFocus(); keyboard?.hide(); onDone() }
            }) { Text(stringResource(if (link == null) R.string.jsruntime_cal_add_button else R.string.jsruntime_save)) }
        }
    }
}
