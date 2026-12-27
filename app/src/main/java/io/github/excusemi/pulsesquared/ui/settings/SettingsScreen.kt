package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.search.searchTarget
import android.app.Activity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.ui.ConnectionsCard
import io.github.excusemi.pulsesquared.plugins.ui.FALLBACK_ICON
import io.github.excusemi.pulsesquared.plugins.ui.PluginsViewModel
import io.github.excusemi.pulsesquared.plugins.ui.rows
import io.github.excusemi.pulsesquared.plugins.ui.sectionsOf
import io.github.excusemi.pulsesquared.plugins.ui.userRows
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.ActionTile
import io.github.excusemi.pulsesquared.ui.design.TileGrid
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.BackgroundHealthSync
import io.github.excusemi.pulsesquared.ui.catalog.vector
import io.github.excusemi.pulsesquared.utils.AppClock
import io.github.excusemi.pulsesquared.utils.AppUnits

/** Where App settings leads; each one opens its own page. */
data class SettingsLinks(
    val myPlugins: () -> Unit = {},
    val phoneEvents: () -> Unit = {},
    /** Connections: the apps and services outside the watch. */
    val connections: () -> Unit = {},
    val buildOwn: () -> Unit = {},
    val about: () -> Unit = {},
    /** Activity: what happened on the watch, newest first (from the top bar before). */
    val activity: () -> Unit = {},
    val troubleshooting: () -> Unit = {},
    /** Permissions: what Android allows the app. */
    val permissions: () -> Unit = {},
    val freeDays: () -> Unit = {},
    /** Home screen widget: how to add it and what it shows. */
    val homeWidget: () -> Unit = {},
    /** Null: no Calendars row (the page is the JS runtime's). */
    val calendars: (() -> Unit)? = null,
    /** A built-in plugin's page, by id. */
    val plugin: (String) -> Unit = {},
    /** An official JS plugin's page: its runtime's id and its own. */
    val userPlugin: (String, String) -> Unit = { _, _ -> },
    /** Profile and goals (body, fitness, goals); null: none (a watch without health data). */
    val profile: (() -> Unit)? = null,
)

/**
 * App settings, for the whole app: Activity; Theme, Units, Temperature, Clock, Language, Home screen widget; Background sync; Days off (weekend and holiday); You
 * (Profile and goals, the morning insights); Your data (sharing with health apps, back up, restore, export); About and updates with
 * Troubleshooting; Places and connections (Places and phone, Connections, Plugins). The watch's own settings and its
 * notifications are on the Watch tab; the routines under Routines.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit = {},
    links: SettingsLinks = SettingsLinks(),
    vm: PluginsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val miles by AppUnits.miles.collectAsState()
    val clock by AppClock.choice.collectAsState()
    val theme by io.github.excusemi.pulsesquared.theme.AppTheme.choice.collectAsState()
    val temperature by io.github.excusemi.pulsesquared.utils.AppTemperature.choice.collectAsState()
    var minutes by remember { mutableIntStateOf(BackgroundHealthSync.intervalMinutes(context)) }
    val states by vm.states.collectAsState()
    val receivers = remember(states) { vm.healthReceivers() }
    var language by remember { mutableStateOf(AppLanguage.current(context)) }
    val plugins = io.github.excusemi.pulsesquared.plugins.ui.routinesPluginCounts(vm)
    val permissions = rememberPermissions()
    val placesOn by androidx.compose.runtime.produceState(0) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.ui.routines.RoutinesCounts.phoneEventsOn(context) }
    }
    // Messages is a row of Connections without a plugin of its own: on once a way to send is set up.
    val messagesOn by androidx.compose.runtime.produceState(false) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.messages.MessagesUi.of(context).any }
    }
    SettingsContent(
        SettingsUi(minutes, receivers, miles, null, language, clock, temperature,
            UsesUi(placesOn, plugins.connectionsOn + (if (messagesOn) 1 else 0), plugins.pluginsOn, plugins.pluginsTotal, plugins.waiting),
            permissionsAttention = permissions?.let(io.github.excusemi.pulsesquared.permissions.AppPermissions::attention) ?: 0, theme = theme),
        onBack = onBack, links = links,
        onLanguage = {
            language = it
            if (AppLanguage.set(context, it)) (context as? Activity)?.recreate()
        },
        onInterval = { minutes = it; BackgroundHealthSync.setIntervalMinutes(context, it) },
        onMiles = { AppUnits.setMiles(context, it); WatchUnits.write(context, it) },
        onClock = { AppClock.set(context, it) },
        onTheme = { io.github.excusemi.pulsesquared.theme.AppTheme.set(context, it) },
        onTemperature = { io.github.excusemi.pulsesquared.utils.AppTemperature.set(context, it) },
        data = { DataTransferGroup(healthConnect = { io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectSettingsRow(vm) }) },
        freeDays = { FreeDaysLink(links.freeDays) },
        newUpdate = io.github.excusemi.pulsesquared.flavor.Flavor.updates.newUpdate(),
    )
}

/** What Settings shows. [pluginSummary]: the line under My plugins ("2 on", "None yet"). */
data class SettingsUi(
    val minutes: Int = 15,
    val receivers: List<String> = emptyList(),
    val miles: Boolean = false,
    val pluginSummary: String? = null,
    /** The language's tag; null: Automatic. */
    val language: String? = null,
    val clock: AppClock.Choice = AppClock.Choice.AUTO,
    val temperature: io.github.excusemi.pulsesquared.utils.AppTemperature.Choice = io.github.excusemi.pulsesquared.utils.AppTemperature.Choice.AUTO,
    val uses: UsesUi = UsesUi(),
    /** Permissions missing while something that is on needs them: the count mark on the Permissions row. */
    val permissionsAttention: Int = 0,
    val theme: io.github.excusemi.pulsesquared.theme.AppTheme.Choice = io.github.excusemi.pulsesquared.theme.AppTheme.Choice.AUTO,
)

