package io.github.excusemi.pulsesquared.worldtime

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.watchkept.ClassicModel
import io.github.excusemi.pulsesquared.watchkept.readAt
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.StaleInk
import io.github.excusemi.pulsesquared.ui.design.StaleMark
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.theme.SwType
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.driver.WorldCity

/** What the world time page shows of one watch. */
data class WorldTimeUi(
    /** The world cities the app can set (0: read-only). */
    val slots: Int = 0,
    /** Setting the cities was checked on a watch of this model; false: the page says it is not checked yet. */
    val checked: Boolean = true,
    /** The names as last read, slot 1 first ("" empty); null when never read. */
    val names: List<String>? = null,
    val readAtMs: Long = 0L,
    /** Read from the watch now, not kept from an earlier read. */
    val fresh: Boolean = false,
    /** The picks that wait for the watch. */
    val waiting: List<WorldCity> = emptyList(),
    val connected: Boolean = false,
    /** The watch connects only now and then: a waiting pick reaches it at its next sync. */
    val shortLink: Boolean = true,
    val reading: Boolean = false,
    val save: SaveState = SaveState.Idle,
    val homeZone: String = ZoneId.systemDefault().id,
    val nowMs: Long = System.currentTimeMillis(),
    /** The watch's model name: which city table its world cities are placed with ([org.avmedia.gshockapi.driver.WorldCityWrite.table]). */
    val model: String = "",
) {
    /** One slot: the city it shows ([name] null: none) and its zone ([zone] null: not known), [waits] for a waiting pick. */
    data class Row(val slot: Int, val name: String?, val zone: String?, val waits: Boolean)

    fun rows(zones: WorldZones, locale: Locale): List<Row> = (1..slots).map { s ->
        waiting.firstOrNull { it.slot == s }?.let { Row(s, zones.city(it, locale), it.zone, true) }
            ?: names?.getOrNull(s - 1)?.takeIf { it.isNotBlank() }.let { n -> Row(s, n?.let(ClassicModel::cityName), n?.let(zones::zoneOfWatchName), false) }
    }

    /** The names shown were kept from an earlier read. */
    val stale: Boolean get() = names != null && !fresh

    /** The same page at [ms] in the phone's zone [zone]: the city times, the home offset and the "read at" note follow now. */
    fun at(ms: Long, zone: String = ZoneId.systemDefault().id): WorldTimeUi = copy(nowMs = ms, homeZone = zone)

    companion object {
        /** Milliseconds from [ms] to the start of the next minute (at least 1). */
        fun toNextMinute(ms: Long): Long = 60_000L - Math.floorMod(ms, 60_000L)
    }

    /** The cities the watch shows, a waiting pick in its slot ("Tokyo, London"); "" for none; null when never read and none waits. */
    fun citiesLine(zones: WorldZones, locale: Locale): String? {
        if (names == null && waiting.isEmpty()) return null
        return rows(zones, locale).mapNotNull { it.name }.joinToString(", ")
    }
}

/** The world cities kept from the last read of the opened watch, slot 1 first, and when they were read; null when never read. */
internal fun keptCities(context: Context): Pair<List<String>, Long>? {
    val address = io.github.excusemi.pulsesquared.session.ScreenWatch.address { io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(context, "LastDeviceAddress", "").orEmpty() }
    val k = runCatching {
        io.github.excusemi.pulsesquared.watchkept.WatchKeptStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext)).load(address)
    }.getOrNull()
    return (k?.citySlots ?: k?.cities)?.let { it to (k?.citiesAt ?: 0L) }
}

/** The picks that wait for the watch in the setting queue. */
internal fun waitingCities(context: Context): List<WorldCity> =
    runCatching { WorldTime.decode(context.appEntry().catalog().queue.of()[WorldTime.QUEUE_ID]?.value as? String) }.getOrNull().orEmpty()

/** The World time row's line on Watch settings for the watch [watchName]: its cities, "" none, null never read. */
fun worldTimeLine(context: Context, watchName: String, locale: Locale): String? {
    val kept = keptCities(context)
    return WorldTimeUi(slots = maxOf(WorldTime.slots(watchName), kept?.first?.size ?: 0), names = kept?.first, waiting = waitingCities(context))
        .citiesLine(WorldZones.shared, locale)
}

