package io.github.excusemi.pulsesquared.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.services.LinkForegroundService
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.utils.AppClock
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watch.WatchNames
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The home screen widget: the battery of the shown watch ([HomeWidgetWatch]) and the values the person chose for each placed one
 * ([HomeWidgetValues]), all from what the app has stored, and whether that watch is connected ([WidgetLink]). It reads nothing from the watch and has no timer: the app calls [poke] when something it shows may
 * have changed, and one is drawn again only when its picture differs. Not placed: [poke] ends at asking Android for the
 * placed ones.
 */
object HomeWidget {
    /** One at a time: two changes at once must not draw the older one last. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var listener: Job? = null

    internal val link = WidgetLink(android.os.SystemClock::elapsedRealtime)

    /** What one on the home screen shows, as far as this process drew it. [watch]: the chosen one's id, which its taps open. */
    private data class Drawn(val content: WidgetContent, val look: WidgetLook, val language: String, val hour24: Boolean, val watch: String?)
    private var drawn: Map<Int, Drawn> = emptyMap()

    private val _placedChanges = MutableStateFlow(0)
    /** Goes up when one is placed, removed or resized: the page that lists them reads them again. */
    val placedChanges: StateFlow<Int> = _placedChanges
    internal fun placedChanged() = _placedChanges.update { it + 1 }

    /** At the app's start: draws once, then follows the opened watch, the battery, a picked model (its name), the theme and the readiness switch. */
    fun install(context: Context) {
        val app = context.applicationContext
        listener?.cancel()
        listener = scope.launch {
            refresh(app)
            launch { followLinks(app) }
            merge(OpenedWatch.address.drop(1), WatchBattery.byWatch.drop(1), AppTheme.choice.drop(1), InsightsSettings.changes.drop(1),
                WatchModelAndroid.changes.drop(1)).collect { refresh(app) }
        }
    }

    /** A test ends the wait at once. */
    @Volatile internal var pause: suspend (Long) -> Unit = { delay(it) }

    /**
     * A link shows at once; one that went after a while without ([WidgetLink]). Android ends the companion service
     * seconds after a drop, and the app may live on or not: the wait goes on, with [afterDrop] for an app that ended.
     */
    private suspend fun followLinks(app: Context) {
        combine(PerWatch.liveFlow, PerWatch.visitingFlow) { live, visiting -> live + visiting }.distinctUntilChanged().collectLatest { up ->
            if (link.follow(up, held = LinkKeeper.companionBound || LinkForegroundService.running)) refresh(app)
            afterDrop(app, link.until()?.takeIf { placed(app).isNotEmpty() })
            while (true) {
                pause(link.wait() ?: break)
                refresh(app)
            }
        }
    }

    /** The time of the alarm set by [afterDrop]; null: none set by this process. */
    private var dropAlarm: Long? = null

    /**
     * Draws again after [at] (ms of the phone's time since its start; null: not) also when the app ended meanwhile: a new
     * process knows of no link. Not waking the phone, and up to [WINDOW_MS] later: the app itself draws at [at] when it lives.
     */
    private fun afterDrop(app: Context, at: Long?) {
        if (at == dropAlarm) return
        dropAlarm = at
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val intent = alarm(app, HomeWidgetProvider.LINK_OVER)
        if (at == null) alarms.cancel(intent) else alarms.setWindow(AlarmManager.ELAPSED_REALTIME, at, WINDOW_MS, intent)
    }

