package io.github.excusemi.pulsesquared.ui.recent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import java.util.Locale
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventFamily
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentKind
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwScreen

/** Pure text of the Recent rows: every row is an event rendered by [EventText]. */
object RecentText {
    /** Rows the full list shows. */
    const val KEEP = 100


    /** The events of [watch] ("" = all) that show a row (requests and results without words do not), newest first. */
    fun rows(events: List<Event>, watch: String = "", limit: Int = KEEP): List<Event> =
        events.asSequence().filter { e -> (watch.isEmpty() || e.watch == null || e.watch == watch) && EventText.line(e) != null }.take(limit).toList()

    /** The connection (Home Assistant, Tasker, TRMNL, Health Connect: a plugin not of the user's) that did [e], its id; null for anything else. */
    fun connectionOf(e: Event): String? = e.actor.takeIf {
        it.type == io.github.excusemi.pulsesquared.events.ActorType.PLUGIN && it.pluginKind != io.github.excusemi.pulsesquared.events.PluginKind.USER
    }?.id

    /** "14:05" today, "8 Dec, 14:05" this year, "23 Nov 2025, 14:05" before, in [locale]; the app itself as source is not repeated. */
    fun meta(e: Event, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault(), hour24: Boolean = true, sourceName: (String) -> String = { it }): String {
        val time = io.github.excusemi.pulsesquared.ui.activity.ActivityText.time(e.createdAt, today, zone, locale, hour24)
        return EventText.source(e)?.let { "$time  ${sourceName(it)}" } ?: time
    }
}

/** The app's own source names ("Watch", "Health", "Workouts", "You") in the app's language; a plugin's name stays as it is. */
@Composable
private fun sourceNames(): (String) -> String {
    val names = mapOf("Watch" to stringResource(R.string.recent_family_watch), "Health" to stringResource(R.string.recent_source_health),
        "Workouts" to stringResource(R.string.today_workouts), "You" to stringResource(R.string.recent_source_you),
        "Clock" to stringResource(R.string.recent_source_clock))
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    // A routine the app made is named in the reader's language (its stored name may be another's).
    return { names[it] ?: io.github.excusemi.pulsesquared.routines.RoutineNames.shown(it, res) }
}

@Composable
private fun kindLook(kind: RecentKind): Pair<ImageVector, Color> = when (kind) {
    RecentKind.CONNECTED -> Icons.Filled.BluetoothConnected to MaterialTheme.colorScheme.onSurface
    RecentKind.DISCONNECTED -> Icons.Filled.BluetoothDisabled to MaterialTheme.colorScheme.onSurfaceVariant
    RecentKind.HEALTH -> Icons.Filled.Favorite to Sw.colors.heart
    RecentKind.WORKOUT -> Icons.Filled.DirectionsRun to Sw.colors.steps
    RecentKind.NOTIFICATION -> Icons.Filled.Notifications to MaterialTheme.colorScheme.onSurface
    RecentKind.COMMAND -> Icons.Filled.Send to Sw.colors.tide
    RecentKind.PLUGIN -> Icons.Filled.Extension to Sw.colors.signal
    RecentKind.PROBLEM -> Icons.Filled.Warning to Sw.colors.signal
}

/** A family's name on its filter chip and for screen readers. */
@Composable
private fun familyName(f: EventFamily): String = stringResource(when (f) {
    EventFamily.WATCH -> R.string.recent_family_watch
    EventFamily.PHONE -> R.string.recent_family_phone
    EventFamily.APP -> R.string.recent_family_app
})

/** The family mark next to a row's time: the watch did it, the phone did, or the app or a plugin asked. */
private fun familyIcon(f: EventFamily): ImageVector = when (f) {
    EventFamily.WATCH -> Icons.Filled.Watch
    EventFamily.PHONE -> Icons.Filled.PhoneAndroid
    EventFamily.APP -> Icons.Filled.Apps
}

/** The kind icon of a row, for tests: "connection" or the kind's name. */
fun recentIconTag(kind: String) = "recent-icon:$kind"

/** One event: kind icon, the text on at most two lines (a read lists its values), the asker's reason, family mark, time and source. */
@Composable
fun RecentRow(e: Event) {
    val kind = EventText.look(e)
    val words = recentWords()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val connection = RecentText.connectionOf(e)
    val (icon, tint) = if (connection != null && kind == RecentKind.PLUGIN) (io.github.excusemi.pulsesquared.plugins.PluginNames.vectorIcon(connection) ?: io.github.excusemi.pulsesquared.plugins.ui.connectionIcon(connection)) to MaterialTheme.colorScheme.onSurface else kindLook(kind)
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
            // Said by the row's own text; an English word here was read out on a Dutch phone.
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp)
                .testTag(recentIconTag(if (connection != null && kind == RecentKind.PLUGIN) "connection" else kind.name.lowercase())))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(EventText.line(e, words).orEmpty(), style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            // The person's own request says so in the source ("by you"), not as a reason "user"; a rule's change by its source ("Automatically").
            // A routine's reason is its log line: the routine is named in the source, what it set in the text.
            e.reason?.takeIf { it != io.github.excusemi.pulsesquared.events.UserRequests.REASON && it != io.github.excusemi.pulsesquared.conditions.WhenRunner.REASON &&
                it != io.github.excusemi.pulsesquared.ui.settings.WatchClock.REASON &&
                e.actor.id != io.github.excusemi.pulsesquared.events.Actor.ROUTINE }?.let { Text(it, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(familyIcon(e.family), contentDescription = familyName(e.family), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text(RecentText.meta(e, locale = locale, hour24 = io.github.excusemi.pulsesquared.i18n.hour24(), sourceName = sourceNames()), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/** What the Recent list shows: one family (WATCH, PHONE, APP) or all, and one plugin (its actor id) or all. */
data class RecentFilter(val family: EventFamily? = null, val plugin: String? = null) {
    fun keeps(e: Event): Boolean =
        (family == null || e.family == family) && (plugin == null || (e.actor.type == io.github.excusemi.pulsesquared.events.ActorType.PLUGIN && e.actor.id == plugin))

    companion object {
        /** The plugins that have events in [events], id to name, in first-seen order. */
        fun plugins(events: List<Event>): List<Pair<String, String>> =
            events.filter { it.actor.type == io.github.excusemi.pulsesquared.events.ActorType.PLUGIN }.map { it.actor.id to it.actor.name }.distinctBy { it.first }
    }
}