/** The world time page of the opened watch: reads its cities, sends a pick through the setting queue. */
@HiltViewModel
class WorldTimeViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: GShockRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(WorldTimeUi())
    val ui: StateFlow<WorldTimeUi> = _ui.asStateFlow()

    private val queue get() = context.appEntry().catalog().queue

    private fun kept() {
        val k = keptCities(context)
        _ui.update { it.copy(names = k?.first, readAtMs = k?.second ?: 0L) }
    }

    private fun waiting(): List<WorldCity> = waitingCities(context)

    /** Now and the phone's zone again: a kept page shows the time of now, not of when it was opened. */
    fun tick() = _ui.update { it.at(System.currentTimeMillis()) }

    fun open(name: String, connected: Boolean) {
        tick()
        _ui.update { it.copy(slots = WorldTime.slots(name), checked = WorldTime.checked(name), model = name, connected = connected, shortLink = io.github.excusemi.pulsesquared.watchkept.ShortLink.of(name), waiting = waiting()) }
        kept()
        if (connected && _ui.value.slots > 0) refresh()
        viewModelScope.launch { runCatching { queue.waiting.collect { _ui.update { u -> u.copy(waiting = waiting()) } } } }
    }

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)

    private var readJob: kotlinx.coroutines.Job? = null

    /**
     * Reads again; nothing new while a read runs (the page's open, its refresh, a read given up earlier): that read is
     * returned. On the watch's way back after its setup of the link, and only while the page shows (else once it does).
     */
    fun refresh(): kotlinx.coroutines.Job = readJob?.takeIf { it.isActive } ?: viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        _ui.update { it.copy(reading = true) }
        if (!reads.ready { refresh() }) { _ui.update { it.copy(reading = false) }; return@launch }
        val names = WorldTime.readBack(context, api)
        kept()
        _ui.update { it.copy(reading = false, fresh = names.isNotEmpty() || it.fresh).at(System.currentTimeMillis()) }
    }.also { readJob = it; it.start() }

    /** [choice] for [slot]: written now when the watch is there, else it waits for it. */
    fun pick(slot: Int, choice: ZoneChoice) = viewModelScope.launch {
        val now = _ui.value
        val pick = choice.pick(slot)
        val picks = WorldTime.merge(now.waiting, pick)
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "World time: city $slot picked: ${WorldTime.describe(listOf(pick)).substringAfter(' ')}")
        _ui.update { it.copy(save = SaveState.Saving, waiting = picks) }
        val was = now.names?.let { names -> WorldTime.encode(names.mapIndexedNotNull { i, n -> n.takeIf { it.isNotBlank() }?.let { WorldCity(i + 1, it, "") } }) }
        // Watch content of provider app:worldtime (world city n): only while it fills that slot (Watch tab > On the watch).
        val request = io.github.excusemi.pulsesquared.providers.core.ContentRequest(
            io.github.excusemi.pulsesquared.session.ScreenWatch.key(), io.github.excusemi.pulsesquared.providers.core.ContentSlot(io.github.excusemi.pulsesquared.providers.core.SlotKind.WORLD_CITY, slot),
            io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.WORLDTIME, "World time", choice.english, "picked on the World time page")
        val written = runCatching {
            io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.write(request) { queue.changeValue(WorldTime.QUEUE_ID, WorldTime.encode(picks), was) }
        }.getOrElse { io.github.excusemi.pulsesquared.providers.core.ContentResult.Failed(it.message ?: "") }
        val out = when (written) {
            io.github.excusemi.pulsesquared.providers.core.ContentResult.Written -> WriteOutcome.Done
            is io.github.excusemi.pulsesquared.providers.core.ContentResult.Waiting -> WriteOutcome.Waiting
            else -> WriteOutcome.Failed(written.detail.orEmpty())
        }
        kept()
        tick()
        _ui.update {
            it.copy(
                waiting = waiting(),
                fresh = it.fresh || out == WriteOutcome.Done,
                save = when (out) {
                    WriteOutcome.Done -> SaveState.Saved
                    WriteOutcome.Waiting -> SaveState.Idle
                    is WriteOutcome.Failed -> SaveState.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.forRow(out.reason))
                },
            )
        }
    }

    fun cancel() {
        runCatching { queue.cancel(WorldTime.QUEUE_ID) }
        _ui.update { it.copy(waiting = waiting()) }
    }
}