    private fun alarm(app: Context, action: String): PendingIntent = PendingIntent.getBroadcast(app, 0,
        Intent(app, HomeWidgetProvider::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** For a test that draws at its own time: the app's following, at the phone's time, has ended when this returns, and no link is known, as in a new process. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun stopFollowing() {
        listener?.let { job ->
            listener = null
            job.cancel()
            job.join()
        }
        link.forget()
        dropAlarm = null
    }

    /** Something the widget shows may have changed. */
    fun poke(context: Context) {
        val app = context.applicationContext
        scope.launch { refresh(app) }
    }

    /** [poke] that ends with [done]; [force]: Android asks for the picture, it may have none. */
    internal fun answer(context: Context, force: Boolean, done: () -> Unit) {
        val app = context.applicationContext
        scope.launch { try { refresh(app, force) } finally { done() } }
    }

    private suspend fun refresh(app: Context, force: Boolean = false) {
        try { draw(app, force) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Timber.w(e, "Home screen widget not drawn") }
    }

    private fun manager(app: Context): AppWidgetManager? = AppWidgetManager.getInstance(app)

    internal fun placed(app: Context): Set<Int> =
        manager(app)?.let { m -> PROVIDERS.flatMap { m.getAppWidgetIds(ComponentName(app, it)).toList() } }?.toSet().orEmpty()

    /** What a tap opens: on a value of a watch's widget (its id) its small window, which also has the other values that widget shows; anywhere else Today. A test counts them. */
    @Volatile internal var window: (Context, WidgetValue, String?, Int, List<WidgetValue>) -> PendingIntent = WidgetWindowActivity::pending
    @Volatile internal var today: (Context, String?) -> PendingIntent = { c, watch -> TodayOpen.pending(c, TodayOpen.Page.TODAY, watch) }

    /** True when a new picture went to the launcher. */
    internal fun draw(app: Context, force: Boolean = false, now: LocalDateTime = LocalDateTime.now()): Boolean {
        val ids = placed(app)
        if (ids.isEmpty()) { drawn = emptyMap(); return false }
        val paired = WatchNames.paired(app)
        val shown = ids.associateWith { HomeWidgetValues.spots(app, it).filterNotNull() }
        // Read once, only what one of them shows.
        val (content, oldAt) = content(app, paired, WidgetValue.entries.filter { v -> shown.values.any { v in it } }, now)
        nextDay(app, oldAt)
        val words = AppLanguage.wrap(app)
        val phoneDark = app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val look = WidgetLook.of(AppTheme.choice.value, phoneDark)
        val language = words.resources.configuration.locales[0].toLanguageTag()
        val hour24 = AppClock.hour24(app)
        val watch = HomeWidgetWatch.chosen(app, paired)?.id
        val next = shown.mapValues { (_, values) -> Drawn(content.only(values), look, language, hour24, watch) }
        val changed = next.filter { (id, d) -> force || drawn[id] != d }
        if (changed.isNotEmpty()) {
            val manager = manager(app) ?: return false
            // Every size has the same few targets: each is asked of Android once.
            val around = today(app, watch)
            // Each on its own, also alike ones: a value's window belongs to its widget.
            changed.forEach { (id, d) ->
                val windows = HashMap<Pair<WidgetValue, List<WidgetValue>>, PendingIntent>()
                val views = WidgetViews(words, d.content, look, around, hour24) { value, among -> windows.getOrPut(value to among) { window(app, value, watch, id, among) } }
                manager.updateAppWidget(id, if (Build.VERSION.SDK_INT >= 31) views.everySize() else bySize(views, manager.getAppWidgetOptions(id)))
            }
        }
        drawn = next
        return changed.isNotEmpty()
    }

    /** The widget as it would show every value it can, for the page that chooses among them. */
    internal suspend fun preview(app: Context, now: LocalDateTime = LocalDateTime.now()): WidgetContent =
        kotlinx.coroutines.withContext(Dispatchers.IO) { content(app, WatchNames.paired(app), WidgetValue.entries, now).first }

    /** What [shown] is of the shown one of the [paired] watches, and when the clock alone makes it old. */
    private fun content(app: Context, paired: List<WatchNames.Paired>, shown: List<WidgetValue>, now: LocalDateTime): Pair<WidgetContent, LocalDateTime?> {
        val watch = watch(app, null, paired)
        val (values, oldAt) = read(app, watch, shown, now)
        val shows = paired.firstOrNull { it.id == watch }
        return values.copy(name = shows?.name?.takeIf { paired.size > 1 }, link = shows?.let { link.connected(it.address) }) to oldAt
    }

    /** One on the home screen, [width] by [height] dp with the phone upright. */
    data class Placed(val id: Int, val width: Int, val height: Int) {
        val form: WidgetForm get() = WidgetForm.of(width, height)
    }

    /** Those on the home screen, in the order they were placed. */
    fun all(context: Context): List<Placed> = runCatching {
        val manager = manager(context) ?: return emptyList()
        PROVIDERS.flatMap { p -> manager.getAppWidgetIds(ComponentName(context, p)).map { id ->
            val o = manager.getAppWidgetOptions(id)
            val width = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            // Not told yet: as its entry in the widget list has it.
            if (width > 0 && height > 0) Placed(id, width, height) else Placed(id, if (p == HomeWidgetSquareProvider::class.java) 172 else 78, 210)
        } }.sortedBy { it.id }
    }.getOrDefault(emptyList())

    /** Before Android 12 the size is the app's to pick, upright and on its side. */
    private fun bySize(views: WidgetViews, o: Bundle): RemoteViews {
        fun size(width: String, height: String) = WidgetSize.of(o.getInt(width), o.getInt(height))
        return RemoteViews(
            views.of(size(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)),
            views.of(size(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)),
        )
    }

    /** The id of the watch whose values show: [asked] while it is paired, else the chosen one, else the one open in the app; blank: none. */
    internal fun watch(app: Context, asked: String?, paired: List<WatchNames.Paired> = WatchNames.paired(app)): String =
        asked?.takeIf { id -> paired.any { it.id == id } } ?: HomeWidgetWatch.chosen(app, paired)?.id ?: opened(app)

    /** The watch Today shows: the opened one, else the one the app would open, else the last one connected. */
    private fun opened(app: Context): String =
        (OpenedWatch.address.value ?: runCatching { OpenedWatch.startPick(OpenedWatch.last(), OpenedWatch.paired(), OpenedWatch.supported) }.getOrNull())
            ?.let(WatchIds::of) ?: CurrentWatch.keyOrLast(app)

    /** What is stored of [watch], only what [shown] needs, and when the clock alone makes it old. */
    private fun read(app: Context, watch: String, shown: List<WidgetValue>, now: LocalDateTime): Pair<WidgetContent, LocalDateTime?> {
        if (watch.isBlank()) return WidgetContent(shown = shown) to null
        val today = now.toLocalDate()
        val nightDay = TodayModel.nightDay(today, now)
        val dao = HistoryDb.forWatch(app, watch).dao()
        // Only these two can be last night.
        val nights = (if (shown.any { it.ofNight }) setOf(nightDay, today) else emptySet()).mapNotNull { dao.night(it.toString()) }
        val readiness = WidgetModel.lastNight(nights, now)?.takeIf { (WidgetValue.RECOVERY in shown || WidgetValue.READINESS in shown) && InsightsSettings(app).readiness }
            ?.let { InsightsDb.get(app).dao().readiness(it.date)?.resultFor(it) }
        val heart = WidgetValue.HEART in shown
        val days = if (WidgetValue.RESTING in shown) dao.allDays() else if (WidgetValue.STRAIN in shown) (0 until WidgetModel.STRAIN_DAYS).mapNotNull { dao.day(today.minusDays(it).toString()) } else emptyList()
        val content = WidgetModel.of(WatchBattery.nowOf(app, watch), nights, readiness, if (WidgetValue.STEPS in shown) dao.day(today.toString()) else null, now,
            if (heart) dao.hrSlotsOf(today.toString()) else emptyList(), if (heart) LastReadStore.recordedAt(app, watch) else null, shown, days)
        return content to WidgetModel.oldAt(content, nights, now)
    }

    /**
     * Yesterday's values go when their day is over: an alarm that does not wake the phone. A sleeping phone gets it when
     * it next wakes, by itself or in a hand. The same for a heart rate that goes grey: each new reading moves it, so it
     * comes once when the readings stop. One at a time, only while a value of a day shows.
     */
    private fun nextDay(app: Context, at: LocalDateTime?) {
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val intent = alarm(app, HomeWidgetProvider.DAY_OVER)
        if (at == null) alarms.cancel(intent)
        else alarms.setWindow(AlarmManager.RTC, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), WINDOW_MS, intent)
    }

    /** The last one of its size was taken off the home screen. */
    internal fun gone(context: Context) {
        val app = context.applicationContext
        scope.launch {
            if (placed(app).isNotEmpty()) return@launch
            drawn = emptyMap()
            nextDay(app, null)
            afterDrop(app, null)
            AppLog.log(LogSource.App, "Home screen widget: none placed any more")
        }
    }

    /** Whether the launcher takes a widget the app offers it ([pin]). */
    fun canPin(context: Context): Boolean = runCatching { manager(context)?.isRequestPinAppWidgetSupported == true }.getOrDefault(false)

    /** Asks the launcher to place one: it shows its own question. [square]: the one two cells wide. */
    fun pin(context: Context, square: Boolean) {
        val provider = if (square) HomeWidgetSquareProvider::class.java else HomeWidgetProvider::class.java
        val asked = runCatching { manager(context)?.requestPinAppWidget(ComponentName(context, provider), null, null) == true }
        AppLog.log(LogSource.App, "Home screen widget: adding the ${if (square) "square" else "narrow"} one ${if (asked.getOrDefault(false)) "asked" else "refused by the launcher"}")
    }

    /** Its entries in the launcher's widget list: one widget, offered in two sizes. */
    private val PROVIDERS = listOf(HomeWidgetProvider::class.java, HomeWidgetSquareProvider::class.java)

    /** The shortest window Android gives an alarm that is not exact. */
    private const val WINDOW_MS = 10 * 60_000L
}

/** The forms a placed widget is named by. */
enum class WidgetForm(val title: Int) {
    NARROW(R.string.homewidget_form_narrow), SQUARE(R.string.homewidget_form_square), WIDE(R.string.homewidget_form_wide);

