package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * What the drawing's LCD shows: the weekday in two letters ("SA"; drawn in three in the watch's weekday [language]), day and month, the time and its seconds. [hour] is as shown: 1 to 12 without a leading zero in the 12 hour
 * clock (the watch's way), 00 to 23 in the 24 hour clock. [pm]: an afternoon time in the 12 hour clock (the P mark).
 * [epochSec]: the moment itself, where the tide curve's "now" is.
 */
data class LcdTime(
    val weekday: String, val day: Int, val month: Int, val hour: Int, val minute: Int, val second: Int, val twelveHour: Boolean,
    val pm: Boolean = false, val epochSec: Long = 0L,
    /** The watch's weekday language ("english", "spanish", ...); null: English. */
    val language: String? = null,
) {
    /** The weekday in three letters, as the dot matrix screens write it ("SAT"), in the watch's weekday [language]. */
    val weekday3: String get() = weekday3(language)

    /**
     * [weekday] in three letters in [language] (the watch's Day of the week setting: "english", "spanish", ...);
     * English for Russian (the drawing has no Cyrillic letters) and an unknown one. Pure.
     */
    fun weekday3(language: String?): String {
        val i = WEEKDAY_ORDER.indexOf(weekday)
        val names = WEEKDAY3_IN[language?.lowercase()]
        return if (i >= 0 && names != null) names[i] else WEEKDAY3[weekday] ?: weekday
    }

    /** The same screen without its seconds: what changes once a minute. */
    fun minuteOnly(): LcdTime = copy(second = 0, epochSec = epochSec - epochSec.mod(60L))

    /** The four time digits; -1 is a blank (the 12 hour clock's leading zero). */
    fun timeDigits(): IntArray = intArrayOf(if (twelveHour && hour < 10) -1 else hour / 10, hour % 10, minute / 10, minute % 10)

    fun secondDigits(): IntArray = intArrayOf(second / 10, second % 10)

    /** Day, a dash, month: "25-2"; -1 is the dash. */
    fun dateDigits(): IntArray = (digitsOf(day) + intArrayOf(-1) + digitsOf(month))

    companion object {
        /** Saturday 25 February, 10:58:28: what previews and screenshots show. */
        val Sample = LcdTime("SA", 25, 2, 10, 58, 28, twelveHour = false)

        private val WEEKDAYS = mapOf(
            DayOfWeek.MONDAY to "MO", DayOfWeek.TUESDAY to "TU", DayOfWeek.WEDNESDAY to "WE", DayOfWeek.THURSDAY to "TH",
            DayOfWeek.FRIDAY to "FR", DayOfWeek.SATURDAY to "SA", DayOfWeek.SUNDAY to "SU",
        )

        private val WEEKDAY_ORDER = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

        /** Monday first, as the watch abbreviates them. */
        private val WEEKDAY3_IN = mapOf(
            "spanish" to listOf("LUN", "MAR", "MIE", "JUE", "VIE", "SAB", "DOM"),
            "french" to listOf("LUN", "MAR", "MER", "JEU", "VEN", "SAM", "DIM"),
            "german" to listOf("MON", "DIE", "MIT", "DON", "FRE", "SAM", "SON"),
            "italian" to listOf("LUN", "MAR", "MER", "GIO", "VEN", "SAB", "DOM"),
        )

        private val WEEKDAY3 = mapOf("MO" to "MON", "TU" to "TUE", "WE" to "WED", "TH" to "THU", "FR" to "FRI", "SA" to "SAT", "SU" to "SUN")

        fun of(t: LocalDateTime, twentyFour: Boolean, epochSec: Long = 0L): LcdTime {
            val hour = if (twentyFour) t.hour else (t.hour % 12).let { if (it == 0) 12 else it }
            return LcdTime(WEEKDAYS.getValue(t.dayOfWeek), t.dayOfMonth, t.monthValue, hour, t.minute, t.second, twelveHour = !twentyFour,
                pm = !twentyFour && t.hour >= 12, epochSec = epochSec)
        }

        /** [clock]'s moment in its zone. */
        fun of(clock: Clock, twentyFour: Boolean): LcdTime = of(LocalDateTime.now(clock), twentyFour, clock.millis() / 1000L)

        private fun digitsOf(n: Int): IntArray = if (n < 10) intArrayOf(n) else intArrayOf(n / 10, n % 10)
    }
}

/**
 * The phone's clock in the zone the phone has now: [Clock.systemDefaultZone] keeps the zone of the moment it was made,
 * so a drawing made before a trip would stay in the old zone (review 12-18 slice 13 M3).
 */
object PhoneClock : Clock() {
    override fun getZone(): java.time.ZoneId = java.time.ZoneId.systemDefault()
    override fun withZone(zone: java.time.ZoneId): Clock = Clock.system(zone)
    override fun instant(): java.time.Instant = java.time.Instant.now()
    override fun millis(): Long = System.currentTimeMillis()
}

/** The weekday language the LCD shows: the watch's, as last read (either of its two settings); null when never read. */
internal object LcdLanguage {
    /** A test seam; the app reads the kept values. */
    @Volatile var read: (android.content.Context) -> String? = { context ->
        (io.github.excusemi.pulsesquared.catalog.KeptSetting.value(context, "weekday_language")
            ?: io.github.excusemi.pulsesquared.catalog.KeptSetting.value(context, "classic_language"))?.toString()
    }
}

/**
 * The clock the LCD of a large drawing reads. Null (the default: previews, screenshots, tests) shows [LcdTime.Sample],
 * still; the app provides the phone's clock, and a test may provide a fixed one.
 */
val LocalLcdClock = staticCompositionLocalOf<Clock?> { null }

/**
 * The LCD's time from [LocalLcdClock] in the app's 12 or 24 hour setting (Settings > Clock). [ticking]: it moves every second while the
 * drawing is on screen and the app is started (no work in the background); else read once.
 */
@Composable
fun rememberLcdTime(ticking: Boolean): LcdTime {
    val clock = LocalLcdClock.current
    if (clock == null || LocalInspectionMode.current) return LcdTime.Sample
    val context = androidx.compose.ui.platform.LocalContext.current
    // The weekday in the watch's own language, as last read (either of its two settings); English when never read.
    // Again for another opened watch and on each change of the kept values (a new language shows at once).
    val opened by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    val kept by io.github.excusemi.pulsesquared.watchkept.KeptChanges.version.collectAsState()
    // Read off the composition (the kept values are a store read), on IO; the last one stays while it reads.
    val language by androidx.compose.runtime.produceState<String?>(null, context, opened, kept) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { LcdLanguage.read(context.applicationContext) }.getOrNull() }
    }
    val twentyFour = io.github.excusemi.pulsesquared.i18n.hour24()
    var now by remember(clock, twentyFour) { mutableStateOf(LcdTime.of(clock, twentyFour)) }
    if (ticking) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(clock, twentyFour, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    now = LcdTime.of(clock, twentyFour)
                    // To the next whole second, so the seconds change with the phone's.
                    delay(1000L - clock.millis() % 1000L)
                }
            }
        }
    }
    return now.copy(language = language)
}