/** The world time page of the opened watch, over the Time tab ([onBack] closes it). */
@Composable
fun WorldTimeScreen(watchName: String, onBack: () -> Unit, vm: WorldTimeViewModel = hiltViewModel()) {
    val connected = LocalWatchConnected.current
    io.github.excusemi.pulsesquared.ui.design.WhileShown(vm.reads)
    LaunchedEffect(watchName, connected) { vm.open(watchName, connected) }
    // The times tick while the page is shown: once a minute, on the minute.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(WorldTimeUi.toNextMinute(System.currentTimeMillis()))
            vm.tick()
        }
    }
    val ui by vm.ui.collectAsState()
    WorldTimePage(ui, onBack = onBack, onPick = vm::pick, onCancel = vm::cancel, onRefresh = vm::refresh)
}

/**
 * The world cities of a watch: the home city (it follows the phone's time zone, set by the time sync), then one row per
 * world city with the time there; a tap opens the city list for that slot ([CityPicker]). Values kept from an earlier
 * read are in the stale ink; a pick that waits for the watch says so, and the header says it reaches the watch at its
 * next sync.
 */
@Composable
fun WorldTimePage(
    ui: WorldTimeUi,
    zones: WorldZones = WorldZones.shared,
    onBack: () -> Unit = {},
    onPick: (Int, ZoneChoice) -> Unit = { _, _ -> },
    onCancel: () -> Unit = {},
    onRefresh: () -> Unit = {},
    initialSlot: Int? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(initialSlot) }
    picking?.let { slot ->
        BackHandler { picking = null }
        CityPicker(slot, zones, ui.nowMs, onBack = { picking = null }) { c -> picking = null; onPick(slot, c) }
        return
    }
    BackHandler(onBack = onBack)
    val nextSync = ui.shortLink && ui.waiting.isNotEmpty() && !ui.connected
    io.github.excusemi.pulsesquared.ui.design.NextSyncWork(nextSync)
    SwScreen(stringResource(R.string.worldtime_title), onBack = onBack, refreshing = ui.reading, onRefresh = onRefresh.takeIf { ui.connected && ui.slots > 0 },
        save = ui.save, saveLabel = stringResource(R.string.work_saving, stringResource(R.string.worldtime_cities))) {
        io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ it == WorldTime.QUEUE_ID })
        val home = zones.choice(ui.homeZone, locale)
        HomeClock(ui, home)
        SectionLabel(stringResource(R.string.worldtime_cities))
        if (ui.slots == 0) {
            InfoNote(stringResource(R.string.worldtime_read_only))
            return@SwScreen
        }
        val rows = remember(ui, locale) { ui.rows(zones, locale) }
        val note = if (ui.names == null) stringResource(R.string.worldtime_not_read)
        else stringResource(R.string.classic_read_at, readAt(ui.readAtMs, ui.nowMs)) + " " + stringResource(R.string.worldtime_note)
        GroupCard(Modifier.testTag("worldtime-cities"), note = note, reading = ui.reading, rows = rows.map { r ->
            { SlotRow(r, ui, onClick = { picking = r.slot }) }
        })
        if (!ui.checked) InfoNote(stringResource(R.string.worldtime_not_checked), Modifier.testTag("worldtime-not-checked"))
        // A pick of a zone the watch's table does not have: its summer time does not change by itself.
        val table = remember(ui.model) { org.avmedia.gshockapi.driver.WorldCityWrite.table(ui.model) }
        ui.waiting.firstOrNull { org.avmedia.gshockapi.driver.WorldCityFrames.place(it, Instant.ofEpochMilli(ui.nowMs), table)?.table == null }?.let {
            InfoNote(stringResource(R.string.worldtime_custom, zones.city(it, locale)))
        }
        if (ui.waiting.isNotEmpty()) GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.worldtime_cancel), icon = Icons.Filled.Close, onClick = onCancel, modifier = Modifier.testTag("worldtime-cancel"))
        })
    }
}

/**
 * The home city as the page's big clock: the time there now, the hours in ink over the minutes in the accent, the date
 * beside them; under it the city large, its zone and offset small, and that it follows the phone's time zone.
 */
