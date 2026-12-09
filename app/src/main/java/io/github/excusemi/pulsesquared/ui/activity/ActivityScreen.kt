package io.github.excusemi.pulsesquared.ui.activity

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Subject
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.LogLine
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.ui.layerText
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.recent.RecentRow
import io.github.excusemi.pulsesquared.ui.recent.RecentText
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Opens the Activity page with a filter (a page's "Last:" line); the tabs provide it. */
val LocalOpenActivity = staticCompositionLocalOf<(ActivityFilter) -> Unit> { {} }

const val ACTIVITY_TAG = "activity"
const val LAST_LINE_TAG = "last-line"
const val ACTIVITY_LOG_TAG = "activity-log"
fun activityChipTag(kind: ActivityKind?) = "activity-chip:" + (kind?.key ?: "all")
const val ACTIVITY_ITEM_CHIP_TAG = "activity-chip:item"

/**
 * A page's one line about what last happened ("Last: Sent to the watch, 14:50"; [what] null: nothing yet). A tap opens
 * Activity with [filter], the list of everything this item did.
 */
@Composable
fun LastLine(what: String?, filter: ActivityFilter, modifier: Modifier = Modifier) {
    val open = LocalOpenActivity.current
    GroupCard(modifier.padding(top = 8.dp), rows = listOf {
        SwListRow(if (what == null) stringResource(R.string.act_last_none) else stringResource(R.string.act_last, what), Modifier.testTag(LAST_LINE_TAG),
            icon = Icons.Filled.History, onClick = { open(filter) })
    })
}

/** Times as the lists show them. Pure. */
object ActivityText {
    /** "14:05" today, "8 Dec, 14:05" this year, "23 Nov 2025, 14:05" before. */
    fun time(at: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault(), hour24: Boolean = true): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val hm = io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, hour24, locale)
        if (t.toLocalDate() == today) return hm
        val date = io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale,
            if (t.year == today.year) io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH else io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH_YEAR)
        return t.format(date) + ", " + hm
    }
}

/** "14:05", "8 Dec, 14:05" or "23 Nov 2025, 14:05" in the app's language and clock. */
@Composable
fun activityTime(at: Long): String =
    ActivityText.time(at, locale = LocalConfiguration.current.locales[0], hour24 = io.github.excusemi.pulsesquared.i18n.hour24())

/** A routine's run in words: "ran", or why it did not, or which step failed. */
@Composable
fun runWords(run: BindingRun): String = when (run.end) {
    RunEnd.RAN -> run.steps.firstOrNull { it.ok == false }?.let { stringResource(R.string.act_run_failed, it.name) } ?: doneWords(run)
    RunEnd.WHEN -> stringResource(R.string.act_run_skipped)
    RunEnd.REFUSED -> stringResource(R.string.act_run_refused)
    RunEnd.TOO_DEEP -> stringResource(R.string.act_run_deep)
    RunEnd.RATE -> stringResource(R.string.act_run_rate)
    RunEnd.PAUSED -> stringResource(R.string.rt_paused_night)
}

/**
 * What a run did, as results: "Buzzed the watch", "Buzzed the watch, Sent a message"; a step of a plugin or a
 * connection by its name ("Done: Turn on a scene"); "Done" for a run without steps.
 */
@Composable
fun doneWords(run: BindingRun): String {
    fun key(id: String) = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(id)
    val words = run.steps.filter { it.ok != false }.map { s ->
        when (s.action) {
            key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.BUZZ) -> stringResource(R.string.act_did_buzz)
            key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.RING) -> stringResource(R.string.act_did_ring)
            key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.MESSAGE) -> stringResource(R.string.act_did_message)
            key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SETTING) -> stringResource(R.string.act_did_setting)
            key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.PHONE) -> stringResource(R.string.act_did_phone)
            key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND) -> stringResource(R.string.act_did_send)
            else -> stringResource(R.string.act_did_step, s.name)
        }
    }.distinct()
    return if (words.isEmpty()) stringResource(R.string.act_run_done) else words.joinToString(", ")
}

/** The source outcomes and routine runs of [watch], read off the main thread; the events come from [Events]. */
object ActivitySources {
    fun deliveries(c: Context, watch: String): List<ActivityEntry.Delivery> = runCatching {
        val store = SourceStore(AppStores.watchStore(c))
        ProviderRegistry.app.refresh().flatMap { p -> p.sources.map { s -> s.key(p.id) to s.name } }.distinctBy { it.first }
            .flatMap { (key, name) -> store.state(key, watch).outcomes.map { ActivityEntry.Delivery(key, name, it) } }
    }.getOrDefault(emptyList())

    fun runs(c: Context, watch: String): List<ActivityEntry.Ran> = runCatching {
        val store = LiveBindings.store(c)
        val all = store.all().associateBy { it.id }
        store.runs().mapNotNull { (key, run) ->
            when {
                key.startsWith(Binding.BUTTON + "@") -> if (key == "${Binding.BUTTON}@$watch") ActivityEntry.Ran(Binding.BUTTON, c.getString(R.string.button_title), run) else null
                // A phone-only routine is no watch's: its runs show on every watch.
                run.watch.isNotBlank() && run.watch != watch && all[key]?.let { b ->
                    io.github.excusemi.pulsesquared.providers.core.BindingRules.phoneOnly(b) { ProviderRegistry.app.action(it)?.spec }
                } != true -> null
                else -> ActivityEntry.Ran(key, all[key]?.let { BindingWords.of(c.resources, it.trigger) } ?: key, run)
            }
        }
    }.getOrDefault(emptyList())
}

