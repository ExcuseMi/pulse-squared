// The app's one adapter over the library's calls: it overrides each single-watch call (deprecated there) and runs it on
// the watch's own link.
@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package io.github.excusemi.pulsesquared.data.repository

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.IGShockAPI
import org.avmedia.gshockapi.casio.NotificationSender
import org.avmedia.gshockapi.driver.AlarmSlot
import org.avmedia.gshockapi.driver.BoundWatch
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.Key
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.TimeSync
import org.avmedia.gshockapi.io.IO
import org.avmedia.gshockapi.model.Alarm
import org.avmedia.gshockapi.model.StepCounterData
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The library's calls, with the alarms, the time and the health data of a watch the library has a driver for (the
 * H5600 family) through that driver: the alarm slots are its data file's records (read, change only the slots, write,
 * read back, through the screens' own reads and checked write); the time sync, the time reads, the LifeLog, the
 * battery, the watch condition and the notification text are its keys on the link. The other families' protocol
 * drivers take the time, the time reads, the battery and the notification text the same way (each runs the library's
 * own call); everything else of theirs is the library's call as before.
 */
@Singleton
class GShockRepository @Inject constructor(
    private val api: GShockAPI,
    private val settings: WatchSettingsAccess,
) : IGShockAPI by api {
    /**
     * The watch the running work is for ([Watches.actingAddress]: the acting watch, else the opened one, else one watch
     * at a time the only one) bound to its driver, on its own link, when the driver has [key]; null for the link's own call.
     */
    private fun driverWith(key: Key<*>): BoundWatch? = runCatching { link()?.driver }.getOrNull()?.takeIf { it.has(key) }

    private fun <T> DriverResult<T>.orThrow(): T = when (this) {
        is DriverResult.Ok -> value
        is DriverResult.Failed -> throw IllegalStateException(message)
        is DriverResult.Unconfirmed -> throw IllegalStateException("$key: the watch did not confirm")
        is DriverResult.Unsupported -> throw IllegalStateException("$key: $reason")
    }

    /**
     * A call that names no watch goes to the opened watch's own link: outside one watch's work only while it has one
     * ([io.github.excusemi.pulsesquared.session.ScreenWatch]); else it fails and the screens show the opened watch's
     * stored values. Never another connected watch's values.
     */
    private fun shown() = io.github.excusemi.pulsesquared.session.ScreenWatch.require()

    override suspend fun getSettings(): org.avmedia.gshockapi.model.Settings { shown(); return on().getSettings() }
    override suspend fun getBasicSettings(): org.avmedia.gshockapi.model.Settings { shown(); return on().getBasicSettings() }
    override fun setSettings(settings: org.avmedia.gshockapi.model.Settings) { shown(); on().setSettings(settings) }
    override suspend fun getWatchTemperature(): Int { shown(); return on().getWatchTemperature() }
    override suspend fun getWatchName(): String { shown(); return on().getWatchName() }
    override suspend fun getTimer(): Int { shown(); return on().getTimer() }
    override fun setTimer(timerValue: Int) { shown(); on().setTimer(timerValue) }
    override suspend fun getExerciseProfile(): org.avmedia.gshockapi.model.ExerciseProfile { shown(); return on().getExerciseProfile() }
    override fun setExerciseProfile(profile: org.avmedia.gshockapi.model.ExerciseProfile) { shown(); on().setExerciseProfile(profile) }

    // The single-watch calls the app makes inside one watch's work, each on that watch's own link ([link]).
    override suspend fun getEventsFromWatch(): ArrayList<org.avmedia.gshockapi.model.Event> { shown(); return on().getEventsFromWatch() }
    override suspend fun getScratchpadData(): ByteArray = on().getScratchpadData()
    override suspend fun setScratchpadData(data: ByteArray) { on().setScratchpadData(data) }
    override fun isScratchpadReset(): Boolean = link()?.isScratchpadReset() ?: false
    override suspend fun getAppInfo(): String = on().getAppInfo()
    override fun supportsAppNotifications(): Boolean = link()?.supportsAppNotifications() ?: false

    /**
     * Whether the watch the running work is for is connected ([Watches.actingAddress]: inside one watch's work that
     * watch, else the opened one, else the one watch with a link); false without one.
     */
    override fun isConnected(): Boolean {
        val address = Watches.actingAddress() ?: return false
        return api.isConnectedTo(address)
    }

    override fun isConnectedTo(address: String): Boolean = api.isConnectedTo(address)

    // The rest of the per-watch calls, each on the watch's own link: the library's single-watch link is never reached.
    override suspend fun getPressedButton(): IO.WatchButton = on().getPressedButton()
    override fun isActionButtonPressed(): Boolean = link()?.isActionButtonPressed() ?: false
    override fun isAlwaysConnectedConnectionPressed(): Boolean = link()?.isAlwaysConnectedConnectionPressed() ?: false
    override fun isNormalButtonPressed(): Boolean = link()?.isNormalButtonPressed() ?: false
    override fun isAutoTimeStarted(): Boolean = link()?.isAutoTimeStarted() ?: false
    override fun isFindPhoneButtonPressed(): Boolean = link()?.isFindPhoneButtonPressed() ?: false
    override suspend fun getError(): String = on().getError()
    override suspend fun getDSTForWorldCities(cityNumber: Int): String { shown(); return on().getDSTForWorldCities(cityNumber) }
    override suspend fun getStepSummary(): Int = getStepCount(peek = false).currentDaySteps ?: 0
    override fun setAlarms(alarms: ArrayList<Alarm>) { shown(); on().setAlarms(alarms) }
    override suspend fun getEventFromWatch(eventNumber: Int): org.avmedia.gshockapi.model.Event { shown(); return on().getEventFromWatch(eventNumber) }
    override fun setEvents(events: ArrayList<org.avmedia.gshockapi.model.Event>) { shown(); on().setEvents(events) }
    override fun clearEvents() { shown(); on().clearEvents() }
    override suspend fun getWatchFaceItem(): org.avmedia.gshockapi.model.WatchFaceItem? { shown(); return on().getWatchFaceItem() }
    override suspend fun setWatchFaceItem(item: org.avmedia.gshockapi.model.WatchFaceItem): org.avmedia.gshockapi.model.WatchFaceItem? { shown(); return on().setWatchFaceItem(item) }
    override suspend fun getH5600WatchFaceNumber(): Int? { shown(); return on().getH5600WatchFaceNumber() }
    override suspend fun setH5600WatchFaceNumber(face: Int) { shown(); on().setH5600WatchFaceNumber(face) }
    override suspend fun getTimeAdjustment(): org.avmedia.gshockapi.io.TimeAdjustmentInfo { shown(); return on().getTimeAdjustment() }
    override fun sendAppNotification(notification: AppNotification) = on().sendAppNotification(notification)
    override suspend fun deleteAppNotification(id: Int): NotificationSender.Outcome = on().deleteAppNotification(id)
    override fun onNotificationSignals(onStart: () -> Unit, onLinkEnded: () -> Unit) = on().onNotificationSignals(onStart, onLinkEnded)
    override fun sendMessage(message: String) = on().sendMessage(message)
    override fun resetHand() = on().resetHand()

    /** The library's single-watch start: never used, every watch starts on its own link ([waitForConnection]). */
    override suspend fun init(): Boolean = false

    /** Connects the watch [deviceId] on its own link; another watch's connection never ends for it. */
    override suspend fun waitForConnection(deviceId: String?) {
        val address = deviceId?.takeIf { it.isNotBlank() } ?: return
        api.waitForConnection(address)
    }

    /** The library's single-watch connection ends (no watch of the app's): each watch is let go by its address. */
    override fun disconnect() = api.disconnect()

    override suspend fun getAlarms(): ArrayList<Alarm> {
        shown()
        val slots = settings.driverGet(Keys.ALARMS) ?: return on().getAlarms()
        if (slots is DriverResult.Failed) settings.keptBack(*ALARM_CODES)?.let { throw io.github.excusemi.pulsesquared.ui.watchhealth.ReadKeptBack(it) }
        return ArrayList(slots.orThrow().map { Alarm(it.hour, it.minute, it.enabled, it.hourlyChime, it.oneTime) })
    }

    /**
     * Writes [alarms] to the watch. Through the driver: true only when the watch kept them (read back). Else the library's
     * write, which is not confirmed (true, as before).
     */
    suspend fun writeAlarms(alarms: List<Alarm>): Boolean {
        shown()
        val slots = alarms.map { AlarmSlot(it.hour, it.minute, it.enabled, it.oneTime, it.hasHourlyChime) }
        val result = settings.driverSet(Keys.ALARMS, slots) ?: return true.also { on().setAlarms(ArrayList(alarms)) }
        when (result) {
            is DriverResult.Ok -> {}
            is DriverResult.Failed -> AppLog.log(LogSource.Watch, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the watch's alarms were not written: ${result.message}")
            else -> AppLog.log(LogSource.Watch, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the watch's alarms were not written: $result")
        }
        return result is DriverResult.Ok
    }

    /**
     * Runs [block] as the work of the watch [address]: the repository's calls inside it go to that watch's own link
     * ([link]), and the stores keyed by the running watch are its. Null when it has no link now.
     */
    /** [onWatch] for a page a person opened: its reads are the page's own ([io.github.excusemi.pulsesquared.utils.PageReads]). */
    suspend fun <T> onWatchForPage(address: String, block: suspend () -> T): T? = onWatch(address) { io.github.excusemi.pulsesquared.utils.PageReads.page(block) }

    suspend fun <T> onWatch(address: String, block: suspend () -> T): T? {
        if (address.isBlank() || api.watch(address) == null) return null
        return kotlinx.coroutines.withContext(io.github.excusemi.pulsesquared.watch.PerWatch.element(address)) { block() }
    }

    /**
     * The link of the watch the running work is for ([Watches.actingAddress]: the acting watch, else the opened one, else
     * the one watch with a link): every call of this repository goes to it. Null without one.
     */
    private fun link(): org.avmedia.gshockapi.WatchApi? = Watches.actingAddress()?.let { runCatching { api.watch(it) }.getOrNull() }

    /** [link], or a failure: no watch to call. */
    private fun on(): org.avmedia.gshockapi.WatchApi = link() ?: throw NoWatch()

    /** A call with no watch to go to (none connected, or the one it is for has no link now). */
    class NoWatch : IllegalStateException("No watch connected")

    /** The link of [address] (several watches: its own; null without one). */
    fun linkOf(address: String): org.avmedia.gshockapi.WatchApi? = runCatching { api.watch(address) }.getOrNull()

    /** Whether the watch [address] shows phone notifications (its own link, whichever watch is focused). */
    fun supportsAppNotifications(address: String): Boolean = runCatching { api.watch(address)?.supportsAppNotifications() == true }.getOrDefault(false)

    /** The sync watches (each connects on a link of its own, as every watch does). */
    var visitingWatches: (String) -> Boolean
        get() = api.visitingWatches
        set(value) { api.visitingWatches = value }

    /** Several watches at once in the library: always on (each watch on its own link). */
    var concurrentWatches: Boolean
        get() = api.concurrentWatches
        set(value) { api.concurrentWatches = value }

    /** True when the connected watch's driver has [key] (its code keys, on the link). */
    fun hasDriverKey(key: Key<*>): Boolean = driverWith(key) != null

    /** True when the alarms of the connected watch go through its driver ([writeAlarms] then says whether they were kept). */
    fun alarmsByDriver(): Boolean = settings.hasDriverKey(Keys.ALARMS)

    override suspend fun setTime(timeZone: String, timeMs: Long?, offsetFormSystemTime: Long?) {
        shown()
        val watch = driverWith(Keys.TIME) ?: return on().setTime(timeZone, timeMs, offsetFormSystemTime)
        watch.set(Keys.TIME, TimeSync(timeZone, timeMs, offsetFormSystemTime)).orThrow()
    }

    /** The LifeLog transfer (steps, heart rate, sleep; workouts first when the watch flags them): the driver's, or the library's. */
    override suspend fun getStepCount(peek: Boolean): StepCounterData {
        shown()
        val key = if (peek) Keys.LIFELOG_PEEK else Keys.LIFELOG
        val watch = on()
        val data = driverWith(key)?.get(key)?.orThrow() ?: watch.getStepCount(peek)
        val address = runCatching { watch.info.address }.getOrNull()?.ifBlank { null } ?: watch.key
        // Left for the next link (any caller, a tap too): that link reads at once; a busy watch's link is ended now. Not
        // for a watch in a measurement screen: it is read when it frees, and its link is never ended then (a new link
        // and its setup are more traffic, and the watch refuses connections while it measures).
        if (data.atNextLink != null && data.atNextLink != StepCounterData.NEXT_LINK_MEASURING) {
            val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
            io.github.excusemi.pulsesquared.session.BusyRelink.onLeft(
                address, key, io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: address,
                busy = data.atNextLink in setOf(StepCounterData.NEXT_LINK_BUSY, StepCounterData.NEXT_LINK_CLOSED) && !io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.measuring(key),
                why = data.atNextLink.orEmpty(),
            )
        }
        return data
    }

    /** Today's steps of a watch that counts them without a LifeLog (the ABL family), through its driver; null without one. */
    suspend fun getStepsToday(): Int? { shown(); return driverWith(Keys.STEPS_TODAY)?.get(Keys.STEPS_TODAY)?.orThrow() }

    override suspend fun getBatteryLevel(): Int = shown().let { driverWith(Keys.BATTERY)?.get(Keys.BATTERY)?.orThrow() ?: on().getBatteryLevel() }

    /**
     * The watch condition answer (0x28, code first) through the driver, waiting at most [timeoutMs]; null when the watch
     * has no driver with it or did not answer in time.
     */
    suspend fun watchCondition(timeoutMs: Long): ByteArray? {
        val watch = driverWith(Keys.CONDITION) ?: return null
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { watch.get(Keys.CONDITION) }?.let { (it as? DriverResult.Ok)?.value }
    }

    /**
     * A phone notification for the watch: through the driver's notification key (today's sender on the link) for a
     * watch with a driver, its outcome as before; else the library's call.
     */
    override suspend fun sendAppNotificationAndWait(notification: AppNotification): NotificationSender.Outcome =
        sendAppNotificationAndWait(notification, io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL_PATTERN)

    /** As [sendAppNotificationAndWait], the watch alerting with [pattern] (Normal: one buzz; the test notification picks one). */
    suspend fun sendAppNotificationAndWait(notification: AppNotification, pattern: io.github.excusemi.pulsesquared.notifications.BuzzPattern,
        dnd: io.github.excusemi.pulsesquared.notifications.DndWay = io.github.excusemi.pulsesquared.notifications.DndWay.APP): NotificationSender.Outcome =
        // Kept for the list of the watch it goes to (sent again after a new link) once the app has set that up; else sent as it is.
        Watches.actingAddress()?.let { io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(it) }?.send(notification, pattern, dnd)
            ?: sendNotificationNow(notification)

    /**
     * The send itself, nothing kept: [sendAppNotificationAndWait] and the notifications sent again go through here.
     * Notifications are not held while the watch is in a measurement or exercise screen: no evidence they disturb
     * one, and the official app sends them too.
     */
    suspend fun sendNotificationNow(notification: AppNotification): NotificationSender.Outcome {
        val watch = link()?.key
        return sendNow(notification).also { buzzed(it, notification, watch) }
    }

    private suspend fun sendNow(notification: AppNotification): NotificationSender.Outcome {
        val watch = driverWith(Keys.NOTIFICATION) ?: return on().sendAppNotificationAndWait(notification)
        return outcomeOf(watch.set(Keys.NOTIFICATION, notification)) ?: on().sendAppNotificationAndWait(notification)
    }

    /** The delete frame for the notification sent with [id]; [onlyIfSent] as [org.avmedia.gshockapi.WatchApi.deleteAppNotification]. */
    suspend fun deleteNotificationNow(id: Int, onlyIfSent: Boolean = false): NotificationSender.Outcome = on().deleteAppNotification(id, onlyIfSent)

    /** Several notifications in one go, nothing of another sender between them ([org.avmedia.gshockapi.WatchApi.notificationTurn]). */
    suspend fun notificationTurn(block: suspend (org.avmedia.gshockapi.NotificationTurn) -> Unit) {
        val watch = link()?.key
        on().notificationTurn { turn ->
            block(object : org.avmedia.gshockapi.NotificationTurn by turn {
                override suspend fun put(notification: AppNotification, deleteFirst: Boolean): NotificationSender.Outcome =
                    turn.put(notification, deleteFirst).also { buzzed(it, notification, watch) }
            })
        }
    }

    /** One that alerts and reached the watch is one buzz, for its Battery page (a count, nothing of the text), and may make it busy a moment. */
    private fun buzzed(out: NotificationSender.Outcome, n: AppNotification, watch: String?) {
        if (out != NotificationSender.Outcome.SENT || !n.alert) return
        io.github.excusemi.pulsesquared.battery.WatchUse.buzzed(watch)
        watch?.let { runCatching { io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.messaged(it) } }
    }

    /**
     * At the app's start, before any watch connects: the library per link (every watch, one at a time too, on a link
     * of its own with its driver), and every watch's own link for the code that names its watch ([Watches]).
     */
    fun installWatches() {
        api.concurrentWatches = true
        Watches.install(api)
    }

    companion object {
        /** The alarms' packets (the first alarm, the others), in the order they are read. */
        private val ALARM_CODES = intArrayOf(0x15, 0x16)

        /**
         * The sender's outcome of the driver's notification write; null when the driver did not take it (the library's
         * call then). A failure that is no outcome (the sender threw) is thrown again, as the library's call does.
         */
        fun outcomeOf(r: DriverResult<Unit>): NotificationSender.Outcome? = when (r) {
            is DriverResult.Ok -> NotificationSender.Outcome.SENT
            is DriverResult.Failed -> NotificationSender.Outcome.entries.firstOrNull { it.name == r.message } ?: throw IllegalStateException(r.message)
            is DriverResult.Unconfirmed -> NotificationSender.Outcome.WRITE_FAILED
            is DriverResult.Unsupported -> null
        }
    }

    override suspend fun getHomeTime(): String = shown().let {
        driverWith(Keys.HOME_TIME)?.get(Keys.HOME_TIME)?.orThrow() ?: on().getHomeTime()
    }

    override suspend fun getWorldCities(cityNumber: Int): String {
        shown()
        val key = Keys.worldCity(cityNumber)
        return driverWith(key)?.get(key)?.orThrow() ?: on().getWorldCities(cityNumber)
    }

    /**
     * Sets world time cities on the opened (or acting) watch through its driver: Unsupported where its driver has no such
     * write ([org.avmedia.gshockapi.driver.WorldCityWrite]); never another watch's.
     */
    suspend fun setWorldCities(cities: List<org.avmedia.gshockapi.driver.WorldCity>): DriverResult<Unit> {
        shown()
        return driverWith(Keys.WORLD_CITY_SET)?.set(Keys.WORLD_CITY_SET, cities)
            ?: DriverResult.Unsupported(Keys.WORLD_CITY_SET.id, "no driver with world cities")
    }

    override suspend fun getDSTWatchState(state: IO.DstState): String {
        shown()
        val key = Keys.dstWatchState(state.state)
        return driverWith(key)?.get(key)?.orThrow() ?: on().getDSTWatchState(state)
    }
}
