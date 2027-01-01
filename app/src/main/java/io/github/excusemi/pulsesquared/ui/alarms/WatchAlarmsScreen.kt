package io.github.excusemi.pulsesquared.ui.alarms

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.catalog.CategoryLoadLine
import io.github.excusemi.pulsesquared.ui.catalog.SettingRow
import io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.TimeDialog
import org.avmedia.gshockapi.model.Alarm

/** What the Alarms page shows of the watch: the smart alarm (catalog settings) when the watch has it, the alarms. */
data class WatchAlarmsUi(
    val alarms: List<Alarm> = emptyList(),
    val save: SaveState = SaveState.Idle,
    val error: String? = null,
    /** The smart alarm's catalog category, or null when the watch has none. */
    val smart: CategoryUi? = null,
    /** The alarms are being read from the watch. */
    val loading: Boolean = false,
    val connected: Boolean = true,
    /** A wake-up alarm is on: it sets the smart alarm and a backup slot, which then show read-only. */
    val managed: Boolean = false,
    /** The alarm the wake-up alarms use as their backup (index), read-only while [managed]; null for none. */
    val backupSlot: Int? = null,
    /** A change of the alarms waits for the watch. */
    val waiting: Boolean = false,
) {
    /** Reading, not connected or failed until the watch gave its alarms. */
    val load: Load get() = Load.of(alarms.isNotEmpty(), loading, connected)

    /** The busier of the two savers: saving over failed over saved. */
    val shownSave: SaveState get() = listOfNotNull(save, smart?.saver?.save).let { all ->
        all.firstOrNull { it == SaveState.Saving } ?: all.firstOrNull { it is SaveState.Failed } ?: all.firstOrNull { it == SaveState.Saved } ?: SaveState.Idle
    }
}

class WatchAlarmsEvents(
    val onToggle: (Int, Boolean) -> Unit = { _, _ -> },
    val onTime: (Int, Int, Int) -> Unit = { _, _, _ -> },
    val onSmart: (String, Any) -> Unit = { _, _ -> },
    val onCopyToPhone: () -> Unit = {},
    val onRefresh: () -> Unit = {},
)

/**
 * The alarms stored on the watch with their state, for the end of the Alarms page: read when the page opens
 * (the view models are made then). [managed]: a wake-up alarm is on.
 */
@Composable
fun rememberWatchAlarms(managed: Boolean, alarms: AlarmViewModel = hiltViewModel(), smart: CategoryViewModel = hiltViewModel()): Pair<WatchAlarmsUi, WatchAlarmsEvents> {
    val context = LocalContext.current
    val list by alarms.alarms.collectAsState()
    val save by alarms.save.collectAsState()
    val error by alarms.saveError.collectAsState()
    val smartUi by smart.ui.collectAsState()
    // The opened watch's own model decides (never the connected watch's): a watch without a smart alarm has no section.
    val showSmart = smartAlarmShownFor(io.github.excusemi.pulsesquared.session.ScreenWatch.name())
    LaunchedEffect(showSmart) { if (showSmart) smart.open(SettingsCatalog.ALARMS.id) }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(smart.reread)
    io.github.excusemi.pulsesquared.ui.design.WhileShown(alarms.reads)
    val loading by alarms.loading.collectAsState()
    val backupSlot = remember(list, managed) {
        if (!managed) null else runCatching {
            io.github.excusemi.pulsesquared.smartalarm.SmartAlarmStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
                .load(io.github.excusemi.pulsesquared.session.ScreenWatch.key()).slot
        }.getOrNull()
    }
    val waiting by alarms.waiting.collectAsState()
    val ui = WatchAlarmsUi(list, save, error, smartUi.takeIf { showSmart }, loading, LocalWatchConnected.current, managed, backupSlot, waiting)
    return ui to WatchAlarmsEvents(alarms::toggleAlarm, alarms::onTimeChanged, { id, v -> smart.change(id, v) }, { alarms.sendAlarmsToPhone(backupSlot.takeIf { managed }) },
        onRefresh = { alarms.refresh(); if (showSmart) smart.refresh() })
}

