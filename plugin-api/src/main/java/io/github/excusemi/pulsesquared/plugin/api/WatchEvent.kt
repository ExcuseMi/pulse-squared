package io.github.excusemi.pulsesquared.plugin.api

import java.time.Instant

/**
 * What happened. The host sends the events of all watches from one place, in the order it saw them. More event types
 * may come in a compatible release, but never to a plugin built against an older [PluginApi.VERSION]: still, write
 * `else ->` in a `when`.
 */
sealed interface WatchEvent {
    /** The watch the event is about; null for an event of the app. */
    val watch: WatchId?

    /** [watch] is connected and set up. */
    data class Connected(override val watch: WatchId, val kind: ConnectionKind) : WatchEvent

    data class Disconnected(override val watch: WatchId) : WatchEvent

    /**
     * The host read values of [watch] ([PluginNeeds.values]). [values] is the whole last-known set after this read;
     * [readNow] the keys this read returned a value for (a value the watch did not give now keeps its older one). A
     * plugin that asked for no values still gets this event when another plugin asked, with the values it declared.
     */
    data class ValuesUpdated(
        override val watch: WatchId,
        val values: WatchValues,
        val cause: ValueCause,
        val readNow: Set<String> = values.values.keys,
    ) : WatchEvent {
        /** Only the values read now. */
        fun fresh(): Map<String, Any?> = values.values.filterKeys { it in readNow }
    }

    /**
     * A health log transfer of [watch] was stored; [range] is what it covered, [kinds] what it carried. Since 0.4.27
     * also a change of the food entries ([DataKind.Food] alone in [kinds], [range] the days it touched, [watch] the
     * watch the app shows): only to a plugin that reads [DataUse.FOOD].
     */
    data class HealthRead(override val watch: WatchId, val range: HistoryRange, val kinds: Set<DataKind<*>>) : WatchEvent

    /** A workout of [watch] was read and stored (also one read again: same [WorkoutRecord.id]). */
    data class WorkoutStored(override val watch: WatchId, val workout: WorkoutRecord) : WatchEvent

    /** The watch's button asked the app to run its actions (only to plugins with [PluginNeeds.buttonPress]). */
    data class ButtonPressed(override val watch: WatchId, val at: Instant) : WatchEvent

    /** A setting of [watch] changed (written by the app or a plugin); [key] is the [SettingInfo.key]. */
    data class SettingChanged(override val watch: WatchId, val key: String, val value: Any?) : WatchEvent

    /** The app's background link service started. Likely to go once the in-repo Home Assistant plugin moves out. */
    data object BackgroundStarted : WatchEvent { override val watch: WatchId? get() = null }

    /** The background link service ended (the app may be stopped soon). Likely to go, as [BackgroundStarted]. */
    data object BackgroundStopped : WatchEvent { override val watch: WatchId? get() = null }

    /** [watch] was removed from the app; its [PluginHost.storage] (watch) is gone already. */
    data class WatchRemoved(override val watch: WatchId) : WatchEvent

    /**
     * The person deleted the data of [watch], a watch no longer paired (Watches > Removed watches). Delete what you
     * keep for it outside the app (a device in another system) and in your own store. Its [PluginHost.storage] (watch)
     * is still there while you handle this and goes right after; the host waits for you a short time. Paired again
     * later, it is a new watch. Since 0.4.25.
     */
    data class WatchForgotten(override val watch: WatchId) : WatchEvent

    /**
     * The host found that [from], listed for a short time as a watch of its own, is the earlier watch [watch] paired
     * again: what was stored under [from] joined [watch] (a value [watch] had stays). Drop what was made for [from].
     */
    data class WatchRePaired(val from: WatchId, override val watch: WatchId) : WatchEvent

    /**
     * Events for this plugin were dropped (its queue was full): read the state again ([PluginHost.context],
     * [PluginHost.history]). Sent in place of the first dropped event, never dropped itself.
     */
    data object EventsLost : WatchEvent { override val watch: WatchId? get() = null }

    /** The person answered a permission request ([PluginHost.requestPermissions]): [missing] is what is still not granted. */
    data class PermissionsChanged(val missing: Set<String>) : WatchEvent { override val watch: WatchId? get() = null }

    /** The periodic wake-up the plugin asked for ([PluginNeeds.wakeEveryMinutes]); also in a process started for it. */
    data object Wake : WatchEvent { override val watch: WatchId? get() = null }

    /**
     * An event of the activity log that the plugin's subscription ([PluginHost.subscribe]) matches and it may see.
     * Since 0.2.3. [snapshot] is always false since 0.3.3: the state on subscribing comes as [ContextSnapshot].
     */
    data class Logged(val event: EventRecord, val snapshot: Boolean = false) : WatchEvent { override val watch: WatchId? get() = event.watch }

    /**
     * The context the plugin may see ([PluginHost.context]), right after [PluginHost.subscribe] and after the person's
     * yes: the plugin builds its own copy from it, then keeps it with the [Logged] state events. Since 0.3.3; from then
     * on [Logged.snapshot] is always false (the state is no longer replayed as events).
     */
    data class ContextSnapshot(val context: EventContext) : WatchEvent { override val watch: WatchId? get() = null }

    /** The app's or the phone's language or region changed; [locale] is the new one ([PluginHost.locale]). Since 0.2.5. */
    data class LocaleChanged(val locale: PluginLocale) : WatchEvent { override val watch: WatchId? get() = null }

    /** A unit choice changed (the app's distance unit, the clock's 12/24 h). Since 0.2.5. */
    data class UnitsChanged(val locale: PluginLocale) : WatchEvent { override val watch: WatchId? get() = null }

    /** The phone's time zone changed. Since 0.2.5. */
    data class TimeZoneChanged(val locale: PluginLocale) : WatchEvent { override val watch: WatchId? get() = null }

    /**
     * A workout of [watch] started using the phone's GPS (also one that goes on after the app restarted the session).
     * Needs [DataUse.WORKOUT_LOCATION]. Since 0.4.26.
     */
    data class WorkoutStarted(override val watch: WatchId, val at: Instant) : WatchEvent

    /**
     * One position of the phone during the workout of [watch]: [time], WGS84 [latitude] and [longitude] in degrees,
     * [accuracyM] the horizontal accuracy in metres (null: not known). [paused]: the watch's workout is paused (the GPS
     * stays on; at most one every 10 s then); false: a position the app counted for the distance. Needs
     * [DataUse.WORKOUT_LOCATION]. Since 0.4.26.
     */
    data class WorkoutPosition(
        override val watch: WatchId,
        val time: Instant,
        val latitude: Double,
        val longitude: Double,
        val accuracyM: Double? = null,
        val paused: Boolean = false,
    ) : WatchEvent

    /** The phone's GPS for the workout of [watch] ended (the watch's stop, its saved workout, a time limit). Since 0.4.26. */
    data class WorkoutStopped(override val watch: WatchId, val at: Instant) : WatchEvent

    /** The person picked the exact model of [watch]; [model] is the new [PairedWatch.model]. Since 0.3.2. */
    data class ModelChanged(override val watch: WatchId, val model: String) : WatchEvent
}

/** Why values were read. */
enum class ValueCause {
    /** After a connection. */
    CONNECTION,
    HEALTH_READ,
    WORKOUT,
    /** With a watch button press. */
    BUTTON,
    /** A plugin asked ([WatchCommand.RefreshValues]) or a setting was written. */
    REQUEST,
    /** A full settings read. */
    SNAPSHOT,
}
