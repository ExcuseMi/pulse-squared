package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.routines.WhileRoutine

/** The parts of an import file. */
enum class PartKind { FILE, PLACE, WATCH_SETTINGS, ALERT_PATTERNS, ROUTINE }

/** Why a part of a file is left out; [Skipped.detail] says which field or value. */
enum class SkipWhy {
    UNKNOWN_PART, NOT_AN_OBJECT, NO_NAME, BAD_VALUE, MISSING, DUPLICATE,
    UNKNOWN_PLACE, UNKNOWN_CONDITION, CONDITION_NOT_HERE,
    UNKNOWN_SETTING, SETTING_TAKEN, NO_WATCH,
}

/** A part left out: which ([kind], its place [index] in its list from 1, its [name] when it has one), and why. */
data class Skipped(val kind: PartKind, val index: Int, val name: String?, val why: SkipWhy, val detail: String = "")

/** Why a whole file is refused. */
enum class RejectWhy { NOT_JSON, NOT_OURS, NEWER, TOO_BIG }

/**
 * One change an import makes, shown as one line with a tick. [isNew]: made, else it changes what is there.
 * [needs]: the changes it cannot do without (a new place its routine uses).
 */
sealed interface SetupChange {
    val id: Int
    val isNew: Boolean
    val needs: Set<Int> get() = emptySet()

    /** Home ([Place.id] "home") or an area. */
    data class PlaceChange(override val id: Int, val place: Place, override val isNew: Boolean) : SetupChange

    /** A routine that keeps watch settings a certain way; [replaces]: the id of the one it changes. */
    data class WatchSettings(
        override val id: Int, val routine: WhileRoutine, val replaces: String?, override val needs: Set<Int>,
    ) : SetupChange {
        override val isNew get() = replaces == null
    }

    /**
     * A routine ([io.github.excusemi.pulsesquared.routine.model.Routine]); [replaces]: the id of the one it takes the
     * place of (same id, else the one unique same name), null: a new one. [needs]: new places its references name.
     * [unmatched]: references that match nothing here (by id, nor by one label); the person picks them on the routine.
     */
    data class RoutineChange(
        override val id: Int, val routine: io.github.excusemi.pulsesquared.routine.model.Routine, val replaces: String?, override val needs: Set<Int>,
        val unmatched: List<io.github.excusemi.pulsesquared.routine.model.Ref> = emptyList(),
    ) : SetupChange {
        override val isNew get() = replaces == null
    }

    /** Alerts: [dnd] what the app's messages do during Do Not Disturb (null: left), [vibrateOnly] the switch (null: left). */
    data class AlertPatterns(override val id: Int, val dnd: io.github.excusemi.pulsesquared.notifications.DndChoice?, val vibrateOnly: Boolean?) : SetupChange {
        override val isNew get() = false
    }
}

/** What a file would change, and what it leaves out; [watch]: the watch its watch parts are for (null: none). */
data class SetupPlan(val title: String?, val watch: String?, val changes: List<SetupChange>, val skipped: List<Skipped>) {
    /** Every change ticked, as the preview opens. */
    fun all(): Set<Int> = changes.map { it.id }.toSet()

    /**
     * [selected] with [id] ticked ([on]) or not. A change ticked ticks what it needs; one unticked unticks what needs it,
     * so a routine never goes in without its new place.
     */
    fun toggle(selected: Set<Int>, id: Int, on: Boolean): Set<Int> {
        val out = selected.toMutableSet()
        fun tick(i: Int) { if (out.add(i)) changes.firstOrNull { it.id == i }?.needs?.forEach(::tick) }
        fun untick(i: Int) { if (out.remove(i)) changes.filter { i in it.needs }.forEach { untick(it.id) } }
        if (on) tick(id) else untick(id)
        return out
    }
}

/** What reading a file gave: a plan, or why the whole file is refused. */
sealed interface SetupRead {
    data class Ok(val plan: SetupPlan) : SetupRead
    data class Rejected(val why: RejectWhy, val detail: String = "") : SetupRead
}

/** What an import is checked against: the places and the watch's watch settings routines ([watch] null: no watch yet). */
data class SetupState(
    val places: List<Place> = emptyList(),
    val watch: String? = null,
    val watchRoutines: List<WhileRoutine> = emptyList(),
    /** The routines there are (matched by id, then by a unique name). */
    val routines: List<io.github.excusemi.pulsesquared.routine.model.Routine> = emptyList(),
    /**
     * The calendars, apps, topics and options there are (null: not checked, as in tests that do not need them);
     * places are matched against [places] and the file's.
     */
    val refs: io.github.excusemi.pulsesquared.routine.model.RefResolver? = null,
    val newPlaceId: () -> String = { "area:" + java.util.UUID.randomUUID() },
    val newRoutineId: () -> String = { io.github.excusemi.pulsesquared.routine.model.RoutineIds.routine() },
)
