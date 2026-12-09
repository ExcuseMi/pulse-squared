package io.github.excusemi.pulsesquared.providers.ui

import io.github.excusemi.pulsesquared.search.searchTarget
import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersRunner
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersUi
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ROW_TAG
import io.github.excusemi.pulsesquared.providers.builtin.calendar.setupLine
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watch.AppStores
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A source of a provider other than the phone and the calendars: a built-in's (shown by its name only) or a plugin's
 * ([plugin]: shown as one). [off]: its plugin is off or failed, the row stays greyed with "Plugin off".
 */
data class OtherSource(val key: String, val name: String, val provider: String, val on: Boolean, val last: Outcome?, val off: Boolean = false, val providerId: String = "", val plugin: Boolean = false)

/** The Sources page: the phone, the calendars (one row each), then the other providers. */
data class SourcesUi(
    val calendars: CalendarRemindersUi = CalendarRemindersUi(),
    val others: List<OtherSource> = emptyList(),
    /** Email's accounts (id to name), each a row to its page in the Email group. */
    val emailAccounts: List<Pair<String, String>> = emptyList(),
    /** Phone apps: how many apps send to this watch; null: off. */
    val phoneApps: Int? = null,
) {
    /** Only the phone sends: the page says what else can. */
    val onlyPhone get() = calendars.shared.isEmpty() && others.isEmpty()
}

@HiltViewModel
class SourcesViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(SourcesUi())
    val ui: StateFlow<SourcesUi> = _ui

    fun refresh() {
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) {
                runCatching {
                    val watch = SmartAlarmRunner.watchKey(context)
                    val store = SourceStore(AppStores.watchStore(context))
                    val others = ProviderRegistry.app.refresh().filter { it.id != ProviderId.PHONE && it.id != ProviderId.CALENDAR }.flatMap { p ->
                        p.sources.map { s ->
                            val key = s.key(p.id)
                            OtherSource(key, s.name, p.name, store.isOn(key, watch, s), store.state(key, watch).outcomes.lastOrNull(),
                                p.state != ProviderState.ON && !p.id.builtIn, p.id.value, plugin = !p.id.builtIn)
                        }
                    }
                    val phone = AppStores.phoneNotifications(context)
                    SourcesUi(CalendarRemindersRunner.ui(context, watch), others,
                        runCatching { io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.store(context).accounts().map { it.id to it.shown } }.getOrDefault(emptyList()),
                        phoneApps = runCatching { phone.chosen(watch).size.takeIf { phone.on(watch) } }.getOrNull())
                }.getOrDefault(_ui.value)
            }
        }
    }
}

/** Routines > Notifications: what may reach the watch (the old Sources page, regrouped). */
@Composable
fun SourcesScreen(onBack: () -> Unit, onOpenPhone: () -> Unit, onOpenCalendars: () -> Unit, onOpen: (String) -> Unit, viewModel: SourcesViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { viewModel.refresh() }
    val ui by viewModel.ui.collectAsState()
    val catalog = io.github.excusemi.pulsesquared.plugins.discover.rememberCatalog()
    val plugins = io.github.excusemi.pulsesquared.plugins.discover.Discover.available(catalog,
        io.github.excusemi.pulsesquared.plugins.discover.catalogLanguage(), io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole.SOURCES)
    SourcesContent(ui, onBack, onOpenPhone, onOpenCalendars, onOpen, toGet = plugins.takeIf { catalog.ready }.orEmpty(),
        getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter())
}

/** "Reminders, 10 min before", and the last outcome on a second line (none for a kind that is off). */
@Composable
private fun rowLine(state: String, last: Outcome?): String = listOfNotNull(state, last?.let { outcomeLine(it) }).joinToString("\n")

/** Where a source of the Notifications page goes: its group. */
enum class NotifyGroup { HEALTH, WATCH, MAIL, NTFY, CONNECTION, ROUTINES, PLUGIN, OTHER }

/** The connections' plugin ids (Home Assistant, Tasker, TRMNL, Health Connect): never shown as plugins. */
val CONNECTION_PLUGINS = setOf("home_assistant_mqtt", "tasker", "trmnl", "health_connect")

/** The group of [s] on the Notifications page. Pure. */
fun notifyGroup(s: OtherSource): NotifyGroup = when (s.providerId) {
    // The watch battery is a health signal inside, but about the watch: its own Watch group.
    "app:health" -> if (s.key.endsWith("/" + io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignalKind.BATTERY_LOW.id)) NotifyGroup.WATCH else NotifyGroup.HEALTH
    io.github.excusemi.pulsesquared.providers.builtin.email.EmailSupplier.ID.value -> NotifyGroup.MAIL
    io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySupplier.ID.value -> NotifyGroup.NTFY
    "app:automations" -> NotifyGroup.ROUTINES
    else -> when {
        s.providerId.substringAfter(':') in CONNECTION_PLUGINS -> NotifyGroup.CONNECTION
        s.plugin -> NotifyGroup.PLUGIN
        else -> NotifyGroup.OTHER
    }
}

