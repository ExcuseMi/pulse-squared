package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.CategoryIcon
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.Section
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.NotificationPause
import io.github.excusemi.pulsesquared.ui.alarms.TIMER_SETTING
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.routines.rememberHandChange
import io.github.excusemi.pulsesquared.watchface.FaceNames
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.Instant
import java.time.ZoneId
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

private val LIGHT_IDS = listOf("auto_light", "classic_auto_light")
private val LIGHT_DURATION_IDS = listOf("light_duration", "classic_light_duration")

/** The catalog settings of the sheet, read and written together as one category. */
internal val WATCH_CONTROLS = Category("watch_controls", "", "", CategoryIcon.WATCH, "accent", listOf(
    Section("controls", "", (listOf(TIMER_SETTING) + LIGHT_IDS + LIGHT_DURATION_IDS + FaceNames.FACE + FaceNames.ITEM).mapNotNull { SettingsCatalog.find(it) }),
), generic = false)

/**
 * Watch controls, from the top bar of every tab: the timer, the next alarm (skip its day, another time once), a pause
 * of notifications to the watch, the watch sound, the light and the face, a test buzz and a sync, each with its state
 * and written at once through its own page's way. Its view models live while it is open.
 */
@Composable
fun WatchControlsSheet(connected: Boolean, links: WatchControlsLinks, onDismiss: () -> Unit) = SheetViewModels { hold ->
    val context = LocalContext.current
    val cat: CategoryViewModel = hiltViewModel(key = WatchControlsKeys.CATEGORY)
    val sound: io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsViewModel = hiltViewModel(key = WatchControlsKeys.SOUND)
    // Their writes outlive the sheet: closed right after a tap, the write still reaches the watch.
    hold(cat); hold(sound)
    val test: io.github.excusemi.pulsesquared.testnotification.TestNotificationViewModel = hiltViewModel(key = WatchControlsKeys.TEST)
    LaunchedEffect(Unit) { cat.open(WATCH_CONTROLS); test.refresh() }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(cat.reread)
    val ui by cat.ui.collectAsState()
    val soundUi by sound.ui.collectAsState()
    io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(soundUi.needsRead, soundUi.working, sound::refresh, sound.reads)
    val testUi by test.ui.collectAsState()
    val pausedUntil by NotificationPause.until.collectAsState()
    // A pause that ends while the sheet is open is no longer shown as paused.
    val nowMs = io.github.excusemi.pulsesquared.ui.common.rememberNowMs()

    // The timer: only while the watch is there (no queued write), as on its page.
    val timer = SettingsCatalog.find(TIMER_SETTING)
    val hasTimer = timer != null && Present.of(timer, ui.context, SettingsCatalog.globalRules(timer)).visible

    // Auto light and the face, with the routine that keeps each (a change by hand asks once, as on their page).
    fun visible(ids: List<String>) = ids.mapNotNull { SettingsCatalog.find(it) }.firstOrNull { Present.of(it, ui.context, SettingsCatalog.globalRules(it)).visible }
    val light = visible(LIGHT_IDS)
    val lightHand = rememberHandChange(light?.let { ui.setBy[it.id] }, listOf(light?.id ?: LIGHT_IDS.first()))
    val duration = visible(LIGHT_DURATION_IDS)
    val face = SettingsCatalog.find("watch_face")?.takeIf { Present.of(it, ui.context, SettingsCatalog.globalRules(it)).visible }
    val faceHand = rememberHandChange(face?.let { ui.setBy[it.id] }, listOf("watch_face"))

    // The watch sound: the Watch alerts switch of its page, kept by the routine Watch sound.
    val soundIds = io.github.excusemi.pulsesquared.conditions.WatchSound.SETTINGS
    val soundHand = rememberHandChange(soundIds.firstNotNullOfOrNull { ui.setBy[it] }, soundIds.toList())
    val canSound = io.github.excusemi.pulsesquared.ui.watchhealth.canSound()
    val canVibrate = io.github.excusemi.pulsesquared.ui.watchhealth.canVibrate()
    val soundOn = soundUi.sounds?.let { io.github.excusemi.pulsesquared.ui.watchhealth.WatchAlerts.shown(it, canSound, canVibrate).on }

    // The next alarm: a wake-up alarm while one is on (they set the watch's own), else the watch's own.
    var revision by remember { mutableIntStateOf(0) }
    val wake = remember(revision) { runCatching { nextWake(context) }.getOrNull() }
    val own = if (wake?.managed == true) null else rememberOwnAlarm()
    val saveWake: (WakeAlarm) -> Unit = { a -> io.github.excusemi.pulsesquared.ui.alarms.saveWakeAlarm(context, a); revision++ }
    val alarm: Pair<ControlAlarm, (Boolean) -> Unit>? = when {
        wake?.managed == true -> wakeControl(wake, saveWake)
        own?.first?.on == true -> own
        wake != null -> wakeControl(wake, saveWake)
        else -> own
    }
    val wakeAlarm = wake?.alarm?.takeIf { alarm?.first?.wake != null }
    fun oneOffs(change: (List<OneOff>) -> List<OneOff>, line: String) {
        val a = wakeAlarm ?: return
        val store = WakeUpStore(context)
        store.saveOneOffs(change(store.oneOffs()))
        AppLog.log(LogSource.App, "One-off wake-up ${line.replace("%s", a.name.ifBlank { a.id })} by hand from Watch controls")
        runCatching { WakeUpRuntime.replan(context, why = "a one-off wake-up changed in Watch controls") }
        revision++
    }

    val state = WatchControlsUi(
        connected = connected,
        hasTimer = hasTimer,
        timer = (ui.saver.shown[TIMER_SETTING] as? Number)?.toInt(),
        alarm = alarm?.first,
        pausedUntil = pausedUntil?.takeIf { it > maxOf(nowMs, System.currentTimeMillis()) }?.let { ms ->
            Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).let { ClockText.time(it.hour, it.minute, hour24()) }
        },
        sound = ControlSwitch(soundOn, soundHand.line, soundHand.by),
        light = light?.let { ControlSwitch(ui.saver.shown[it.id] as? Boolean, lightHand.line, lightHand.by) },
        lightDuration = duration?.let { s ->
            val values = Present.of(s, ui.context, SettingsCatalog.globalRules(s)).values ?: (s.control as Control.Choice).values
            ControlChoice(values.map { it to catalogStrings().option(s, it) }, ui.saver.shown[s.id])
        },
        face = face?.let { s ->
            val values = Present.of(s, ui.context, SettingsCatalog.globalRules(s)).values ?: (s.control as Control.Choice).values
            ControlFace(values, ui.saver.shown[s.id], faceHand.line, faceHand.by, ui.saver.shown[FaceNames.ITEM])
        },
        testing = testUi.sending,
    )
    fun go(link: () -> Unit) { onDismiss(); link() }
    val events = WatchControlsEvents(
        onTimer = { cat.change(TIMER_SETTING, it) },
        onAlarm = { on -> alarm?.second?.invoke(on) },
        onSkip = { d -> oneOffs({ l -> l.filterNot { it.date == d && it.alarmId == wakeAlarm?.id } + OneOff(d, wakeAlarm?.id, null) }, "set: %s skipped on $d") },
        onUndoSkip = { d -> oneOffs({ l -> l.filterNot { it.date == d && it.time == null && (it.alarmId == wakeAlarm?.id || it.alarmId == null) } }, "removed: %s back on $d") },
        onOnce = { d, t -> oneOffs({ l -> l.filterNot { it.date == d && it.alarmId == wakeAlarm?.id } + OneOff(d, wakeAlarm?.id, t) }, "set: %s at $t on $d only") },
        onPauseHour = { NotificationPause.pause(NotificationPause.oneHour(System.currentTimeMillis())) },
        onPauseMorning = {
            val end = runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.known(null)["night_end"] as? String }.getOrNull()
            NotificationPause.pause(NotificationPause.morning(System.currentTimeMillis(), end))
        },
        onResume = { NotificationPause.resume() },
        onSound = { on -> soundHand.change { sound.setAlerts(on, canSound, canVibrate) } },
        onLight = { on -> light?.let { s -> lightHand.change { cat.change(s.id, on) } } },
        onLightDuration = { v -> duration?.let { s -> cat.change(s.id, v) } },
        onFace = { v -> faceHand.change { cat.change("watch_face", v) } },
        onTestBuzz = { test.send() },
        onSync = { go(links.sync) },
        openTimer = { go(links.timer) },
        openAlarms = { go(links.alarms) },
        openNotifications = { go(links.notifications) },
        openSound = { go(links.sound) },
        openLight = { go(links.watchSettings) },
        openFace = { go(links.watchSettings) },
        openRoutine = { id -> onDismiss(); links.routine(id) },
    )
    WatchControlsModal(state, events, onDismiss)
}

/**
 * View models that live only while [content] shows: closed, the sheet keeps nothing running once the writes of the
 * view models [content] holds ([SheetHolds]) have ended.
 */
@Composable
private fun SheetViewModels(content: @Composable (hold: (SheetWrites) -> Unit) -> Unit) {
    val parent = checkNotNull(LocalViewModelStoreOwner.current)
    val owner = remember(parent) { SheetStore(parent) }
    val holds = remember(owner) { SheetHolds() }
    DisposableEffect(owner) { onDispose { holds.closed { owner.viewModelStore.clear() } } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { content(holds::hold) }
}

private class SheetStore(parent: ViewModelStoreOwner) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    private val base = parent as? HasDefaultViewModelProviderFactory
    override val viewModelStore = ViewModelStore()
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = base?.defaultViewModelProviderFactory ?: ViewModelProvider.NewInstanceFactory()
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(base?.defaultViewModelCreationExtras ?: CreationExtras.Empty).apply {
            set(androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY, this@SheetStore)
        }
}