/** The watch's own alarm slots counted: the wake-up's backup (when [backup]), the others that are on, the free ones. */
data class WatchSlotsCount(val backup: Boolean, val on: Int, val free: Int) {
    companion object {
        /** Null when the slots were never read. [backupSlot] counts only while a wake-up alarm is on ([managed]). Pure. */
        fun of(alarms: List<Alarm>, managed: Boolean, backupSlot: Int?): WatchSlotsCount? {
            if (alarms.isEmpty()) return null
            val b = backupSlot?.takeIf { managed && it in alarms.indices }
            val rest = alarms.filterIndexed { i, _ -> i != b }
            return WatchSlotsCount(b != null, rest.count { it.enabled }, rest.count { !it.enabled })
        }
    }
}

/** "1 used as a backup, 1 on, 2 free": the parts that are not zero. */
@Composable
fun watchSlotsLine(c: WatchSlotsCount): String = listOfNotNull(
    stringResource(R.string.alarms_slots_backup).takeIf { c.backup },
    stringResource(R.string.alarms_slots_on, c.on).takeIf { c.on > 0 },
    stringResource(R.string.alarms_slots_free, c.free).takeIf { c.free > 0 },
).joinToString(", ")

/** The watch's slots as last read (kept, no watch read) and the backup slot, for the Alarms page's row, read again with the page ([page]: its state); null when never read. */
@Composable
fun rememberWatchSlotsCount(managed: Boolean, page: Any? = null): WatchSlotsCount? {
    val context = LocalContext.current
    return remember(managed, page) {
        runCatching {
            val address = io.github.excusemi.pulsesquared.session.ScreenWatch.address {
                io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(context, "LastDeviceAddress", "").orEmpty()
            }
            val kept = io.github.excusemi.pulsesquared.watchkept.WatchKeptStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext))
                .load(address)?.alarms.orEmpty().map { Alarm(it.hour, it.minute, it.enabled, name = it.name) }
            val slot = if (!managed) null else io.github.excusemi.pulsesquared.smartalarm.SmartAlarmStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
                .load(io.github.excusemi.pulsesquared.session.ScreenWatch.key()).slot
            WatchSlotsCount.of(kept, managed, slot)
        }.getOrNull()
    }
}

/**
 * The Alarms page's last row: the alarms stored on the watch have their own page. One line counts them ("1 used as a
 * backup, 1 on, 2 free"); before they were read, it says what is there or that the wake-up alarms use them.
 */
@Composable
fun WatchAlarmsRow(managed: Boolean, slots: WatchSlotsCount? = null, onOpen: () -> Unit) {
    GroupCard(rows = listOf {
        SwListRow(stringResource(R.string.alarms_on_watch), Modifier.testTag(WATCH_ALARMS_TAG),
            subtitle = slots?.let { watchSlotsLine(it) }?.takeIf { it.isNotEmpty() }
                ?: stringResource(if (managed) R.string.alarms_on_watch_used else R.string.alarms_on_watch_sub),
            icon = Icons.Filled.Alarm, opens = true, onClick = onOpen)
    })
}

/** The alarms stored on the watch, a page of their own (from the Alarms page): read when it opens. */
@Composable
fun WatchAlarmsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val managed = remember { runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpStore(context).alarms().any { it.on } }.getOrDefault(false) }
    val (ui, events) = rememberWatchAlarms(managed)
    WatchAlarmsPageContent(ui, events, onBack)
}

@Composable
fun WatchAlarmsPageContent(ui: WatchAlarmsUi, events: WatchAlarmsEvents = WatchAlarmsEvents(), onBack: () -> Unit = {}) {
    val title = stringResource(R.string.alarms_on_watch)
    SwScreen(title, onBack = onBack, refreshing = ui.loading, onRefresh = events.onRefresh, readingLabel = stringResource(R.string.load_reading)) {
        WatchAlarmsSection(ui, events)
    }
}

