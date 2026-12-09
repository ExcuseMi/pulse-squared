package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.material.icons.filled.Add
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import AppText
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.notifications.AppEntry
import io.github.excusemi.pulsesquared.notifications.AppIcons
import io.github.excusemi.pulsesquared.notifications.InstalledApps
import io.github.excusemi.pulsesquared.notifications.InstalledAppsCache
import io.github.excusemi.pulsesquared.notifications.NotificationAccess
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import androidx.compose.ui.platform.testTag
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch

/** What the screen shows. [apps]: the list in its order, null while it loads. [warning]: why nothing can be sent. */
data class PhoneNotificationsUi(
    val on: Boolean,
    val apps: List<AppEntry>? = emptyList(),
    val chosen: Set<String> = emptySet(),
    val warning: String? = null,
    /** The work apps (quiet on weekends and on holiday), and the weekend they are quiet in. */
    val quiet: Set<String> = emptySet(),
    val weekend: WeekendWindow = WeekendWindow(),
    /** The phone's 12 or 24 hour clock. */
    val is24h: Boolean = true,
    /** Holiday mode as stored (null: none) and today, for the "Weekends and holidays" line. */
    val holiday: io.github.excusemi.pulsesquared.notifications.Holiday? = null,
    val today: java.time.LocalDate = java.time.LocalDate.now(),
    /** Each chosen app's filters (none: all of its notifications), and the apps with an "Only when" of their own. */
    val filters: Map<String, io.github.excusemi.pulsesquared.notifications.AppFilter> = emptyMap(),
    val ownRules: Set<String> = emptySet(),
    /** "Not while I use the phone" (off until turned on). */
    val notWhileUsing: Boolean = false,
    /** The buzz patterns, for the names in the summaries. */
    val styles: List<io.github.excusemi.pulsesquared.notifications.BuzzPattern> = io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS,
)

/**
 * "Send phone notifications to the watch" for the connected watch: off until turned on, then a switch per app (all off
 * until turned on). Turning it on asks for Android's notification access when it is missing. Each watch has its own.
 * A watch that cannot show notifications has no such setting.
 */
@Composable
fun PhoneNotificationsCard(onOpenFreeDays: () -> Unit = {}, onOpenApp: (String) -> Unit = {}) {
    val context = LocalContext.current
    val watch = remember { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }
    val supported = remember(watch) { io.github.excusemi.pulsesquared.plugins.WatchCapabilities.notificationsSupported(context, watch) != false }
    if (watch.isBlank() || !supported) return
    val settings = remember { AppStores.phoneNotifications(context) }
    var on by remember(watch) { mutableStateOf(settings.on(watch)) }
    var chosen by remember(watch) { mutableStateOf(settings.chosen(watch)) }
    var quiet by remember(watch) { mutableStateOf(settings.work(watch)) }
    var notWhileUsing by remember(watch) { mutableStateOf(settings.notWhileUsing(watch)) }
    val free = freeDaysNow()
    val openAccess = rememberNotificationAccessOpener()
    // Read again when the screen comes back from Android's settings.
    var resumed by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val warning = remember(on, resumed) { NotificationAccess.warning(context, watch) }
    // The app list is read off the main thread, once per app session: the list shows a spinner until then.
    val installed by produceState<List<AppEntry>?>(initialValue = null, on) { if (on) value = InstalledAppsCache.get(context) }
    val lastPosted = remember(on) { AppStores.notificationRecency(context).all() }
    val apps = remember(installed, lastPosted) {
        installed?.let { InstalledApps.forPicker(it, settings.chosen(watch), lastPosted, System.currentTimeMillis()) }
    }
    // Each chosen app's filters and own rule, read again when its page closes.
    val filters = remember(chosen, resumed) { chosen.associateWith { settings.filter(watch, it) }.filterValues { !it.isEmpty } }
    val styles = remember(resumed) { settings.patterns.all() }
    val ownRules = remember(chosen, resumed) {
        val rules = io.github.excusemi.pulsesquared.conditions.WhenRunner.store(context)
        val f = io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS
        chosen.filter { pkg -> rules.saved(watch, f, io.github.excusemi.pulsesquared.notifications.PhoneAppsRule.scope(pkg))?.let { it.on && it.rule(f)?.empty == false } == true }.toSet()
    }

    PhoneNotificationsContent(
        PhoneNotificationsUi(on, apps, chosen, warning, quiet, free.weekend, free.is24h, free.holiday, free.today, filters, ownRules, notWhileUsing, styles),
        onOpenApp = onOpenApp,
        onNotWhileUsing = { v ->
            notWhileUsing = v
            io.github.excusemi.pulsesquared.utils.StoreWrites.launch("not while using the phone") { settings.setNotWhileUsing(watch, v) }
        },
        onSwitch = { v ->
            on = v
            io.github.excusemi.pulsesquared.utils.StoreWrites.launch("phone notifications") { settings.setOn(watch, v) }
            if (v && !NotificationAccess.granted(context)) openAccess()
        },
        onApp = { pkg, v -> io.github.excusemi.pulsesquared.utils.StoreWrites.launch("notification app") { settings.setChosen(watch, pkg, v); chosen = settings.chosen(watch) } },
        onQuiet = { pkg, v -> io.github.excusemi.pulsesquared.utils.StoreWrites.launch("quiet app") { settings.setWork(watch, pkg, v); quiet = settings.work(watch) } },
        onOpenAccess = openAccess,
        iconLoader = { AppIcons.load(context, it) },
        onOpenFreeDays = onOpenFreeDays,
        // Only when (Do Not Disturb off, say): while it does not hold, the notifications stay on the phone.
        onlyWhen = { io.github.excusemi.pulsesquared.conditions.WhenSection(io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS, gateNote = stringResource(R.string.settings2_pn_when_note)) },
    )
}