/**
 * The Notifications page, grouped: Phone apps, Calendars (with Manage calendars), Health alerts, Watch (its battery); Mail and
 * ntfy only once they exist (a source on, an account, a topic); the connections by name; From plugins (real plugins
 * only); From your routines; then Add (a mail account, an ntfy topic, the plugins that add notifications). Nothing is turned on by the layout.
 */
@Composable
fun SourcesContent(
    ui: SourcesUi,
    onBack: () -> Unit = {},
    onOpenPhone: () -> Unit = {},
    onOpenCalendars: () -> Unit = {},
    /** A source's key ("app:calendar/<id>"). */
    onOpen: (String) -> Unit = {},
    /** The Pulse Squared plugins not installed that add notifications: under Add, marked Plugin, with Get. */
    toGet: List<io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogTexts> = emptyList(),
    getter: io.github.excusemi.pulsesquared.plugins.discover.Getter = io.github.excusemi.pulsesquared.plugins.discover.Getter(null) {},
) {
    SwScreen(stringResource(R.string.rt_notifications), onBack = onBack, modifier = Modifier.testTag(NOTIFICATIONS_PAGE_TAG)) {
      // A search field on top: typing shows the results in place of the rows.
      io.github.excusemi.pulsesquared.search.PageSearch {
        if (ui.onlyPhone) InfoNote(stringResource(R.string.src_empty), Modifier.padding(bottom = 8.dp).testTag(EMPTY_TAG))
        val phoneLine = ui.phoneApps?.let { n -> pluralStringResource(R.plurals.rt_apps_on, n, n) } ?: stringResource(R.string.calrem_use_off)
        GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.rt_phone_apps), Modifier.testTag(PHONE_TAG).searchTarget("notif/phone"), subtitle = phoneLine,
                icon = Icons.Filled.Notifications, onClick = onOpenPhone)
        })
        val cal = ui.calendars
        val manage: @Composable () -> Unit = { SwListRow(stringResource(R.string.calrem_manage), Modifier.testTag(MANAGE_CALENDARS_TAG).searchTarget("notif/calendars"), subtitle = stringResource(R.string.calrem_manage_sub), icon = Icons.Filled.Settings, onClick = onOpenCalendars) }
        if (cal.shared.isEmpty()) GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.src_group_calendars), note = stringResource(R.string.calrem_no_calendars), rows = listOf(manage))
        else GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.src_group_calendars), note = stringResource(R.string.calrem_list_note), rows = cal.shared.map<io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo, @Composable () -> Unit> { c ->
            {
                // A plugin's calendar is marked with the plugin's name.
                SwListRow(c.plugin?.let { stringResource(R.string.calrem_plugin_calendar, c.name, it) } ?: c.name, Modifier.testTag(ROW_TAG + c.id).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.source(io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider.key(c.id))),
                    subtitle = rowLine(setupLine(cal.setup(c.id)), cal.outcomes[c.id]?.lastOrNull()),
                    icon = when (c.source) { CalendarSource.PHONE -> Icons.Filled.PhoneAndroid; CalendarSource.PLUGIN -> Icons.Filled.Extension; else -> Icons.Filled.Link },
                    onClick = { onOpen(io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider.key(c.id)) })
            }
        } + manage)
        // A switched-off plugin's or connection's kinds are not listed: they send nothing until it is on again.
        val byGroup = ui.others.filter { !it.off }.groupBy(::notifyGroup)
        val row: (OtherSource) -> @Composable () -> Unit = { s ->
            {
                val state = if (s.off) stringResource(R.string.src_plugin_off) else stringResource(if (s.on) R.string.src_on else R.string.calrem_use_off)
                SwListRow(s.name, Modifier.testTag(SOURCE_TAG + s.key).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.source(s.key)).then(if (s.off) Modifier.alpha(OFF_ALPHA) else Modifier), subtitle = rowLine(state, s.last.takeIf { s.on }),
                    icon = when (notifyGroup(s)) {
                        NotifyGroup.PLUGIN -> Icons.Filled.Extension
                        NotifyGroup.CONNECTION -> io.github.excusemi.pulsesquared.plugins.ui.connectionIcon(s.providerId.substringAfter(':'))
                        NotifyGroup.WATCH -> Icons.Filled.BatteryAlert
                        else -> iconOf(s.providerId)
                    },
                    onClick = if (s.off) null else ({ onOpen(s.key) }))
            }
        }
        byGroup[NotifyGroup.HEALTH]?.let { list ->
            GroupCard(Modifier.padding(top = 8.dp).testTag(HEALTH_GROUP_TAG), title = stringResource(R.string.rt_health_alerts), rows = list.map(row))
        }
        byGroup[NotifyGroup.WATCH]?.let { list ->
            GroupCard(Modifier.padding(top = 8.dp).testTag(WATCH_GROUP_TAG), title = stringResource(R.string.recent_family_watch), rows = list.map(row))
        }
        // Mail once an account exists: its rules, then the accounts.
        if (ui.emailAccounts.isNotEmpty()) GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.rt_mail),
            rows = byGroup[NotifyGroup.MAIL].orEmpty().map(row) + ui.emailAccounts.map<Pair<String, String>, @Composable () -> Unit> { (id, name) ->
                {
                    SwListRow(name, Modifier.testTag(EMAIL_ACCOUNT_ROW_TAG + id), subtitle = stringResource(R.string.email_account), icon = Icons.Filled.Settings,
                        onClick = { onOpen(io.github.excusemi.pulsesquared.providers.builtin.email.emailAccountKey(id)) })
                }
            })
        // ntfy once a topic exists.
        byGroup[NotifyGroup.NTFY]?.takeIf { it.isNotEmpty() }?.let { list ->
            GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.ntfy_group), rows = list.map(row))
        }
        // The connections by their own name, never as plugins.
        byGroup[NotifyGroup.CONNECTION].orEmpty().groupBy { it.provider }.forEach { (name, list) ->
            GroupCard(Modifier.padding(top = 8.dp), title = name, rows = list.map(row))
        }
        byGroup[NotifyGroup.OTHER].orEmpty().groupBy { it.provider }.forEach { (name, list) ->
            GroupCard(Modifier.padding(top = 8.dp), title = name, rows = list.map(row))
        }
        // Real plugins only, each under its name.
        val plugins = byGroup[NotifyGroup.PLUGIN].orEmpty()
        if (plugins.isNotEmpty()) {
            SectionLabel(stringResource(R.string.rt_from_plugins), Modifier.testTag(FROM_PLUGINS_TAG))
            plugins.groupBy { it.provider }.forEach { (name, list) ->
                GroupCard(Modifier.padding(top = 4.dp), title = name, note = stringResource(R.string.src_plugin_note), rows = list.map(row))
            }
        }
        byGroup[NotifyGroup.ROUTINES]?.takeIf { it.isNotEmpty() }?.let { list ->
            GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.rt_from_routines), rows = list.map(row))
        }
        // What can be added; each starts off until set up.
        SectionLabel(stringResource(R.string.rt_add), Modifier.testTag(ADD_GROUP_TAG))
        GroupCard(rows = listOf<@Composable () -> Unit>(
            {
                SwListRow(stringResource(R.string.rt_add_mail), Modifier.testTag(EMAIL_ADD_TAG).searchTarget("notif/add_mail"), subtitle = stringResource(R.string.email_add_sub), icon = Icons.Filled.Email,
                    onClick = { onOpen(io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_ADD_KEY) })
            },
            {
                SwListRow(stringResource(R.string.rt_add_ntfy), Modifier.testTag(NTFY_ADD_TAG).searchTarget("notif/add_ntfy"), subtitle = stringResource(R.string.ntfy_add_sub), icon = Icons.Filled.Campaign,
                    onClick = { onOpen(io.github.excusemi.pulsesquared.providers.builtin.ntfy.NTFY_ADD_KEY) })
            },
        ) + toGet.map { t ->
            // What it would add, by name; Get installs it off and opens its page.
            @Composable { io.github.excusemi.pulsesquared.plugins.discover.CatalogRow(t, getter, line = t.sources.joinToString(", ")) }
        })

      }
    }
}

/** A built-in's own icon; a plugin's the plugin icon. */
private fun iconOf(providerId: String) = when (providerId) {
    "app:ntfy" -> Icons.Filled.Campaign
    "app:health" -> Icons.Filled.FavoriteBorder
    "app:email" -> Icons.Filled.Email
    else -> Icons.Filled.Notifications
}

const val NOTIFICATIONS_PAGE_TAG = "notifications-page"
const val HEALTH_GROUP_TAG = "notifications-health"
const val WATCH_GROUP_TAG = "notifications-watch"
const val FROM_PLUGINS_TAG = "notifications-from-plugins"
const val ADD_GROUP_TAG = "notifications-add"
const val MANAGE_CALENDARS_TAG = "notifications-manage-calendars"
const val NTFY_ADD_TAG = "sources-ntfy-add"
const val EMAIL_ADD_TAG = "sources-email-add"
const val EMAIL_ACCOUNT_ROW_TAG = "sources-email-account:"
const val EMPTY_TAG = "sources-empty"
/** A row whose plugin is off: greyed. */
const val OFF_ALPHA = 0.5f
const val PHONE_TAG = "sources-phone"
const val SOURCE_TAG = "sources-source:"
