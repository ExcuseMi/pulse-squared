package io.github.excusemi.pulsesquared.i18n

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Resources
import android.text.format.DateFormat
import androidx.core.os.ConfigurationCompat
import io.github.excusemi.pulsesquared.plugin.api.MeasurementSystem
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.TemperatureUnit
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.utils.AppUnits
import java.time.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The locale the plugins read ([PluginLocale]): the app's language choice, the phone's languages, region, time zone,
 * clock, week and units. [watch] sends the change events to the plugins when one of them changes.
 */
object AppLocale {
    /** Uses miles: US, Liberia, Myanmar; the United Kingdom has its own mix. */
    private val US_SYSTEM = setOf("US", "LR", "MM")

    @Volatile var current: PluginLocale = PluginLocale.DEFAULT
        internal set

    /** The locale now, from the phone and the app's own choices. */
    fun read(context: Context): PluginLocale {
        val phone = ConfigurationCompat.getLocales(Resources.getSystem().configuration)
        val phoneTags = (0 until phone.size()).mapNotNull { phone[it]?.toLanguageTag() }
        val app = AppLanguage.current(context)
        val first = phone[0] ?: Locale.getDefault()
        val region = first.country.takeIf { it.isNotEmpty() }
        return of(
            appLanguage = app, phoneTags = phoneTags, region = region, timeZone = TimeZone.getDefault().id,
            hour24 = io.github.excusemi.pulsesquared.utils.AppClock.hour24(context), firstDay = WeekFields.of(first).firstDayOfWeek, miles = AppUnits.miles.value,
            fahrenheit = io.github.excusemi.pulsesquared.utils.AppTemperature.fahrenheit(),
            kj = runCatching { io.github.excusemi.pulsesquared.utils.Energy.kilojoules(context) }.getOrDefault(false),
        )
    }

    /**
     * The locale of these parts: the app's language first, then the phone's list. [fahrenheit]: the app's temperature
     * unit; null: the region's. Pure.
     */
    fun of(appLanguage: String?, phoneTags: List<String>, region: String?, timeZone: String, hour24: Boolean, firstDay: DayOfWeek, miles: Boolean, fahrenheit: Boolean? = null, kj: Boolean = false) = PluginLocale(
        languageTags = (listOfNotNull(appLanguage) + phoneTags).distinct().ifEmpty { listOf("en") },
        appLanguage = appLanguage,
        region = region,
        timeZone = timeZone,
        hour24 = hour24,
        firstDayOfWeek = firstDay,
        measurementSystem = when (region) { in US_SYSTEM -> MeasurementSystem.US; "GB" -> MeasurementSystem.UK; else -> MeasurementSystem.METRIC },
        temperatureUnit = if (fahrenheit ?: (region in io.github.excusemi.pulsesquared.utils.AppTemperature.FAHRENHEIT_REGIONS)) TemperatureUnit.FAHRENHEIT else TemperatureUnit.CELSIUS,
        units = mapOf(PluginLocale.UNIT_DISTANCE to if (miles) "mi" else "km", PluginLocale.UNIT_ENERGY to if (kj) "kj" else "kcal"),
    )

    /** The events for a change from [old] to [new]: one per kind of change, none when nothing changed. Pure. */
    fun changes(old: PluginLocale, new: PluginLocale): List<WatchEvent> = buildList {
        if (old.languageTags != new.languageTags || old.appLanguage != new.appLanguage || old.region != new.region || old.firstDayOfWeek != new.firstDayOfWeek) {
            add(WatchEvent.LocaleChanged(new))
        }
        if (old.units != new.units || old.hour24 != new.hour24 || old.measurementSystem != new.measurementSystem || old.temperatureUnit != new.temperatureUnit) {
            add(WatchEvent.UnitsChanged(new))
        }
        if (old.timeZone != new.timeZone) add(WatchEvent.TimeZoneChanged(new))
    }

    /** Reads the locale again and gives [send] the events of what changed since the last read. */
    fun refresh(context: Context, send: (WatchEvent) -> Unit) {
        val now = runCatching { read(context) }.getOrNull() ?: return
        val old = current
        val events = synchronized(this) { changes(current, now).also { current = now } }
        // The routines' declarations (Ideas, kinds) are named in the app's language: named again (emu479b).
        if (old.languageTags != now.languageTags || old.appLanguage != now.appLanguage) io.github.excusemi.pulsesquared.routine.live.LiveRoutines.languageChanged()
        // The watch shows 12 or 24 hours as the phone does.
        if (old.hour24 != now.hour24) io.github.excusemi.pulsesquared.ui.settings.WatchClock.follow(context)
        // The context holds the locale as state: LOCALE_CHANGED, UNITS_CHANGED, TIMEZONE_CHANGED for what changed.
        runCatching { io.github.excusemi.pulsesquared.plugins.StateFacts.locale(now) }
        events.forEach(send)
        // The phone's clock, language or colours changed too, not only what the plugins hear of.
        io.github.excusemi.pulsesquared.widget.HomeWidget.poke(context)
    }

    /**
     * Keeps [current] up to date for the app's life: the phone's language and time zone (broadcasts), the clock and a
     * configuration change, the app's units (distance and temperature) and its own language ([AppLanguage.set] calls [refresh] too).
     */
    fun watch(context: Context, send: (WatchEvent) -> Unit) {
        val app = context.applicationContext
        current = runCatching { read(app) }.getOrDefault(PluginLocale.DEFAULT)
        // What changed while the app was not running is a change too (the context kept the last one).
        runCatching { io.github.excusemi.pulsesquared.plugins.StateFacts.locale(current) }
        sender = send
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = refresh(app, send)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_LOCALE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        runCatching { androidx.core.content.ContextCompat.registerReceiver(app, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED) }
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = refresh(app, send)
            @Deprecated("Deprecated in Java") override fun onLowMemory() {}
        })
        CoroutineScope(Dispatchers.Default).launch { AppUnits.miles.drop(1).collect { refresh(app, send) } }
        CoroutineScope(Dispatchers.Default).launch { io.github.excusemi.pulsesquared.utils.AppClock.choice.drop(1).collect { refresh(app, send) } }
        CoroutineScope(Dispatchers.Default).launch { io.github.excusemi.pulsesquared.utils.AppTemperature.choice.drop(1).collect { refresh(app, send) } }
    }

    @Volatile private var sender: ((WatchEvent) -> Unit)? = null

    /** After the app's own language changed. */
    fun languageSet(context: Context) { sender?.let { refresh(context.applicationContext, it) } }
}
