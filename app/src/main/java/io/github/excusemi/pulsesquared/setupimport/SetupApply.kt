package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * What an import changed, to put back: each store key as it was before (null: there was none), and the places as
 * they were (null: not changed). [done] the changes applied.
 */
data class SetupUndo(
    val keys: Map<String, String?>, val places: List<Place>?, val done: List<SetupChange>, val watch: String?,
    /** The routines as they were (null: not changed). */
    val routines: List<io.github.excusemi.pulsesquared.routine.model.Routine>? = null,
)

/**
 * Applies a plan's ticked changes to the app's stores, all or none: a failure puts back what was written. Each
 * change goes into the store the app's own pages keep it in. Android-free.
 */
class SetupApply(
    private val kv: KeyValueStore, private val places: PhonePlaces,
    private val routines: io.github.excusemi.pulsesquared.routine.store.RoutineStore? = null,
    /** A routine's sentence, kept as its summary while its provider is gone (the routine page's save does the same). */
    private val summarize: (io.github.excusemi.pulsesquared.routine.model.Routine) -> String? = { null },
) {

    fun apply(plan: SetupPlan, selected: Set<Int>): SetupUndo {
        val todo = plan.changes.filter { it.id in selected }
        val rec = Recording(kv)
        val store = WatchStore(rec)
        val placesBefore = if (todo.any { it is SetupChange.PlaceChange }) places.all() else null
        val routinesBefore = if (todo.any { it is SetupChange.RoutineChange }) routines?.all?.value else null
        try {
            todo.forEach { c ->
                when (c) {
                    is SetupChange.PlaceChange -> place(c.place, c.isNew)
                    is SetupChange.WatchSettings -> watchSettings(store, plan.watch!!, c)
                    is SetupChange.RoutineChange -> routines?.let { st ->
                        // A file without a summary: its sentence now, so a plugin not running yet still shows a name.
                        val r = c.routine.takeIf { it.summary.isNotBlank() } ?: c.routine.copy(summary = summarize(c.routine).orEmpty())
                        st.save(st.all.value.filter { it.id != c.replaces && it.id != r.id } + r)
                    }
                    is SetupChange.AlertPatterns -> io.github.excusemi.pulsesquared.notifications.BuzzPatterns(rec).let { b ->
                        c.dnd.forEach { (id, to) -> b.setDnd(id, to) }
                        c.vibrateOnly?.let(b::setVibrateOnlyInDnd)
                    }
                }
            }
        } catch (t: Throwable) {
            undo(SetupUndo(rec.before, placesBefore, todo, plan.watch, routinesBefore))
            throw t
        }
        return SetupUndo(rec.before.toMap(), placesBefore, todo, plan.watch, routinesBefore)
    }

    /**
     * Puts back what [u] holds. Of the routines only those the import touched go back as they were (gone when it added
     * them): one made or changed after the import stays.
     */
    fun undo(u: SetupUndo) {
        kv.putAll(u.keys)
        u.places?.let(places::restore)
        u.routines?.let { before -> routines?.let { st -> st.save(routinesUndone(st.all.value, before, u.done)) } }
    }

    companion object {
        /** [now] with the routines [done] touched (their ids and the ones they replaced) as they were in [before]. Pure. */
        fun routinesUndone(
            now: List<io.github.excusemi.pulsesquared.routine.model.Routine>, before: List<io.github.excusemi.pulsesquared.routine.model.Routine>, done: List<SetupChange>,
        ): List<io.github.excusemi.pulsesquared.routine.model.Routine> {
            val touched = done.filterIsInstance<SetupChange.RoutineChange>().flatMap { listOfNotNull(it.routine.id, it.replaces) }.toSet()
            val back = before.filter { it.id in touched }.associateBy { it.id }
            // In place where they still are; the ones the import replaced or that are gone come back at the end.
            val kept = now.filter { it.id !in touched || it.id in back }.map { back[it.id] ?: it }
            return kept + back.values.filter { b -> kept.none { it.id == b.id } }
        }
    }

    private fun place(p: Place, isNew: Boolean) {
        when {
            p.id == PhonePlaces.HOME_ID -> places.setHome(p.lat, p.lon, p.radiusM)
            isNew -> places.addArea(p.name, p.lat, p.lon, p.radiusM, p.id)
            else -> places.update(p)
        }
    }

    private fun watchSettings(store: WatchStore, watch: String, c: SetupChange.WatchSettings) {
        val st = WhileStore(store)
        // A new routine with a subject's settings (the watch sound) is that subject's own routine while it has none.
        val subject = SubjectRoutines.Subject.entries.firstOrNull { it.sets.toSet() == c.routine.sets.toSet() }?.id
            ?.takeIf { id -> st.all(watch).none { it.id == id } }
        st.put(watch, c.routine.copy(id = c.replaces ?: subject ?: st.newId(watch)))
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
