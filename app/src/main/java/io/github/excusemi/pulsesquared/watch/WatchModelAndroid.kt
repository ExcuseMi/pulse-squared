package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [WatchModels] with the app's stores and definitions; [changes] ticks after each pick, for the screens. */
object WatchModelAndroid {
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    private fun store(context: Context) = WatchModelStore(AppStores.watchStore(context))

    fun of(context: Context, watch: String, bleName: String): WatchModel =
        WatchModels.resolve(runCatching { FamilyProfiles.get(context) }.getOrDefault(emptyList()), bleName, store(context).chosen(watch))

    /**
     * The person picked [code] (null: "not listed") for [watch]: stored, logged as [EventKind.WATCH_MODEL_CHANGED]
     * (actor USER), and the new model returned for the plugins' [io.github.excusemi.pulsesquared.plugin.api.WatchEvent.ModelChanged].
     */
    fun choose(context: Context, watch: String, bleName: String, code: String?): WatchModel {
        store(context).choose(watch, code)
        val model = of(context, watch, bleName)
        val fields = linkedMapOf(EventText.MODEL to EventField(model.name))
        model.variant?.let { fields[EventText.VARIANT] = EventField(it.code) }
        Events.emit(EventKind.WATCH_MODEL_CHANGED, Actor.user(), fields, watch = watch)
        _changes.value++
        return model
    }
}
