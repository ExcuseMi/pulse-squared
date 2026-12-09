package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingStore
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules
import io.github.excusemi.pulsesquared.watchbutton.WatchButton

/**
 * What an import changed, to put back: each store key as it was before (null: there was none), and the places as
 * they were (null: not changed). [done] the changes applied, [routines] the ids of the routines made.
 */
data class SetupUndo(val keys: Map<String, String?>, val places: List<Place>?, val done: List<SetupChange>, val routines: List<String>, val watch: String?)

/**
 * Applies a plan's ticked changes to the app's stores, all or none: a failure puts back what was written. Each
 * change goes into the store the app's own pages keep it in. Android-free.
 */
class SetupApply(private val kv: KeyValueStore, private val places: PhonePlaces) {

    fun apply(plan: SetupPlan, selected: Set<Int>): SetupUndo {
        val todo = plan.changes.filter { it.id in selected }
        val rec = Recording(kv)
        val store = WatchStore(rec)
        val placesBefore = if (todo.any { it is SetupChange.PlaceChange }) places.all() else null
        val made = mutableListOf<String>()
        try {
            todo.forEach { c ->
                when (c) {
                    is SetupChange.PlaceChange -> place(c.place, c.isNew)
                    is SetupChange.Routine -> made += routine(store, c)
                    is SetupChange.WatchSettings -> watchSettings(store, plan.watch!!, c)
                    is SetupChange.WatchButton -> button(store, plan.watch!!, c)
                    is SetupChange.AlertPatterns -> io.github.excusemi.pulsesquared.notifications.BuzzPatterns(rec).let { b ->
                        c.dnd.forEach { (id, to) -> b.setDnd(id, to) }
                        c.vibrateOnly?.let(b::setVibrateOnlyInDnd)
                    }
                }
            }
        } catch (t: Throwable) {
            undo(SetupUndo(rec.before, placesBefore, emptyList(), emptyList(), plan.watch))
            throw t
        }
        return SetupUndo(rec.before.toMap(), placesBefore, todo, made, plan.watch)
    }

    /** Puts back what [u] holds. */
    fun undo(u: SetupUndo) {
        kv.putAll(u.keys)
        u.places?.let(places::restore)
    }

    private fun place(p: Place, isNew: Boolean) {
        when {
            p.id == PhonePlaces.HOME_ID -> places.setHome(p.lat, p.lon, p.radiusM)
            isNew -> places.addArea(p.name, p.lat, p.lon, p.radiusM, p.id)
            else -> places.update(p)
        }
    }

    private fun routine(store: WatchStore, c: SetupChange.Routine): String {
        val b = BindingStore(store)
        val id = b.newId()
        b.put(c.binding.copy(id = id))
        c.rule?.let { WhenStore(store).saveChoice(SourceStore.ALL, WhenFeature.BINDING, WhenChoice(on = true, custom = it), Binding.scopeOf(id)) }
        return id
    }

    private fun watchSettings(store: WatchStore, watch: String, c: SetupChange.WatchSettings) {
        val st = WhileStore(store)
        st.put(watch, c.routine.copy(id = c.replaces ?: st.newId(watch)))
    }

    private fun button(store: WatchStore, watch: String, c: SetupChange.WatchButton) {
        val now = ButtonPlan.decode(store.get(watch, WatchButton.KEY)?.value)
        val plan = if (c.replace) ButtonPlan(c.steps, now.removed) else ButtonPlan((now.steps + c.steps).distinct(), now.removed)
        store.put(watch, WatchButton.KEY, plan.encode())
        val rules = WhenStore(store)
        c.rules.forEach { (step, rule) -> rules.saveChoice(watch, WhenFeature.BUTTON_STEP, WhenChoice(on = true, custom = rule), ButtonStepRules.scopeOf(step)) }
    }

    /** The store with each key's value of before kept at its first write. */
    private class Recording(private val kv: KeyValueStore) : KeyValueStore {
        val before = LinkedHashMap<String, String?>()
        private fun keep(key: String) { if (key !in before) before[key] = kv.get(key) }
        override fun get(key: String) = kv.get(key)
        override fun put(key: String, value: String) { keep(key); kv.put(key, value) }
        override fun delete(key: String) { keep(key); kv.delete(key) }
        override fun keys() = kv.keys()
        override fun putAll(values: Map<String, String?>) { values.keys.forEach(::keep); kv.putAll(values) }
    }
}
