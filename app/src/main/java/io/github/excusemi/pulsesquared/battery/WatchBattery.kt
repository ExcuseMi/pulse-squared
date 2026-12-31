package io.github.excusemi.pulsesquared.battery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.res.Resources
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.FamilyBattery
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.WatchCondition
import org.avmedia.gshockapi.io.WatchDataTap
import timber.log.Timber

/** The watch battery as the screens show it: the last reading, its colour step and how long it lasts (null: no estimate). */
data class BatteryNow(
    val watch: String,
    val percent: Int,
    val atMs: Long,
    val life: BatteryLife? = null,
    /** How the watch charges, from its definition; null when the definition does not say. */
    val family: FamilyBattery? = null,
    /** How the watch charges by its model ([WatchCharging]); null when unknown. */
    val charging: ChargingInfo? = null,
    /** The watch gives its level in bars (the GMW-B5000 family: 5 bars kept as 20..100): shown as "about". */
    val coarse: Boolean = false,
    /** The H5600 family's 7-step scale ([BatteryScale]): shown as the watch shows it (High, 4 bars .. Low), never as a percent. */
    val steps: Boolean = false,
) {
    val level: BatteryLevel get() = BatteryLevel.of(percent, family?.low)
    val solarOnly: Boolean get() = family?.solarOnly == true || (family?.charging.isNullOrEmpty() && charging?.charging == Charging.SOLAR)
    /** The Battery page it gets: the level kept by light, or the drain. */
    val view: BatteryView get() = BatteryView.of(charging)
    /** Solar and cable: no days left, so "almost empty" goes by the level ([SoonEmptyAlert.byLevel]). */
    val byLevel: Boolean get() = charging?.charging == Charging.SOLAR_USB
    /** The line of "Watch battery low" ([LowBatteryAlert.lineOf]). */
    val lowLine: Int get() = LowBatteryAlert.lineOf(steps, family?.low)
    /** At or under [lowLine]: the card on Today asks to charge it. */
    val chargeNow: Boolean get() = percent <= lowLine
    /** [byLevel] at 1 bar or under. */
    val almostEmpty: Boolean get() = byLevel && percent <= SoonEmptyAlert.LEVEL_AT
}

/**
 * The battery of each watch for every screen: each read is recorded ([record]) into its history, the estimate
 * follows from it, and the first read that is almost empty posts one notification on its own channel when the person
 * turned that on ([SoonEmptyAlert]). "Watch battery low" ([LowBatteryAlert]) is a routine's trigger.
 */
object WatchBattery {
    internal const val ALERTED = "battery_alerted"
    internal const val SOON_ALERTED = "battery_soon_alerted"
    /** The watch's Bluetooth name, kept with its battery. */
    internal const val NAME = "battery_watch_name"
    /** The Battery page's "Notify when almost empty" (under two days left, or 1 bar): off unless it says "on". */
    const val SOON_SETTING = "battery_soon_notification"
    const val CHANNEL_ID = "watch_battery"
    /** Its own id: the evening check uses 1985 and 1986 (one never replaces or clears the other). */
    const val NOTIFICATION_ID = 1987

    /** Each watch's battery now, by its key: one watch's read never replaces another's. */
    private val _byWatch = MutableStateFlow<Map<String, BatteryNow>>(emptyMap())
    val byWatch: StateFlow<Map<String, BatteryNow>> = _byWatch.asStateFlow()

    /** The last battery set, of any watch. */
    private val _now = MutableStateFlow<BatteryNow?>(null)

    /** The last battery set, of any watch; a screen shows [byWatch] of the shown watch ([shown]). */
    val now: StateFlow<BatteryNow?> = _now.asStateFlow()

    /** The battery a screen shows: the shown watch's own; the last one when no other watch has one (one watch, or none shown). */
    fun shown(byWatch: Map<String, BatteryNow>, last: BatteryNow?): BatteryNow? =
        io.github.excusemi.pulsesquared.session.ScreenWatch.key().let { key -> byWatch[key] ?: last.takeIf { key.isBlank() || byWatch.keys.all { it == key } } }

    private fun set(now: BatteryNow) {
        // Atomic: two watches' reads at once (two IO threads) both stay.
        _byWatch.update { it + (now.watch to now) }
        _now.value = now
    }

