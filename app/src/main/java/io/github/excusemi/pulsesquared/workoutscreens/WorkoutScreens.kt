package io.github.excusemi.pulsesquared.workoutscreens

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.SettingsSeam
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.io.ActivityFaceCodec
import org.avmedia.gshockapi.io.ActivityItemCodec
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.ActivityScreenListCodec
import org.avmedia.gshockapi.io.SettingWriteResult

/**
 * The screens of a workout per activity on the DW-H5600 and GBX-H5600: which screens the watch shows during it (0x58 +
 * activity) and what measurement screens 1 to 3 show (0x4E + activity). The person's change of one activity waits in the
 * setting queue as one value ([queueId]) holding both, and goes out as whole frames as read, the screen list first,
 * each read back. Nothing is written by itself. Each read, write and read-back is one App log line. Checked on a
 * GBX-H5600.
 */
object WorkoutScreens {
    /** Changing the screens was checked on a watch; false: the page says it is not checked yet. */
    const val CHECKED = true

    private const val FAMILY = ActivityModels.H5600

    /** The activities with screens: the family's. */
    val ACTIVITIES: List<Int> get() = ActivityModels.offered(FAMILY)

    /** The id of [activity]'s screens in the setting queue ([io.github.excusemi.pulsesquared.catalog.SettingQueue.register]). */
    fun queueId(activity: Int): String = "workout_screens_%02x".format(activity)

    /** Every queue id ([queueId]) of the family's activities. */
    val QUEUE_IDS: Set<String> get() = ACTIVITIES.map(::queueId).toSet()

    /** Whether the watch [name] has the screens (its driver has the keys). */
    fun offered(name: String): Boolean = SettingsSeam.capabilities(name).let { Keys.WORKOUT_SCREENS.id in it && Keys.WORKOUT_SCREEN_ITEMS.id in it }

    /**
     * The watch's own order of [activity]'s screens: the fixed first one, then measurement screens 2 and 3, heart rate,
     * current time and almanac (the manual's order, as [ActivityModels.extraScreens]). A written list keeps this order.
     */
    fun order(activity: Int): List<Int> = listOf(ActivityScreenListCodec.first(activity)) + ActivityModels.extraScreens(FAMILY, activity)

    /** [list] in the [order] of [activity]; a screen outside it (kept as the watch had it) follows, as read. */
    fun ordered(activity: Int, list: List<Int>): List<Int> = order(activity).let { o -> o.filter { it in list } + list.filter { it !in o } }

    /** [list] with screen [code] on or off, in the [order]: a screen turned on goes to its own place, not to the end. */
    fun toggled(activity: Int, list: List<Int>, code: Int, on: Boolean): List<Int> =
        ordered(activity, ActivityScreenListCodec.show(activity, list, code, on))

    /** The interval timer has no measurement screens: its 0x4E is neither read nor written. */
    fun hasItems(activity: Int): Boolean = activity != ActivityItemCodec.INTERVAL_TIMER

    /** One activity's screens: the list ([screens], null when not known) and the items of screens 1 to 3 ([items], null when not known). */
    data class Screens(val screens: List<Int>?, val items: List<List<Int>>?) {
        /** Measurement screen [n] (1 to 3) is shown: always 1; 2 and 3 when the list has them, or when the list is not known. */
        fun measurementShown(n: Int): Boolean = n == 1 || screens == null || (ActivityScreenListCodec.MEASUREMENT_1 + n - 1) in screens
    }

    /** "S=01,02,05;I=01,02,00,06,03,00,04,05,00" for the queue; a part not known is left out. */
    fun encode(s: Screens): String = listOfNotNull(
        s.screens?.let { "S=" + it.joinToString(",") { c -> "%02X".format(c) } },
        s.items?.let { "I=" + it.flatten().joinToString(",") { c -> "%02X".format(c) } },
    ).joinToString(";")

    fun decode(text: String?): Screens? {
        if (text.isNullOrBlank()) return null
        var screens: List<Int>? = null
        var items: List<List<Int>>? = null
        for (part in text.split(";")) {
            val codes = part.substringAfter("=").split(",").map { it.trim().toIntOrNull(16) ?: return null }
            when (part.substringBefore("=")) {
                "S" -> screens = codes
                "I" -> items = codes.takeIf { it.size == 3 * ActivityFaceCodec.SCREENS }?.chunked(3) ?: return null
                else -> return null
            }
        }
        return Screens(screens, items).takeIf { it.screens != null || it.items != null }
    }