@Composable
private fun HomeClock(ui: WorldTimeUi, home: ZoneChoice) {
    val locale = LocalConfiguration.current.locales[0]
    val instant = Instant.ofEpochMilli(ui.nowMs)
    val now = instant.atZone(runCatching { ZoneId.of(ui.homeZone) }.getOrDefault(ZoneId.systemDefault()))
    val h24 = hour24()
    val hours = if (h24) "%02d".format(Locale.ROOT, now.hour) else "%02d".format(Locale.ROOT, (now.hour + 11) % 12 + 1)
    val offset = WorldZones.offsetText(ui.homeZone, instant)
    io.github.excusemi.pulsesquared.ui.design.SwCard(Modifier.testTag("worldtime-home"), padding = 20.dp) {
        SectionLabel(stringResource(R.string.worldtime_home))
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Top) {
            // Read as one time by a screen reader, not as two numbers.
            val spoken = ClockText.time(now.hour, now.minute, h24, locale)
            Column(Modifier.testTag("worldtime-clock").clearAndSetSemantics { contentDescription = spoken }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Each line as tall as its digits: the font's own room above and below would push the two apart.
                val digits = with(androidx.compose.ui.platform.LocalDensity.current) { (SwType.clock.fontSize * 0.78f).toDp() }
                val line = Modifier.height(digits).wrapContentHeight(Alignment.CenterVertically, unbounded = true)
                Text(hours, style = SwType.clock, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, modifier = line)
                Text("%02d".format(Locale.ROOT, now.minute), style = SwType.clock, color = MaterialTheme.colorScheme.primary, maxLines = 1, modifier = line)
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.padding(top = 2.dp)) {
                Text(now.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH)).let(io.github.excusemi.pulsesquared.i18n.DateText::noDots),
                    style = MaterialTheme.typography.titleLarge)
                if (!h24) Text(now.format(java.time.format.DateTimeFormatter.ofPattern("a", locale)), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(home.city, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp))
        Text(ui.homeZone.replace('_', ' ') + "  ·  " + offset, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.worldtime_home_follows, "${home.city} ($offset)"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One world city: "City 2", the city large with its zone and offset small, the time there big at the end; kept values in the stale ink with the small clock. */
@Composable
private fun SlotRow(r: WorldTimeUi.Row, ui: WorldTimeUi, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val stale = ui.stale && !r.waits
    val instant = Instant.ofEpochMilli(ui.nowMs)
    val time = r.zone?.let { z ->
        runCatching { instant.atZone(ZoneId.of(z)) }.getOrNull()?.let { ClockText.time(it.hour, it.minute, hour24(), locale) }
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.inner, vertical = 14.dp).testTag("worldtime-slot:${r.slot}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.worldtime_slot, r.slot), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StaleInk(stale) {
                Text(r.name ?: stringResource(R.string.worldtime_empty), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (r.name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
            if (r.zone != null && time != null) Text(r.zone.replace('_', ' ') + "  ·  " + WorldZones.offsetText(r.zone, instant), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.waits) Text(stringResource(R.string.worldtime_waits), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("worldtime-waits:${r.slot}"))
        }
        if (time != null) {
            Spacer(Modifier.width(12.dp))
            if (stale) { StaleMark(); Spacer(Modifier.width(6.dp)) }
            StaleInk(stale) { Text(time, style = SwType.time, color = MaterialTheme.colorScheme.onSurface, maxLines = 1) }
        }
    }
}

/** The city list for [slot]: a search field over the phone's time zones, each with its city in the reader's language and its offset. */
@Composable
fun CityPicker(slot: Int, zones: WorldZones, nowMs: Long, initialQuery: String = "", onBack: () -> Unit, onPick: (ZoneChoice) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val all = remember(locale) { zones.all(locale) }
    val now = remember(nowMs / 60_000) { Instant.ofEpochMilli(nowMs) }
    val shown = remember(all, query, now) { zones.search(all, query, now) }
    SwScreen(stringResource(R.string.worldtime_slot, slot), onBack = onBack, scroll = false) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("worldtime-search"), singleLine = true,
            placeholder = { Text(stringResource(R.string.worldtime_search)) }, leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.settings2_clear)) } }) else null)
        if (shown.isEmpty()) { EmptyLine(stringResource(R.string.worldtime_none_found)); return@SwScreen }
        LazyColumn(Modifier.fillMaxSize().testTag("worldtime-list"), verticalArrangement = Arrangement.Top) {
            items(shown, key = { it.key }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 4.dp, vertical = 10.dp)
                    .testTag(if (c.alias) "worldtime-city:${c.cityNumber}" else "worldtime-zone:${c.zone}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.city, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.zone.replace('_', ' '), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    Text(WorldZones.offsetText(c.zone, now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