    private fun history(context: Context) = BatteryHistoryStore(AppStores.watchStore(context))

    private fun days(context: Context) = BatteryDaysStore(AppStores.watchStore(context))

    /** The daily summaries of [watch], oldest first; built from the stored readings the first time. */
    fun days(context: Context, watch: String): List<BatteryDay> =
        if (watch.isBlank()) emptyList() else runCatching {
            val app = context.applicationContext
            days(app).daysOrBackfill(watch, history(app).readings(watch), BatteryScale.isH5600(nameOf(app, watch)))
        }.getOrDefault(emptyList())

    private fun family(context: Context, watchName: String): FamilyBattery? =
        runCatching { FamilyProfiles.family(FamilyProfiles.get(context), watchName)?.battery }.getOrNull()

    /**
     * The battery now. A watch that light keeps charged (solar, or solar and cable like the GBX-H5600) has no estimate:
     * its level follows light as much as use.
     */
    internal fun of(watch: String, readings: List<BatteryReading>, family: FamilyBattery?, nowMs: Long, charging: ChargingInfo? = null, coarse: Boolean = false, steps: Boolean = false): BatteryNow? =
        readings.lastOrNull()?.let { last ->
            val life = if (charging?.charging?.solar == true) null else BatteryEstimate.life(readings, nowMs, BatteryLevel.criticalAt(family?.low))
            BatteryNow(watch, last.percent, last.atMs, life, family, charging, coarse, steps)
        }

    /** A watch whose level comes in bars (the GMW-B5000 family's watch status). */
    private fun inBars(watchName: String): Boolean = runCatching { org.avmedia.gshockapi.io.GmwB5000.matches(watchName) }.getOrDefault(false)

    /** The watch's name as last recorded, for its charging when no read is at hand (the page, Remote help). */
    private fun rememberName(context: Context, watch: String, watchName: String) {
        if (watch.isBlank() || watchName.isBlank()) return
        val store = AppStores.watchStore(context)
        if (store.get(watch, NAME)?.value != watchName) store.put(watch, NAME, watchName)
    }

    /** The name kept for [watch] ([rememberName]); "" when none. */
    fun nameOf(context: Context, watch: String): String =
        if (watch.isBlank()) "" else runCatching { AppStores.watchStore(context.applicationContext).get(watch, NAME)?.value }.getOrNull().orEmpty()

    /** How [watch] charges: its kept name's family profile, else the model table ([WatchCharging]). */
    fun chargingOf(context: Context, watch: String): ChargingInfo? {
        val name = nameOf(context, watch).ifBlank { return null }
        return WatchCharging.of(name, family(context.applicationContext, name))
    }

