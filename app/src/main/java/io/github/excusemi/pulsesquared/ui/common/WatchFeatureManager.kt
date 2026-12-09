package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.watchvalues.WatchCaps
import org.avmedia.gshockapi.driver.Keys
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

interface IWatchFeatureManager {
    fun isFeatureSupported(featureId: String): Boolean
    fun isCardSupported(cardId: String): Boolean
    fun getString(featureId: String): String?
    fun getWatchName(): String
    fun getAlarmCount(): Int
}

@Singleton
class WatchFeatureManager @Inject constructor(
    sessionManager: SessionManager
) : IWatchFeatureManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val refreshCounter = mutableIntStateOf(0)

    init {
        // Each watch's info is filled in on its link as the watch reports itself. Bump the counter
        // whenever the session learns the watch name or finishes setup so observers re-read it.
        scope.launch {
            sessionManager.sessionState
                .map { it.watch.name to it.isSetupComplete }
                .distinctUntilChanged()
                .collect { refreshCounter.intValue++ }
        }
    }

    /** The info of the watch the screens show or the running code is for (its own link); null without one. */
    private fun w(): org.avmedia.gshockapi.LinkWatchInfo? = io.github.excusemi.pulsesquared.data.repository.Watches.current()

    // To support a new model feature: add one line here. What a watch's driver knows comes from the driver
    // (WatchCaps), the model table for any other watch.
    private val featureMap = mapOf(
        "locale.date_format" to { w()?.hasDateFormat == true },
        "locale.time_format" to { w()?.hasTimeFormat == true },
        "locale.week_language" to { w()?.weekLanguageSupported == true },
        "settings.power_saving" to { w()?.hasPowerSavingMode == true },
        "settings.multiple_fonts" to { w()?.hasMultipleFonts == true },
        "light.auto_light" to { WatchCaps.has(Keys.AUTO_LIGHT) { w()?.hasAutoLight == true } },
        "light.duration" to { WatchCaps.has(Keys.LIGHT_DURATION) { w()?.hasLight == true } },
        "operation_tone.sound" to { w()?.hasOperationTone == true },
        "operation_tone.vibrate" to { w()?.vibrate == true },
        "time.battery" to { WatchCaps.has(Keys.BATTERY) { w()?.hasBatteryLevel == true } },
        "time.world_cities" to { WatchCaps.has(Keys.worldCity(0)) { w()?.hasWorldCities == true } },
        "time.home_time" to { WatchCaps.has(Keys.HOME_TIME) { w()?.hasHomeTime == true } },
        "time.temperature" to { w()?.hasTemperature == true },
        "actions.find_phone" to { w()?.findButtonUserDefined == true },
        "actions.reminders" to { w()?.hasReminders == true },
        "time.step_counter" to { WatchCaps.has(Keys.STEPS_TODAY) { w()?.hasStepCounter == true } },
        // With a driver the hourly signal is a coded setting of its own (hourly_signal), never part of the alarms.
        "alarms.chime" to { !WatchCaps.hasDriver() && w()?.chimeInSettings == true },
        "time_adjustment.supported" to { w()?.hasTimeAdjustment == true },
        "time_adjustment.always_connected" to { w()?.alwaysConnected == true },
        "time_adjustment.minutes" to { w()?.hasTimeAdjustmentMinutes == true },
        "time.timer" to { w()?.hasTimer == true },
        "alarms" to { WatchCaps.has(Keys.ALARMS) { (w()?.alarmCount ?: 0) > 0 } },
        "actions.configurable" to { w()?.hasScratchpad == true },
        "settings.watch_settings" to { w()?.hasWatchSettings == true }
    )

    // To support a new model string field: add one line here.
    private val stringMap = mapOf(
        "light.short_duration" to { w()?.shortLightDuration },
        "light.long_duration" to { w()?.longLightDuration }
    )

    // To group features under one card: add/extend one line here.
    // A cardId with no entry (or an empty list) falls back to "always supported" —
    // see isCardSupported below.
    private val cardGroups = mapOf(
        "locale_card" to listOf("locale.date_format", "locale.time_format", "locale.week_language"),
        "power_saving_card" to listOf("settings.power_saving"),
        "font_card" to listOf("settings.multiple_fonts"),
        "light_card" to listOf("light.auto_light", "light.duration"),
        "operation_tone_card" to listOf("operation_tone.sound", "operation_tone.vibrate"),
        "step_counter_card" to listOf("time.step_counter"),
        "time_adjustment_card" to listOf("time_adjustment.supported", "time_adjustment.always_connected"),
        "home_time_card" to listOf("time.home_time"),
        "battery_temperature_card" to listOf("time.battery", "time.temperature")
    )

    override fun isFeatureSupported(featureId: String): Boolean {
        refreshCounter.intValue // Observe for recomposition
        // Several watches: the opened watch is away: its own model's features, never the connected watch's.
        away()?.let { (name, kept) -> return awayFeature(featureId, name, kept) }

        // If it's a card group, delegate to isCardSupported to ensure entire card hides
        if (cardGroups.containsKey(featureId)) {
            return isCardSupported(featureId)
        }

        val lookup = featureMap[featureId]
        if (lookup == null) {
            Timber.w("isFeatureSupported: unknown featureId '$featureId' — defaulting to supported=true")
        }
        val supported = lookup?.invoke() ?: true
        Timber.d("isFeatureSupported: id=$featureId, supported=$supported (Watch: ${w()?.model})")
        return supported
    }

    override fun isCardSupported(cardId: String): Boolean {
        refreshCounter.intValue // Observe for recomposition
        val features = cardGroups[cardId]
        if (features == null) {
            Timber.w("isCardSupported: unknown cardId '$cardId' — defaulting to supported=true")
            return true
        }
        val supported = features.any { isFeatureSupported(it) }
        Timber.d("isCardSupported: id=$cardId, supported=$supported")
        return supported
    }

    override fun getString(featureId: String): String? {
        refreshCounter.intValue // Observe for recomposition
        away()?.let { (_, kept) ->
            return when (featureId) {
                "light.short_duration" -> kept["shortLightDuration"]
                "light.long_duration" -> kept["longLightDuration"]
                else -> null
            }
        }
        val lookup = stringMap[featureId]
        if (lookup == null) {
            Timber.w("getString: unknown featureId '$featureId'")
        }
        return lookup?.invoke()
    }

    override fun getWatchName(): String {
        refreshCounter.intValue // Observe for recomposition
        away()?.let { (name, _) -> return name }
        return w()?.name.orEmpty()
    }

    override fun getAlarmCount(): Int {
        refreshCounter.intValue // Observe for recomposition
        away()?.let { (name, kept) -> return WatchCaps.alarmCount(name) { kept["alarmCount"]?.toIntOrNull() ?: 0 } }
        return WatchCaps.alarmCount { w()?.alarmCount ?: 0 }
    }

    /**
     * The opened watch when it is away (several watches, without a link of its own now): its name and what was kept of
     * its model ([io.github.excusemi.pulsesquared.watchvalues.ModelCaps]); null when the screens' watch is live.
     */
    private fun away(): Pair<String, Map<String, String>>? {
        // Inside one watch's work: that watch's own link ([w]), never the one opened on screen.
        if (io.github.excusemi.pulsesquared.watch.PerWatch.acting() != null) return null
        val opened = io.github.excusemi.pulsesquared.session.ScreenWatch.opened() ?: return null
        // Its own link's model while it has one (the library gives each watch its own link), else what was kept of it.
        io.github.excusemi.pulsesquared.data.repository.Watches.of(opened)?.info?.let { live ->
            return live.name to (io.github.excusemi.pulsesquared.watchvalues.ModelCaps.flags(live.info) + ("name" to live.name))
        }
        if (io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return null
        val kept = runCatching { keptOf(io.github.excusemi.pulsesquared.watch.WatchIds.of(opened)) }.getOrDefault(emptyMap())
        val name = kept["name"].orEmpty().ifBlank { runCatching { nameOf(opened) }.getOrNull().orEmpty() }
        return name to kept
    }

    companion object {
        /** What was kept of a watch's model (by its key); set by the app. */
        @Volatile var keptOf: (watchKey: String) -> Map<String, String> = { emptyMap() }

        /** A watch's stored name (by its address); set by the app. */
        @Volatile var nameOf: (address: String) -> String = { "" }

        /**
         * A feature of a watch that is away, from its own model: its driver's capabilities by its [name], else what was
         * kept of it ([kept]); nothing known: off (no section of another watch shows). Pure apart from the driver table.
         */
        fun awayFeature(featureId: String, name: String, kept: Map<String, String>): Boolean {
            fun flag(n: String) = kept[n] == "1"
            fun cap(key: org.avmedia.gshockapi.driver.Key<*>, n: String) = WatchCaps.has(key, name) { flag(n) }
            return when (featureId) {
                "locale.date_format" -> flag("hasDateFormat")
                "locale.time_format" -> flag("hasTimeFormat")
                "locale.week_language" -> flag("weekLanguageSupported")
                "settings.power_saving" -> flag("hasPowerSavingMode")
                "settings.multiple_fonts" -> flag("hasMultipleFonts")
                "light.auto_light" -> cap(Keys.AUTO_LIGHT, "hasAutoLight")
                "light.duration" -> cap(Keys.LIGHT_DURATION, "hasLight")
                "operation_tone.sound" -> flag("hasOperationTone")
                "operation_tone.vibrate" -> flag("vibrate")
                "time.battery" -> cap(Keys.BATTERY, "hasBatteryLevel")
                "time.world_cities" -> cap(Keys.worldCity(0), "hasWorldCities")
                "time.home_time" -> cap(Keys.HOME_TIME, "hasHomeTime")
                "time.temperature" -> flag("hasTemperature")
                "actions.find_phone" -> flag("findButtonUserDefined")
                "actions.reminders" -> flag("hasReminders")
                "time.step_counter" -> cap(Keys.STEPS_TODAY, "hasStepCounter")
                "alarms.chime" -> !WatchCaps.hasDriver(name) && flag("chimeInSettings")
                "time_adjustment.supported" -> flag("hasTimeAdjustment")
                "time_adjustment.always_connected" -> flag("alwaysConnected")
                "time.timer" -> flag("hasTimer")
                "alarms" -> WatchCaps.has(Keys.ALARMS, name) { (kept["alarmCount"]?.toIntOrNull() ?: 0) > 0 }
                "actions.configurable" -> flag("hasScratchpad")
                else -> false
            }
        }
    }
}