/** The alarms stored on the watch: the smart alarm, the alarms, and the copy to the phone's clock. */
@Composable
fun WatchAlarmsSection(ui: WatchAlarmsUi, events: WatchAlarmsEvents = WatchAlarmsEvents()) {
    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.gap)) {
        // The save shows in the header's one indicator.
        // A watch that connects only now and then, away: the change reaches it at its next sync.
        val nextSync = io.github.excusemi.pulsesquared.ui.design.LocalShortLink.current && ui.waiting && !ui.connected
        io.github.excusemi.pulsesquared.ui.design.NextSyncWork(nextSync)
        io.github.excusemi.pulsesquared.ui.design.TrackSave(if (nextSync) io.github.excusemi.pulsesquared.ui.design.SaveState.Idle else ui.shownSave,
            stringResource(R.string.work_saving, stringResource(R.string.alarms_title)))
        io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ id -> id == WatchAlarms.QUEUE_ID || id.startsWith("timer_name_") || (id != TIMER_SETTING && SettingsCatalog.ALARMS.settings.any { it.id == id }) })
        if (ui.managed) InfoNote(stringResource(R.string.wakealarm_managed_note))
        val alarmsLine = @Composable {
            LoadLine(ui.load, notConnected = stringResource(R.string.alarms_connect), failed = stringResource(R.string.alarms_failed), onRetry = events.onRefresh)
        }
        // Until the watch gave anything: one line that says so, no rows that look like alarms.
        if (ui.load != Load.Ready && ui.smart?.load != Load.Ready) {
            alarmsLine()
            ui.error?.let { InfoNote(it, signal = true) }
            return@Column
        }
        ui.smart?.let { smart ->
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.row)) {
                SectionLabel(stringResource(R.string.alarms_smart), Modifier.padding(top = 4.dp))
                if (CategoryLoadLine(smart)) {
                    if (ui.managed) SetByWakeUpGroup(smartSettings(), smart)
                    else GroupCard(rows = smartSettings().map { s -> @Composable { SettingRow(s, smart, events.onSmart) } })
                }
            }
        }
        if (ui.load == Load.Ready) {
            GroupCard(title = stringResource(R.string.alarms_on_watch_list), rows = ui.alarms.mapIndexed { i, a -> { AlarmRow(i, a, events, setByWakeUp = ui.managed && i == ui.backupSlot) } })
        } else {
            // The smart alarm was read, the alarms were not: their line stands where they would be.
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.row)) {
                SectionLabel(stringResource(R.string.alarms_on_watch_list), Modifier.padding(top = 4.dp))
                alarmsLine()
            }
        }
        ui.error?.let { InfoNote(it, signal = true) }
        if (ui.load == Load.Ready) GroupCard(title = stringResource(R.string.alarms_phone), rows = listOf {
            SwListRow(stringResource(R.string.alarms_copy), subtitle = stringResource(R.string.alarms_copy_sub), icon = Icons.Filled.PhoneAndroid,
                onClick = events.onCopyToPhone)
        })
    }
}

/** The smart alarm's settings of the Alarms category (the timer has its own page, [TimerPage]). */
private fun smartSettings() = SettingsCatalog.ALARMS.sections.filter { it.id != SettingsCatalog.TIMER_SECTION }.flatMap { it.settings }

/**
 * The smart alarm while a wake-up alarm sets it: one line that says so with the values in short, a tap shows each
 * setting read-only (in place of a greyed row each that repeats who sets it).
 */