    /** Remote help's part: which page [watch] gets, why, and (the level view) how its level stands. */
    fun viewState(context: Context, watch: String, nowMs: Long = System.currentTimeMillis()): Map<String, Any?> {
        val app = context.applicationContext
        val name = nameOf(app, watch)
        val family = name.takeIf { it.isNotBlank() }?.let { family(app, it) }
        val charging = name.takeIf { it.isNotBlank() }?.let { WatchCharging.of(it, family) }
        val view = BatteryView.of(charging)
        val status = if (view == BatteryView.LEVEL) SolarBattery.status(readings(app, watch), nowMs, SolarBattery.lowMark(family?.low)) else null
        return linkedMapOf(
            "name" to name.ifBlank { null },
            "charging" to charging?.charging?.name,
            "chargingSource" to charging?.source?.name,
            "chargingSure" to charging?.sure,
            "view" to view.name,
            "why" to BatteryView.why(charging),
            "solarStatus" to status?.name,
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: kotlinx.coroutines.Job? = null

    /**
     * At the app's start: every `0x28` of an H5600 family watch is recorded as it comes ([WatchDataTap.reads]), whatever
     * asked for it (a new session, the plugins' values after a health sync, a LifeLog read's setup) or the watch sent it
     * by itself. No read of its own.
     */
    fun install(context: Context) {
        val app = context.applicationContext
        // One listener: tests start the app many times in one process, and all of them at once took every thread.
        listener?.cancel()
        listener = scope.launch {
            runCatching { WatchDataTap.reads.collect { onRead(app, it) } }.onFailure { Timber.w(it, "Watch battery: reads stopped") }
        }
    }

    /**
     * The percent of a `0x28` frame; null for any other read, for the copies the library makes of the same frame (a
     * LifeLog read's "condition", a setting read's "setting") and for a level that is none (CHG says nothing about it). Pure.
     */
    fun percentOf(read: WatchDataTap.Read): Int? {
        if (read.kind != "answer" && read.kind != "notice") return null
        return WatchCondition.h5600BatteryStep(WatchCondition.batteryRaw(read.raw))?.takeIf { it >= BatteryScale.LOW }?.let(BatteryScale::percent)
    }

    /** Whether a `0x28` frame of an H5600 says CHG, which is no level. */
    fun isCharging(read: WatchDataTap.Read): Boolean =
        (read.kind == "answer" || read.kind == "notice") && WatchCondition.h5600BatteryStep(WatchCondition.batteryRaw(read.raw)) == 0

    /** The raw levels above the scale already logged, each once. */
    private val unknownLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    private fun logUnknown(read: WatchDataTap.Read) {
        val raw = WatchCondition.batteryRaw(read.raw)?.takeIf { it > WatchCondition.H5600_BATTERY_MAX } ?: return
        if (recordsItself(read.model) && unknownLogged.add(raw))
            AppLog.log(LogSource.App, "Watch battery: raw level $raw is not on the watch's scale (1 to ${WatchCondition.H5600_BATTERY_MAX}), not used")
    }

    internal fun onRead(context: Context, read: WatchDataTap.Read) {
        val address = read.watch.takeIf { it.isNotBlank() } ?: return
        val percent = percentOf(read)
        if (percent == null && !isCharging(read)) return logUnknown(read)
        val name = read.model.ifBlank { nameOf(context, WatchIds.of(address)) }
            .ifBlank { runCatching { LocalDataStorage.getDeviceName(context, address) }.getOrNull().orEmpty() }
        if (recordsItself(name)) { if (percent != null) record(context, address, percent, name) else recordCharging(context, address) }
    }

    /** The watch named so has its reads recorded as they come ([onRead]); another's are by the caller that read them. */
    private fun recordsItself(watchName: String): Boolean = BatteryScale.isH5600(watchName)

    /**
     * A level a caller asked the watch for: recorded, unless its `0x28` was already recorded as it came ([onRead]): one
     * read is one entry, and an answer the library had kept is no new read.
     */
    fun recordAsked(context: Context, address: String, percent: Int, watchName: String) {
        if (!recordsItself(watchName)) record(context, address, percent, watchName)
    }

    /** Held while a read goes into the history and its day. */
    private val adding = Any()

    /** The watch at [address] is charging: its use starts over ([BatteryRollup.charging]). No level, so no reading and nothing on screen. */
    private fun recordCharging(context: Context, address: String) {
        runCatching {
            val app = context.applicationContext
            val watch = WatchIds.of(address)
            synchronized(adding) { days(app).charging(watch, System.currentTimeMillis()) { history(app).readings(watch) } }
        }.onFailure { Timber.w(it, "Watch battery: charging not kept") }
    }

    /** A battery read of the watch at [address]: into its history, on screen, and the notification when it is almost empty. */
    fun record(context: Context, address: String, percent: Int, watchName: String) {
        if (percent !in 1..100) return
        runCatching {
            val app = context.applicationContext
            val watch = WatchIds.of(address)
            rememberName(app, watch, watchName)
            // One read at a time, its time taken inside: two at once each added the same level to the history they had read.
            val (nowMs, readings, kept) = synchronized(adding) {
                val at = System.currentTimeMillis()
                val after = history(app).add(watch, percent, at)
                val new = after.lastOrNull() == BatteryReading(at, percent)
                if (new) runCatching {
                    val step = days(app).add(watch, after.last(), after, BatteryScale.isH5600(watchName))
                    step?.closed?.let { AppLog.log(LogSource.App, "Battery day ${BatteryDaysStore.line(it)}") }
                }
                Triple(at, after, new)
            }
            if (kept) WatchUse.onBattery(app, watch, nowMs)
            val family = family(app, watchName)
            val now = of(watch, readings, family, nowMs, WatchCharging.of(watchName, family), inBars(watchName), BatteryScale.isH5600(watchName)) ?: return
            val first = _byWatch.value[watch] == null
            set(now)
            val store = AppStores.watchStore(app)
            val alerted = store.get(watch, ALERTED)?.value == "1"
            val step = LowBatteryAlert.step(alerted, percent, now.lowLine)
            if (step.alerted != alerted) store.put(watch, ALERTED, if (step.alerted) "1" else "0")
            val soonAlerted = store.get(watch, SOON_ALERTED)?.value == "1"
            val soon = if (now.byLevel) SoonEmptyAlert.byLevel(soonAlerted, percent) else SoonEmptyAlert.step(soonAlerted, now.life)
            if (soon.alerted != soonAlerted) store.put(watch, SOON_ALERTED, if (soon.alerted) "1" else "0")
            val soonFire = soon.fire && soonNotification(app)
            val at = BatteryScale.log(percent, now.steps)
            // This line is the health trigger "Watch battery low" (the same rule): a routine on it tells it, never the app itself.
            if (step.fire) AppLog.log(LogSource.App, "Watch battery at $at: low (line ${BatteryScale.log(now.lowLine, now.steps)}), the trigger Watch battery low fires (no notification of its own)")
            // Both at 1 bar on an H5600: the routine and this switch are each the person's choice.
            if (soonFire) AppLog.log(LogSource.App, "Watch battery at $at, " +
                (if (now.byLevel) "at 1 bar or under" else "under ${SoonEmptyAlert.UNDER_DAYS} days left") + ": low battery notification")
            if (soonFire) notifyLow(app, now)
            // Not for a level read again at once: the check already ran for that reading.
            if (kept || first) io.github.excusemi.pulsesquared.providers.builtin.health.HealthRunner.check(app, watch, "battery reading")
        }
    }

    @Volatile private var soonOn: Boolean? = null

    fun soonNotification(context: Context): Boolean =
        // Off until turned on.
        soonOn ?: runCatching { io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(context, SOON_SETTING) == "on" }.getOrDefault(false).also { soonOn = it }

    fun setSoonNotification(context: Context, on: Boolean) {
        soonOn = on
        runCatching { io.github.excusemi.pulsesquared.utils.LocalDataStorage.put(context, SOON_SETTING, if (on) "on" else "off") }
    }

    /** The stored readings of [watch] ([WatchIds.of]), oldest first: what the Battery page draws. */
    fun readings(context: Context, watch: String): List<BatteryReading> =
        if (watch.isBlank()) emptyList() else runCatching { history(context.applicationContext).readings(watch).sortedBy { it.atMs } }.getOrDefault(emptyList())

    /** The battery of [watch] ([WatchIds.of]) from its stored readings, without putting it on screen; null without readings. */
    fun nowOf(context: Context, watch: String, nowMs: Long = System.currentTimeMillis()): BatteryNow? =
        if (watch.isBlank()) null else runCatching {
            val app = context.applicationContext
            val name = nameOf(app, watch)
            val family = name.takeIf { it.isNotBlank() }?.let { family(app, it) }
            of(watch, readings(app, watch), family, nowMs, name.takeIf { it.isNotBlank() }?.let { WatchCharging.of(it, family) }, name.isNotBlank() && inBars(name), BatteryScale.isH5600(name))
        }.getOrNull()

    /** The stored battery of the watch at [address] on screen (a screen opened without a read). */
    fun load(context: Context, address: String, watchName: String) {
        if (address.isBlank()) return
        runCatching {
            val app = context.applicationContext
            val watch = WatchIds.of(address)
            if (_byWatch.value[watch] != null && _now.value?.watch == watch) return
            rememberName(app, watch, watchName)
            val family = family(app, watchName)
            of(watch, history(app).readings(watch), family, System.currentTimeMillis(), WatchCharging.of(watchName, family), inBars(watchName), BatteryScale.isH5600(watchName))?.let { set(it) }
        }
    }

    private fun notifyLow(context: Context, now: BatteryNow) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_watch_battery), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.channel_watch_battery_desc)
        })
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.let { PendingIntent.getActivity(context, 4, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(BatteryTexts.lowTitle(context.resources, now))
            .setContentText(BatteryTexts.lowNote(context.resources, now))
            .setStyle(NotificationCompat.BigTextStyle())
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }
}