    companion object {
        fun of(width: Int, height: Int): WidgetForm = WidgetSize.of(width, height).let { if (it.list) NARROW else if (it.width < WidgetSize.LINE.width) SQUARE else WIDE }

        /** The number each of [forms] has among those like it, from 1; null for the only one of its form. Pure. */
        fun numbers(forms: List<WidgetForm>): List<Int?> = forms.mapIndexed { i, f -> if (forms.count { it == f } < 2) null else forms.take(i + 1).count { it == f } }
    }
}

/** Android's side of [HomeWidget]. Launchers keep this class name with each placed widget: never rename it. */
open class HomeWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DAY_OVER || intent.action == LINK_OVER) answer(context, force = false) else super.onReceive(context, intent)
    }

    /** Placed, the phone restarted, the app updated. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        HomeWidget.placedChanged()
        answer(context, force = true)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        HomeWidgetValues.forget(context, ids)
        HomeWidget.placedChanged()
    }

    /** The launcher's own restore gave them new ids; [onUpdate] follows by itself. */
    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) {
        HomeWidgetValues.restored(context, oldIds, newIds, HomeWidget.placed(context))
        AppLog.log(LogSource.App, "Home screen widget: ${newIds.size} restored")
    }

    /** Resized: from Android 12 on the launcher has every size already. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        HomeWidget.placedChanged()
        if (Build.VERSION.SDK_INT < 31) answer(context, force = true)
    }

    override fun onEnabled(context: Context) = AppLog.log(LogSource.App, "Home screen widget: placed")

    override fun onDisabled(context: Context) = HomeWidget.gone(context)

    private fun answer(context: Context, force: Boolean) {
        val pending: PendingResult? = goAsync()
        HomeWidget.answer(context, force) { pending?.finish() }
    }

    companion object {
        const val DAY_OVER = "io.github.excusemi.pulsesquared.widget.DAY_OVER"
        /** The minute after a link went is over. */
        const val LINK_OVER = "io.github.excusemi.pulsesquared.widget.LINK_OVER"
    }
}

/** The same widget, offered two cells wide in the launcher's list. Never rename it either. */
class HomeWidgetSquareProvider : HomeWidgetProvider()
