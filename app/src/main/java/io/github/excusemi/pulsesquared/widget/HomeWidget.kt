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
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.utils.AppClock
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watch.WatchNames
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The home screen widget: the battery of the shown watch ([HomeWidgetWatch]), last night's recovery and sleep, the latest heart rate, today's
 * steps, all from what the app has stored. It reads nothing from the watch and has no timer: the app calls [poke] when something it shows may
 * have changed, and it is drawn again only when the picture differs. Not placed: [poke] ends at asking Android for the
 * placed ones.
 */
object HomeWidget {
    /** One at a time: two changes at once must not draw the older one last. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var listener: Job? = null

    /** What is on the home screen, as far as this process drew it. */
    private data class Drawn(val content: WidgetContent, val look: WidgetLook, val language: String, val hour24: Boolean, val ids: Set<Int>)
    private var drawn: Drawn? = null

    /** At the app's start: draws once, then follows the opened watch, the battery, a picked model (its name), the theme and the readiness switch. */
    fun install(context: Context) {
        val app = context.applicationContext
        listener?.cancel()
        listener = scope.launch {
            refresh(app)
            merge(OpenedWatch.address.drop(1), WatchBattery.byWatch.drop(1), AppTheme.choice.drop(1), InsightsSettings.changes.drop(1),
                WatchModelAndroid.changes.drop(1)).collect { refresh(app) }
        }
    }

    /** For a test that draws at its own time: the app's following, at the phone's time, has ended when this returns. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun stopFollowing() {
        val job = listener ?: return
        listener = null
        job.cancel()
        job.join()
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

    private fun placed(app: Context): Set<Int> =
        manager(app)?.let { m -> PROVIDERS.flatMap { m.getAppWidgetIds(ComponentName(app, it)).toList() } }?.toSet().orEmpty()

    /** True when a new picture went to the launcher. */
    internal fun draw(app: Context, force: Boolean = false, now: LocalDateTime = LocalDateTime.now()): Boolean {
        val ids = placed(app)
        if (ids.isEmpty()) { drawn = null; return false }
        val paired = WatchNames.paired(app)
        val watch = HomeWidgetWatch.chosen(app, paired)?.id ?: opened(app)
        val (values, oldAt) = read(app, watch, now)
        val content = values.copy(name = paired.takeIf { it.size > 1 }?.firstOrNull { it.id == watch }?.name)
        nextDay(app, oldAt)
        val words = AppLanguage.wrap(app)
        val phoneDark = app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val next = Drawn(content, WidgetLook.of(AppTheme.choice.value, phoneDark), words.resources.configuration.locales[0].toLanguageTag(), AppClock.hour24(app), ids)
        if (!force && next == drawn) return false
        val views = WidgetViews(words, content, next.look, TodayOpen.pending(app), next.hour24)
        val manager = manager(app) ?: return false
        if (Build.VERSION.SDK_INT >= 31) manager.updateAppWidget(ids.toIntArray(), views.everySize())
        else ids.forEach { manager.updateAppWidget(it, bySize(views, manager.getAppWidgetOptions(it))) }
        drawn = next
        return true
    }

    /** Before Android 12 the size is the app's to pick, upright and on its side. */
    private fun bySize(views: WidgetViews, o: Bundle): RemoteViews {
        fun size(width: String, height: String) = WidgetSize.of(o.getInt(width), o.getInt(height))
        return RemoteViews(
            views.of(size(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)),
            views.of(size(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)),
        )
    }

    /** The watch Today shows: the opened one, else the one the app would open, else the last one connected. */
    private fun opened(app: Context): String =
        (OpenedWatch.address.value ?: runCatching { OpenedWatch.startPick(OpenedWatch.last(), OpenedWatch.paired(), OpenedWatch.supported) }.getOrNull())
            ?.let(WatchIds::of) ?: CurrentWatch.keyOrLast(app)

    /** What is stored of [watch], and when the clock alone makes it old. */
    private fun read(app: Context, watch: String, now: LocalDateTime): Pair<WidgetContent, LocalDateTime?> {
        if (watch.isBlank()) return WidgetContent() to null
        val today = now.toLocalDate()
        val nightDay = TodayModel.nightDay(today, now)
        val dao = HistoryDb.forWatch(app, watch).dao()
        // Only these two can be last night.
        val nights = setOf(nightDay, today).mapNotNull { dao.night(it.toString()) }
        val readiness = WidgetModel.lastNight(nights, now)?.takeIf { InsightsSettings(app).readiness }
            ?.let { InsightsDb.get(app).dao().readiness(it.date)?.resultFor(it) }
        val content = WidgetModel.of(WatchBattery.nowOf(app, watch), nights, readiness, dao.day(today.toString()), now,
            dao.hrSlotsOf(today.toString()), LastReadStore.recordedAt(app, watch))
        return content to WidgetModel.oldAt(content, nights, now)
    }

    /**
     * Yesterday's values go when their day is over: an alarm that does not wake the phone. A sleeping phone gets it when
     * it next wakes, by itself or in a hand. The same for a heart rate that goes grey: each new reading moves it, so it
     * comes once when the readings stop. One at a time, only while a value of a day shows.
     */
    private fun nextDay(app: Context, at: LocalDateTime?) {
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(app, 0, Intent(app, HomeWidgetProvider::class.java).setAction(HomeWidgetProvider.DAY_OVER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null) alarms.cancel(intent)
        else alarms.setWindow(AlarmManager.RTC, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), WINDOW_MS, intent)
    }

    /** The last one of its size was taken off the home screen. */
    internal fun gone(context: Context) {
        val app = context.applicationContext
        scope.launch {
            if (placed(app).isNotEmpty()) return@launch
            drawn = null
            nextDay(app, null)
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

/** Android's side of [HomeWidget]. Launchers keep this class name with each placed widget: never rename it. */
open class HomeWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DAY_OVER) answer(context, force = false) else super.onReceive(context, intent)
    }

    /** Placed, the phone restarted, the app updated. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = answer(context, force = true)

    /** Resized: from Android 12 on the launcher has every size already. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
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
    }
}

/** The same widget, offered two cells wide in the launcher's list. Never rename it either. */
class HomeWidgetSquareProvider : HomeWidgetProvider()