/** The battery's words, the same on the screens and in the notification. */
object BatteryTexts {
    /** "about 12 days", "more than a week", "charging"; null without an estimate. */
    fun life(res: Resources, life: BatteryLife?): String? = when (life) {
        null -> null
        is BatteryLife.Days -> res.getQuantityString(R.plurals.battery_about_days, life.n, life.n)
        BatteryLife.MoreThanAWeek -> res.getString(R.string.battery_more_than_a_week)
        BatteryLife.Charging -> res.getString(R.string.battery_charging)
    }

    /** "83% · about 12 days" in one line (what a screen reader says for the top bar); the level alone without an estimate. */
    fun line(res: Resources, now: BatteryNow): String =
        level(res, now).let { p -> life(res, now.life)?.let { res.getString(R.string.battery_level_life, p, it) } ?: p }

    /** The level as a person reads it: "4 bars" on the H5600 family ([BatteryScale]), "60%", or "about 60%" for a watch that gives its level in bars. */
    fun level(res: Resources, now: BatteryNow): String = when {
        now.steps -> BatteryScale.label(res, now.percent)
        else -> res.getString(if (now.coarse) R.string.battery_percent_about else R.string.battery_percent, now.percent)
    }

    /** "empty around Wed 9 Dec": the day the projection reaches empty, written as the phone's locale writes a date. */
    fun emptyAround(res: Resources, emptyAtMs: Long, zone: java.time.ZoneId, locale: java.util.Locale): String {
        val date = java.time.Instant.ofEpochMilli(emptyAtMs).atZone(zone).format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH))
        return res.getString(R.string.battery_empty_around, date)
    }

    /** "Based on the last 9 days, without the days it was charging". */
    fun basis(res: Resources, basis: BatteryBasis): String =
        res.getQuantityString(if (basis.withoutCharging) R.plurals.battery_basis_without_charging else R.plurals.battery_basis, basis.days, basis.days)

    /** "about 3 days left" for the low battery texts; null without a count of days. */
    fun left(res: Resources, life: BatteryLife?): String? =
        (life as? BatteryLife.Days)?.let { res.getQuantityString(R.plurals.battery_left_days, it.n, it.n) }

    /**
     * "Charge your watch: 12%, about 3 days left" ("Charge your watch: Low" on an H5600); a watch that charges from light
     * only is put in the light. Without [level] (a card that shows the H5600's glyph): "Charge your watch", with the days left if known.
     */
    fun lowTitle(res: Resources, now: BatteryNow, level: Boolean = true): String {
        val left = left(res, now.life)
        if (!level) return when {
            left != null -> res.getString(if (now.solarOnly) R.string.battery_light else R.string.battery_charge, left)
            else -> res.getString(if (now.solarOnly) R.string.battery_light_now else R.string.battery_charge_now)
        }
        val level = if (now.steps) BatteryScale.label(res, now.percent) else res.getString(R.string.battery_percent, now.percent)
        return when {
            now.solarOnly && left != null -> res.getString(R.string.battery_light_left, level, left)
            now.solarOnly -> res.getString(R.string.battery_light, level)
            left != null -> res.getString(R.string.battery_charge_left, level, left)
            else -> res.getString(R.string.battery_charge, level)
        }
    }

    /** Why: an H5600 drops off Bluetooth at Low; another watch stops measuring; one that charges from light only is told how. */
    fun lowNote(res: Resources, now: BatteryNow): String = res.getString(when {
        now.steps -> R.string.battery_charge_note_low
        now.solarOnly -> R.string.battery_light_note
        else -> R.string.battery_charge_note
    })

    /**
     * "The battery was at 1 bar: it may be empty. Charge the watch.": why an H5600 whose link is [down] may be away, by
     * [now], its last reading (none comes without a link, so it is from before the drop). Null while the link is up or
     * only just being got back, and when the last level was higher.
     */
    fun downNote(res: Resources, down: Boolean, now: BatteryNow?): String? =
        now?.takeIf { down && it.steps && it.chargeNow }?.let { res.getString(R.string.link_battery_was_low, BatteryScale.label(res, it.percent)) }
}