@Composable
fun PhoneNotificationsContent(
    ui: PhoneNotificationsUi,
    onSwitch: (Boolean) -> Unit,
    onApp: (String, Boolean) -> Unit,
    onQuiet: (String, Boolean) -> Unit = { _, _ -> },
    onOpenAccess: () -> Unit = {},
    initialAdding: Boolean = false,
    iconLoader: (suspend (String) -> ImageBitmap?)? = null,
    /** Opens "Weekends and holidays": the weekend and the holiday are set there, for work apps, work calendars and the smart alarm. */
    onOpenFreeDays: () -> Unit = {},
    /** The "Only when" row of the phone apps (their rule); null: none (tests). */
    onlyWhen: (@Composable () -> Unit)? = null,
    /** Opens a chosen app's page: which of its notifications go (people, groups, words, its own Only when). */
    onOpenApp: (String) -> Unit = {},
    onNotWhileUsing: (Boolean) -> Unit = {},
) {
    // The apps that are on show on the page; the others are added from a searchable sheet (initialAdding: open at once).
    var adding by remember { mutableStateOf(initialAdding) }
    val subtitle = when {
        !ui.on -> stringResource(R.string.settings2_pn_nothing)
        ui.chosen.isEmpty() -> stringResource(R.string.settings2_pn_turn_on)
        else -> androidx.compose.ui.res.pluralStringResource(R.plurals.settings2_pn_apps_on, ui.chosen.size, ui.chosen.size)
    }
    // The forwarder's warning is English for the App log; the page says it in the app's language.
    val warning = ui.warning?.let { if (it == io.github.excusemi.pulsesquared.notifications.NotificationAccessCheck.WARNING) stringResource(R.string.settings2_pn_access_off) else it }
    Column(verticalArrangement = Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.gap)) {
        GroupCard(rows = listOfNotNull(
            { androidx.compose.foundation.layout.Box(Modifier.searchTarget("phone/send")) { SettingSwitchRow(RowText(stringResource(R.string.settings2_pn_send), subtitle, error = warning), ui.on, onSwitch) } },
            ui.warning?.let { { SwListRow(stringResource(R.string.settings2_pn_access), subtitle = stringResource(R.string.settings2_pn_android), onClick = onOpenAccess) } },
            if (ui.on) { { Box(Modifier.testTag("pn-in-use")) { SettingSwitchRow(RowText(stringResource(R.string.pn_in_use), stringResource(R.string.pn_in_use_sub)), ui.notWhileUsing, onNotWhileUsing) } } } else null,
        ))
        if (!ui.on) return@Column
        // When work apps are quiet: one line, set on its own page.
        GroupCard(rows = listOf { androidx.compose.foundation.layout.Box(Modifier.searchTarget("phone/free_days")) { FreeDaysRow(ui.weekend, ui.is24h, ui.holiday, ui.today, onOpenFreeDays) } })
        onlyWhen?.let { androidx.compose.foundation.layout.Box(Modifier.searchTarget("phone/when")) { it() } }
        val apps = ui.apps
        if (apps == null) {
            io.github.excusemi.pulsesquared.ui.design.LoadLine(io.github.excusemi.pulsesquared.ui.design.Load.Reading, reading = stringResource(R.string.settings2_pn_loading))
        } else {
            val shown = apps.filter { it.packageName in ui.chosen }
            val addRow: @Composable () -> Unit = {
                SwListRow(stringResource(R.string.settings2_pn_add), Modifier.testTag("pn-add-app"), icon = androidx.compose.material.icons.Icons.Filled.Add, onClick = { adding = true })
            }
            if (adding) io.github.excusemi.pulsesquared.ui.design.PickerSheet(stringResource(R.string.settings2_pn_add),
                apps.filter { it.packageName !in ui.chosen }.map { io.github.excusemi.pulsesquared.ui.design.PickItem(it.packageName, it.label, keywords = it.packageName) },
                { onApp(it.id, true); adding = false }, { adding = false }, io.github.excusemi.pulsesquared.ui.design.PickerTags("pn-apps"))
            if (shown.isEmpty()) {
                GroupCard(rows = listOf<@Composable () -> Unit>({ EmptyLine(stringResource(R.string.settings2_pn_none_on)) }, addRow))
            } else {
                // What a work app is, said once under the list; each app has only its short switch.
                GroupCard(note = stringResource(R.string.settings2_pn_quiet_note), rows = shown.map<io.github.excusemi.pulsesquared.notifications.AppEntry, @Composable () -> Unit> { app ->
                    {
                        val checked = app.packageName in ui.chosen
                        val quiet = app.packageName in ui.quiet
                        Column {
                            SwListRow(app.label,
                                leading = { AppIcon(app.packageName, iconLoader) }, onClick = { onApp(app.packageName, !checked) },
                                trailing = { Switch(checked, { onApp(app.packageName, it) }) })
                            if (checked) {
                                SwListRow(stringResource(R.string.settings2_pn_quiet_label), modifier = Modifier.padding(start = 44.dp).testTag("quiet:" + app.packageName),
                                    onClick = { onQuiet(app.packageName, !quiet) }, trailing = { Switch(quiet, { onQuiet(app.packageName, it) }) })
                                val summary = filterSummary(ui.filters[app.packageName] ?: io.github.excusemi.pulsesquared.notifications.AppFilter(), app.packageName in ui.ownRules, ui.styles)
                                SwListRow(stringResource(R.string.pnf_which), modifier = Modifier.padding(start = 44.dp).testTag(whichTag(app.packageName)),
                                    subtitle = summary ?: stringResource(R.string.pnf_all), onClick = { onOpenApp(app.packageName) })
                            }
                        }
                    }
                } + addRow)
            }
        }
        InfoNote(stringResource(R.string.settings2_pn_note))
    }
}

/** The icon of one app: a grey placeholder of the same size until it is loaded, and when there is none. */
@Composable
private fun AppIcon(packageName: String, loader: (suspend (String) -> ImageBitmap?)?) {
    var icon by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) { icon = loader?.invoke(packageName) }
    val shape = RoundedCornerShape(8.dp)
    val shown = icon
    if (shown != null) {
        Image(shown, null, Modifier.size(32.dp).clip(shape))
    } else {
        Box(Modifier.size(32.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}