/** The lines of Places and connections: phone events on, connections on, plugins on of all and waiting for the OK. */
data class UsesUi(val placesOn: Int = 0, val connectionsOn: Int = 0, val pluginsOn: Int = 0, val pluginsTotal: Int = 0, val pluginsWaiting: Int = 0)

/** Settings in the shared components only: a section label and a group card of setting rows each. */
@Composable
fun SettingsContent(
    ui: SettingsUi,
    onBack: () -> Unit = {},
    links: SettingsLinks = SettingsLinks(),
    onInterval: (Int) -> Unit = {},
    onMiles: (Boolean) -> Unit = {},
    onClock: (AppClock.Choice) -> Unit = {},
    onTheme: (io.github.excusemi.pulsesquared.theme.AppTheme.Choice) -> Unit = {},
    onTemperature: (io.github.excusemi.pulsesquared.utils.AppTemperature.Choice) -> Unit = {},
    onLanguage: (String?) -> Unit = {},
    /** Your data: back up, restore and the exports ([DataTransferGroup]). */
    data: @Composable () -> Unit = {},
    /** The link to "Weekends and holidays" ([FreeDaysLink]): the weekend, the holiday and what follows them. */
    freeDays: (@Composable () -> Unit)? = null,
    /** Morning insights: the switches of readiness and the week's insights ([InsightsSettingsCard]). */
    insights: (@Composable () -> Unit)? = null,
    /** A new version waits, not seen yet: About carries the accent dot and says so, as App settings in the top bar does. */
    newUpdate: Boolean = false,
) {
    SwScreen(stringResource(R.string.app_settings), onBack = onBack) {
      // A search field on top: typing shows the results in place of the rows.
      io.github.excusemi.pulsesquared.search.PageSearch {
        // What happened, first: it was an icon of the top bar before.
        TileGrid(listOf(
            ActionTile(stringResource(R.string.act_title), Icons.Filled.History, links.activity, subtitle = stringResource(R.string.settings_activity_tile_sub),
                modifier = Modifier.testTag(SETTINGS_ACTIVITY_TAG).searchTarget("settings/activity")),
            permissionsTile(ui.permissionsAttention, links.permissions),
        ))
        GroupCard(rows = listOf(
            { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/theme")) { ThemeRow(ui.theme, onTheme) } },
            { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/units")) { UnitsRow(ui.miles, onMiles) } },
            { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/temperature")) { TemperatureRow(ui.temperature, onTemperature) } },
            { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/clock")) { ClockRow(ui.clock, onClock) } },
            { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/language")) { LanguageRow(ui.language, onLanguage) } },
            { HomeWidgetRow(links.homeWidget, Modifier.searchTarget("settings/home_widget")) },
        ))
        // How often health data is read in the background for the plugins, with what that means.
        GroupCard(title = stringResource(R.string.settings_background_section),
            rows = listOf { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/background")) { BackgroundReadRow(ui.minutes, ui.receivers, onInterval) } },
            note = backgroundReadNote(ui.minutes))
        if (freeDays != null) {
            SectionLabel(stringResource(R.string.freedays_section))
            GroupCard(rows = listOf { androidx.compose.foundation.layout.Box(Modifier.searchTarget("settings/days_off")) { freeDays() } })
        }
        if (links.profile != null || insights != null) {
            SectionLabel(stringResource(R.string.device_group_you))
            links.profile?.let { open ->
                val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
                val c = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH
                GroupCard(rows = listOf {
                    SwListRow(t.title(c), subtitle = t.subtitle(c), icon = c.icon.vector(), opens = true, onClick = open, modifier = Modifier.testTag(SETTINGS_PROFILE_TAG).searchTarget("settings/profile"))
                })
            }
            insights?.invoke()
        }
        // What routines and notifications use: places, connections, plugins (on the Routines tab before).
        SectionLabel(stringResource(R.string.rt_group_uses))
        UsesRows(ui.uses, links)
        data()
        SectionLabel(stringResource(R.string.rt_about_updates))
        TileGrid(listOf(
            ActionTile(stringResource(R.string.about), Icons.Filled.Info, links.about,
                subtitle = if (newUpdate) stringResource(R.string.update_new_version) else stringResource(R.string.settings_about_line, BuildConfig.VERSION_NAME),
                mark = if (newUpdate) { { io.github.excusemi.pulsesquared.ui.design.NewDot() } } else null,
                modifier = Modifier.testTag("settings-about").searchTarget("settings/about")),
            ActionTile(stringResource(R.string.settings2_troubleshooting), Icons.AutoMirrored.Filled.HelpOutline, links.troubleshooting,
                subtitle = stringResource(R.string.settings_troubleshooting_sub), modifier = Modifier.testTag("settings-troubleshooting").searchTarget("settings/troubleshooting")),
        ))
      }
    }
}

const val SETTINGS_PROFILE_TAG = "settings-profile"
const val SETTINGS_ACTIVITY_TAG = "settings-activity"
/** Places and phone, Connections and Plugins (on the Routines tab before, "routines-places" and so on). */
const val SETTINGS_PLACES_TAG = "settings-places"
const val SETTINGS_CONNECTIONS_TAG = "settings-connections"
const val SETTINGS_PLUGINS_TAG = "settings-plugins"

/** Places and phone, Connections, Plugins: a row each with what is on. */
@Composable
private fun UsesRows(u: UsesUi, links: SettingsLinks) {
    val onLine = @Composable { n: Int -> if (n == 0) stringResource(R.string.rt_all_off) else androidx.compose.ui.res.pluralStringResource(R.plurals.rt_on, n, n) }
    val pluginsLine = when {
        u.pluginsWaiting > 0 -> androidx.compose.ui.res.pluralStringResource(R.plurals.rt_plugins_waiting, u.pluginsWaiting, u.pluginsWaiting)
        u.pluginsTotal == 0 -> stringResource(R.string.rt_none_yet)
        u.pluginsOn == 0 -> stringResource(R.string.rt_nothing_on)
        else -> androidx.compose.ui.res.pluralStringResource(R.plurals.rt_on, u.pluginsOn, u.pluginsOn)
    }
    TileGrid(listOfNotNull(
        ActionTile(stringResource(R.string.rt_places), Icons.Filled.PhoneAndroid, links.phoneEvents, subtitle = onLine(u.placesOn),
            modifier = Modifier.testTag(SETTINGS_PLACES_TAG).searchTarget("settings/places")),
        ActionTile(stringResource(R.string.rt_connections), Icons.Filled.Hub, links.connections, subtitle = onLine(u.connectionsOn),
            modifier = Modifier.testTag(SETTINGS_CONNECTIONS_TAG).searchTarget("settings/connections")),
        ActionTile(stringResource(R.string.rt_plugins), Icons.Filled.Extension, links.myPlugins, subtitle = pluginsLine,
            modifier = Modifier.testTag(SETTINGS_PLUGINS_TAG).searchTarget("settings/plugins")),
        links.calendars?.let { open ->
            ActionTile(stringResource(R.string.settings_calendars), Icons.Filled.CalendarMonth, open, subtitle = stringResource(R.string.settings_calendars_sub),
                modifier = Modifier.testTag(SETTINGS_CALENDARS_TAG).searchTarget("settings/calendars"))
        },
    ))
}

/** The link to Calendars: the phone calendars shared and the calendar links, where a link is added or changed. */
@Composable
fun CalendarsRow(onClick: () -> Unit) {
    SwListRow(
        stringResource(R.string.settings_calendars), subtitle = stringResource(R.string.settings_calendars_sub),
        icon = Icons.Filled.CalendarMonth, opens = true, onClick = onClick, modifier = Modifier.testTag(SETTINGS_CALENDARS_TAG).searchTarget("settings/calendars"),
    )
}

const val SETTINGS_CALENDARS_TAG = "settings-calendars"

/** Distances in km or miles, in the app and on the watch: a choice that shows its values (a switch is only for on and off). */
@Composable
fun UnitsRow(miles: Boolean, onMiles: (Boolean) -> Unit) {
    SettingChoiceRow(
        RowText(stringResource(R.string.units), stringResource(R.string.settings_units_sub)),
        listOf(stringResource(R.string.kilometres), stringResource(R.string.miles)), if (miles) 1 else 0,
    ) { onMiles(it == 1) }
}

/** °C or °F in the app: Automatic follows the phone's temperature preference, else its region. */
@Composable
fun TemperatureRow(choice: io.github.excusemi.pulsesquared.utils.AppTemperature.Choice, onChoice: (io.github.excusemi.pulsesquared.utils.AppTemperature.Choice) -> Unit) {
    val choices = io.github.excusemi.pulsesquared.utils.AppTemperature.Choice.entries
    SettingChoiceRow(
        RowText(stringResource(R.string.settings_temperature), stringResource(R.string.settings_temperature_sub)),
        listOf(stringResource(R.string.language_automatic), stringResource(R.string.temperature_celsius), stringResource(R.string.temperature_fahrenheit)), choices.indexOf(choice),
    ) { onChoice(choices[it]) }
}

/** Light or dark colours in the app: Automatic follows the phone. */
@Composable
fun ThemeRow(theme: io.github.excusemi.pulsesquared.theme.AppTheme.Choice, onTheme: (io.github.excusemi.pulsesquared.theme.AppTheme.Choice) -> Unit) {
    val choices = io.github.excusemi.pulsesquared.theme.AppTheme.Choice.entries
    SettingChoiceRow(
        RowText(stringResource(R.string.settings_theme), stringResource(R.string.settings_theme_sub)),
        listOf(stringResource(R.string.language_automatic), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)), choices.indexOf(theme),
    ) { onTheme(choices[it]) }
}

/** 12 or 24 hours, in the app and on the watch: Automatic follows the phone. */
@Composable
fun ClockRow(clock: AppClock.Choice, onClock: (AppClock.Choice) -> Unit) {
    val choices = AppClock.Choice.entries
    SettingChoiceRow(
        RowText(stringResource(R.string.settings_clock), stringResource(R.string.settings_clock_sub)),
        listOf(stringResource(R.string.language_automatic), stringResource(R.string.clock_12h), stringResource(R.string.clock_24h)), choices.indexOf(clock),
    ) { onClock(choices[it]) }
}

/**
 * The app's language: Automatic follows the phone. The languages are named in their own language (not translated),
 * so a person who cannot read the current one still finds theirs.
 */
@Composable
fun LanguageRow(language: String?, onLanguage: (String?) -> Unit) {
    val context = LocalContext.current
    // null: Automatic.
    val options = remember { listOf<String?>(null) + AppLanguage.tags(context) }
    SettingChoiceRow(
        RowText(stringResource(R.string.language), stringResource(R.string.language_note)),
        options.map { if (it == null) stringResource(R.string.language_automatic) else AppLanguage.name(it) }, options.indexOf(language),
    ) { onLanguage(options[it]) }
}

@Preview(showBackground = true)
@Composable
fun PreviewSettingsScreen() {
    SettingsContent(SettingsUi())
}