    /** Why [s] may not be written for [activity], null when it may: the codecs' rules and only items the activity offers (or kept as read in [was]). */
    fun refusal(activity: Int, s: Screens, was: Screens? = null): String? {
        s.screens?.let { list ->
            ActivityScreenListCodec.refusal(activity, list)?.let { return it }
            val allowed = ActivityModels.extraScreens(FAMILY, activity) + ActivityScreenListCodec.first(activity) + was?.screens.orEmpty()
            list.firstOrNull { it !in allowed }?.let { return "screen %02X not offered".format(it) }
        }
        val items = s.items ?: return null
        if (!hasItems(activity)) return "no measurement screens"
        if (items.size != ActivityFaceCodec.SCREENS || items.any { it.size != 3 }) return "not three screens of three items"
        val offered = ActivityModels.screenItems(FAMILY, activity)
        for (screen in items.indices) for (area in items[screen].indices) {
            val item = items[screen][area]
            val before = was?.items?.getOrNull(screen)?.getOrNull(area)
            if (item != before && item !in offered) return "item %02X not offered".format(item)
            if (screen == 0 && area == ActivityFaceCodec.MAIN && item == ActivityFaceCodec.EMPTY && before != item) return "screen 1 needs its main value"
        }
        return null
    }

    /** "screens 01 Measurement screen 1, 05 Heart rate; items 1: ...", for a log line. */
    fun describe(s: Screens): String = listOfNotNull(
        s.screens?.let { "screens " + ActivityScreenListCodec.describe(it) },
        s.items?.let { "items " + ActivityFaceCodec.describe(it) },
    ).joinToString("; ").ifEmpty { "nothing" }

    /** The last screens read from each watch per activity, with the time. */
    class Kept(private val store: WatchStore) {
        fun last(watch: String, activity: Int): Pair<Screens, Long>? =
            store.get(watch, name(activity))?.let { v -> decode(v.value)?.let { it to v.atMs } }

        /** What was read now; a part not read keeps its last value. */
        fun read(watch: String, activity: Int, read: Screens) {
            if (watch.isBlank()) return
            val before = last(watch, activity)?.first
            store.put(watch, name(activity), encode(Screens(read.screens ?: before?.screens, read.items ?: before?.items)))
        }

        private fun name(activity: Int) = "workout_screens.%02x.read".format(activity)
    }

    private fun log(text: String) = AppLog.log(LogSource.App, text)

    private fun address(): String = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address()