@Composable
private fun SetByWakeUpGroup(settings: List<io.github.excusemi.pulsesquared.catalog.CatalogSetting>, ui: CategoryUi) {
    var open by remember { mutableStateOf(false) }
    val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
    val values = settings.map { it to setByWakeUpValue(it, ui) }
    val head: @Composable () -> Unit = {
        SwListRow(stringResource(R.string.alarms_set_by_wakeup), Modifier.testTag(SET_BY_WAKEUP_TAG),
            subtitle = values.filter { it.second != null }.joinToString(", ") { (s, v) -> t.title(s) + " " + v },
            onClick = { open = !open },
            trailing = { Text(stringResource(if (open) R.string.alarms_set_by_wakeup_hide else R.string.alarms_set_by_wakeup_show),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) })
    }
    GroupCard(rows = listOf(head) + if (!open) emptyList() else values.map { (s, v) ->
        @Composable { io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(RowText(t.title(s))) { io.github.excusemi.pulsesquared.ui.design.RowValue(v) } }
    })
}

const val SET_BY_WAKEUP_TAG = "alarms-set-by-wakeup"

/** A smart alarm setting's value as the watch has it, for the read-only rows; null when not read. */
@Composable
private fun setByWakeUpValue(s: io.github.excusemi.pulsesquared.catalog.CatalogSetting, ui: CategoryUi): String? {
    val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
    val v = ui.saver.shown[s.id]
    return when (s.control) {
        io.github.excusemi.pulsesquared.catalog.Control.Switch -> (v as? Boolean)?.let { stringResource(if (it) R.string.on else R.string.off) }
        is io.github.excusemi.pulsesquared.catalog.Control.Choice -> v?.let { t.option(s, it) }
        io.github.excusemi.pulsesquared.catalog.Control.Time -> (v as? String)?.let { io.github.excusemi.pulsesquared.ui.catalog.parseTime(it) }
            ?.let { (h, m) -> io.github.excusemi.pulsesquared.i18n.ClockText.time(h, m, io.github.excusemi.pulsesquared.i18n.hour24()) }
        else -> v?.toString()
    }
}

/**
 * One alarm: the time large (a tap changes it), its name under it, on or off at the right. Saved at once. The backup
 * slot of an alarm that is on ([setByWakeUp]) is read-only.
 */
@Composable
private fun AlarmRow(index: Int, alarm: Alarm, events: WatchAlarmsEvents, setByWakeUp: Boolean = false) {
    var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().then(if (setByWakeUp) Modifier else Modifier.clickable { picking = true })
            .padding(horizontal = Space.inner, vertical = 10.dp).testTag("alarm:$index"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(formatTime(alarm.hour, alarm.minute, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)), style = SwType.medium,
                color = if (alarm.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(alarm.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.alarms_daily_n, index + 1), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            // Why its time differs from the wake-up alarm's and why it cannot be changed here: the wake-up's backup.
            if (setByWakeUp) Text(backupLine(alarm, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = alarm.enabled, onCheckedChange = { events.onToggle(index, it) }, enabled = !setByWakeUp)
    }
    if (picking) TimeDialog(alarm.hour, alarm.minute, { h, m -> picking = false; events.onTime(index, h, m) }, { picking = false })
}

/**
 * The backup slot's one line. On: it rings [WatchAlarmMapper.BACKUP] after the next wake-up, unless the app saw you up
 * already, so the wake-up's time is the slot's less that. Off: the app turns it on within the day before a wake-up.
 */
@Composable
private fun backupLine(alarm: Alarm, is24: Boolean): String {
    val gap = io.github.excusemi.pulsesquared.wakeup.WatchAlarmMapper.BACKUP.toMinutes().toInt()
    if (!alarm.enabled) return stringResource(R.string.alarms_backup_waiting)
    val wake = ((alarm.hour * 60 + alarm.minute - gap) % 1440 + 1440) % 1440
    return stringResource(R.string.alarms_backup_for, formatTime(wake / 60, wake % 60, is24), gap)
}

/** `07:30` in 24 hours, `7:30 AM` in 12. */
fun formatTime(hours: Int, minutes: Int, is24: Boolean): String = io.github.excusemi.pulsesquared.i18n.ClockText.time(hours, minutes, is24)