/** Activity: everything that happened on the watch shown, newest first, with filter chips; [initial] from a "Last:" line. */
@Composable
fun ActivityScreen(initial: ActivityFilter, onBack: () -> Unit, onOpenAppLog: () -> Unit) {
    val context = LocalContext.current
    val watch = remember { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }
    val events by Events.events.collectAsState()
    val more by produceState(emptyList<ActivityEntry.Delivery>() to emptyList<ActivityEntry.Ran>(), watch) {
        while (true) {
            value = withContext(Dispatchers.IO) { ActivitySources.deliveries(context, watch) to ActivitySources.runs(context, watch) }
            delay(30_000)
        }
    }
    val entries = remember(events, more) { ActivityFeed.build(RecentText.rows(events, watch, limit = 300), more.first, more.second) }
    ActivityContent(entries, onBack, initial, log = { ActivityLog(onOpenAppLog) })
}

/** The filter chips of this build: the Technical log one only where the build has the support tools. */
fun activityKinds(): List<ActivityKind> =
    ActivityKind.entries.filter { it != ActivityKind.APP_LOG || io.github.excusemi.pulsesquared.flavor.Flavor.support.technicalLog }

/** The list and its [kinds] of chips; [log] shows the App log (its chip). */
@Composable
fun ActivityContent(
    entries: List<ActivityEntry>,
    onBack: () -> Unit = {},
    initial: ActivityFilter = ActivityFilter(),
    log: @Composable () -> Unit = {},
    kinds: List<ActivityKind> = activityKinds(),
) {
    var filter by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<ActivityFilter, List<String?>>(
        save = { listOf(it.kind?.key, it.item) },
        restore = { ActivityFilter(ActivityKind.of(it[0]), it[1]) },
    )) { mutableStateOf(initial) }
    SwScreen(stringResource(R.string.act_title), onBack = onBack, modifier = Modifier.testTag(ACTIVITY_TAG)) {
        // Every filter in view, on two lines where they need it: a row that scrolled sideways cut its last chip at the edge.
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Opened from a page's "Last:" line: that item first, chosen.
            val itemName = filter.item?.let { item -> entries.firstOrNull { it.item == item }?.itemName }
            if (filter.item != null) Box(Modifier.testTag(ACTIVITY_ITEM_CHIP_TAG)) { SwChip(itemName ?: stringResource(R.string.act_this_one), true) { filter = ActivityFilter(filter.kind) } }
            Box(Modifier.testTag(activityChipTag(null))) { SwChip(stringResource(R.string.recent_all), filter.kind == null && filter.item == null) { filter = ActivityFilter() } }
            kinds.forEach { k ->
                Box(Modifier.testTag(activityChipTag(k))) { SwChip(kindName(k), filter.item == null && filter.kind == k) { filter = ActivityFilter(k) } }
            }
        }
        if (filter.kind == ActivityKind.APP_LOG && filter.item == null && ActivityKind.APP_LOG in kinds) { log(); return@SwScreen }
        val shown = entries.filter(filter::keeps)
        if (shown.isEmpty()) SwCard { EmptyLine(stringResource(R.string.recent_empty)) }
        else GroupCard(rows = shown.take(KEEP).map { e -> @Composable { EntryRow(e) } })
    }
}

/** Rows the list shows at most. */
private const val KEEP = 200

@Composable
fun kindName(k: ActivityKind): String = stringResource(when (k) {
    ActivityKind.WATCH -> R.string.recent_family_watch
    ActivityKind.NOTIFICATIONS -> R.string.rt_notifications
    ActivityKind.ROUTINES -> R.string.rt_tab
    // Its lines are raw and in English, in any language of the app: the chip says so.
    ActivityKind.APP_LOG -> R.string.act_log_chip
})

@Composable
private fun EntryRow(e: ActivityEntry) = when (e) {
    is ActivityEntry.Happened -> RecentRow(e.event)
    is ActivityEntry.Delivery -> ActivityRow(Icons.Filled.Notifications, stringResource(R.string.act_line, e.name, stringResource(layerText(e.outcome.layer))), activityTime(e.at))
    // What came of it first ("Buzzed the watch"), the routine under it.
    is ActivityEntry.Ran -> ActivityRow(Icons.Filled.Bolt, runWords(e.run), activityTime(e.at), e.name)
}

/** One row of what happened: an icon, the words, a quiet line under them, the time. As [RecentRow]. */
@Composable
fun ActivityRow(icon: ImageVector, text: String, time: String, sub: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(time, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** The App log under its chip: the newest lines, and the full log (filters, share, clear) one tap away. */
@Composable
fun ActivityLog(onOpenAppLog: () -> Unit) {
    val lines by produceState<List<LogLine>?>(null) {
        value = withContext(Dispatchers.Default) {
            io.github.excusemi.pulsesquared.ui.settings.AppLogModel().apply { load() }.page(null, showRaw = false, limit = LOG_LINES).map { it.line }
        }
    }
    ActivityLogContent(lines, onOpenAppLog)
}

private const val LOG_LINES = 100

@Composable
fun ActivityLogContent(lines: List<LogLine>?, onOpenAppLog: () -> Unit) {
    GroupCard(Modifier.testTag(ACTIVITY_LOG_TAG), rows = listOf {
        SwListRow(stringResource(R.string.settings2_app_log), subtitle = stringResource(R.string.act_log_sub), icon = Icons.Filled.Subject, onClick = onOpenAppLog)
    })
    when {
        lines == null -> io.github.excusemi.pulsesquared.ui.design.StoredLoadLine(true)
        lines.isEmpty() -> InfoNote(stringResource(R.string.settings2_nothing_logged))
        else -> GroupCard(rows = lines.map { l ->
            @Composable {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 6.dp)) {
                    Text(listOfNotNull(l.time.takeIf { it.isNotEmpty() }, l.source?.label).joinToString("  "), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(l.text, style = MaterialTheme.typography.bodySmall)
                }
            }
        })
    }
}