    private fun watchKey(): String = address().takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of)
        ?: io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    private fun name(activity: Int) = ActivityModels.name(FAMILY, activity)

    /** Reads [activity]'s screen list and items from the watch on its own link, keeps them ([Kept]) and logs them; null when nothing was read. */
    suspend fun read(context: Context, access: WatchSettingsAccess, activity: Int): Screens? {
        val key = watchKey()
        val read = context.appEntry().repository().onWatchForPage(address()) { readNow(access, activity) }
        if (read == null) {
            log("Workout screens: ${name(activity)}: not read (no answer) [$key]")
            return null
        }
        val (list, items) = read
        val parts = listOf(
            list?.let { "screens " + ActivityScreenListCodec.describe(it) } ?: "screen list not sent",
            if (!hasItems(activity)) "no measurement screens" else items?.let { "items " + ActivityFaceCodec.describe(it) } ?: "items not sent",
        )
        log("Workout screens: ${name(activity)}: on the watch ${parts.joinToString("; ")} [$key]")
        if (list == null && items == null) return null
        val s = Screens(list, items)
        runCatching { Kept(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)).read(key, activity, s) }
        return s
    }

    private suspend fun readNow(access: WatchSettingsAccess, activity: Int): Pair<List<Int>?, List<List<Int>>?> {
        val listFrame = access.readForActivity(ActivityScreenListCodec.CODE, activity)
        val list = listFrame?.let { ActivityScreenListCodec.parse(it, activity) }
        if (listFrame != null && list == null) log("Workout screens: 0x58 answer not understood by the app: ${ActivityScreenListCodec.hex(listFrame)}")
        val items = if (!hasItems(activity)) null else access.readForActivity(ActivityFaceCodec.CODE, activity)?.let { f ->
            if (ActivityFaceCodec.layoutOk(f, activity)) ActivityFaceCodec.parse(f, activity)?.take(ActivityFaceCodec.SCREENS)
            else null.also { log("Workout screens: 0x4E answer not understood by the app: ${ActivityScreenListCodec.hex(f)}") }
        }
        return list to items
    }

    /**
     * The waiting [value] of [activity] written now (the setting queue's value): the screen list (0x58), then the items
     * (0x4E), each the whole frame as read with only its own bytes changed and read back; a part equal to the watch's
     * is not written. Then read again and kept so the page shows what the watch kept. Waits while the watch asks not
     * to be changed; a failure of the link stays one, so the queue keeps the value for the next connection.
     */
    suspend fun writeQueued(context: Context, access: WatchSettingsAccess, activity: Int, value: Any): WriteOutcome {
        val wanted = decode(value as? String) ?: return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        val key = watchKey()
        val was = runCatching { Kept(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)).last(key, activity)?.first }.getOrNull()
        refusal(activity, wanted, was)?.let {
            AppLog.failure(LogSource.App, "Workout screens: ${name(activity)}: ${describe(wanted)} not taken: $it [$key]")
            return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        }
        if (runCatching { context.appEntry().catalog().queue.busyHolds(key) }.getOrDefault(false)) {
            log("Workout screens: ${name(activity)}: ${describe(wanted)} waits, the watch asks not to be changed [$key]")
            return WriteOutcome.Waiting
        }
        log("Workout screens: ${name(activity)}: writing ${describe(wanted)} [$key]")
        val r = context.appEntry().repository().onWatchForPage(address()) { write(access, activity, wanted) }
            ?: SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        val out = CatalogStore.outcome(r)
        val said = when (r) {
            SettingWriteResult.Done -> "written and read back"
            SettingWriteResult.Unchanged -> "already so on the watch"
            SettingWriteResult.Written -> "written, the read-back did not answer"
            SettingWriteResult.Unconfirmed -> "sent without write result"
            is SettingWriteResult.Failed -> "not written: ${r.message}"
        }
        if (out == WriteOutcome.Done) log("Workout screens: ${name(activity)}: ${describe(wanted)} $said [$key]")
        else AppLog.failure(LogSource.App, "Workout screens: ${name(activity)}: ${describe(wanted)} $said [$key]")
        // What the watch has now, whatever the write gave: the page shows it.
        val back = read(context, access, activity)
        val differs = back != null && ((wanted.screens != null && back.screens != null && back.screens != wanted.screens) ||
            (wanted.items != null && back.items != null && back.items != wanted.items))
        if (differs) {
            // A failed write has its one problem line already: what the watch kept is a note to it.
            if (out == WriteOutcome.Done) {
                AppLog.failure(LogSource.App, "Workout screens: ${name(activity)}: the watch kept ${describe(back!!)}, not ${describe(wanted)} [$key]")
                return WriteOutcome.Failed(SettingReasons.NOT_KEPT)
            }
            log("Workout screens: ${name(activity)}: the watch keeps ${describe(back!!)} [$key]")
        }
        return out
    }

    /** The screen list first, then the items, as the watch's own app sends them; stops at the first failure. */
    private suspend fun write(access: WatchSettingsAccess, activity: Int, s: Screens): SettingWriteResult {
        var result: SettingWriteResult = SettingWriteResult.Unchanged
        s.screens?.let { list ->
            val r = access.updateForActivity(ActivityScreenListCodec.CODE, activity, ActivityScreenListCodec.BYTES) { f ->
                ActivityScreenListCodec.encode(f, activity, list).also { out ->
                    log("Workout screens: 0x58 read ${ActivityScreenListCodec.hex(f)}; to write ${out?.let(ActivityScreenListCodec::hex) ?: "nothing (refused)"}")
                }
            }
            if (r is SettingWriteResult.Failed) return r
            result = r
        }
        s.items?.takeIf { hasItems(activity) }?.let { items ->
            val r = access.updateForActivity(ActivityFaceCodec.CODE, activity, ActivityFaceCodec.BYTES) { f ->
                ActivityFaceCodec.encode(f, activity, items).also { out ->
                    log("Workout screens: 0x4E read ${ActivityScreenListCodec.hex(f)}; to write ${out?.let(ActivityScreenListCodec::hex) ?: "nothing (refused)"}")
                }
            }
            // The weaker of the two answers stands: a failure, else one not read back, else written.
            if (r != SettingWriteResult.Unchanged && (result == SettingWriteResult.Unchanged || r != SettingWriteResult.Done)) result = r
        }
        return result
    }
}
