package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep

/** The parts of an import file. */
enum class PartKind { FILE, PLACE, ROUTINE, WATCH_SETTINGS, WATCH_BUTTON, ALERT_PATTERNS }

/** Why a part of a file is left out; [Skipped.detail] says which field or value. */
enum class SkipWhy {
    UNKNOWN_PART, NOT_AN_OBJECT, NO_NAME, BAD_VALUE, MISSING, DUPLICATE,
    UNKNOWN_TRIGGER, UNKNOWN_PLACE, UNKNOWN_CONDITION, CONDITION_NOT_HERE,
    UNKNOWN_STEP, NO_STEPS, NOTHING_ON_WATCH,
    UNKNOWN_SETTING, SETTING_TAKEN, NO_WATCH,
}

/** A part left out: which ([kind], its place [index] in its list from 1, its [name] when it has one), and why. */
data class Skipped(val kind: PartKind, val index: Int, val name: String?, val why: SkipWhy, val detail: String = "")

/** Why a whole file is refused. */
enum class RejectWhy { NOT_JSON, NOT_OURS, NEWER, TOO_BIG }

/**
 * One change an import makes, shown as one line with a tick. [isNew]: made, else it changes what is there.
 * [needsLogin]: a step that needs a login or a token the file never holds. [needs]: the changes it cannot do without
 * (a new place its routine uses).
 */
sealed interface SetupChange {
    val id: Int
    val isNew: Boolean
    val needsLogin: Boolean get() = false
    val needs: Set<Int> get() = emptySet()

    /** Home ([Place.id] "home") or an area. */
    data class PlaceChange(override val id: Int, val place: Place, override val isNew: Boolean) : SetupChange

    /** A routine (trigger, Only when, steps): always new. [binding] gets its id when applied. */
    data class Routine(
        override val id: Int, val name: String?, val binding: Binding, val rule: Rule?,
        override val needsLogin: Boolean, override val needs: Set<Int>,
    ) : SetupChange {
        override val isNew get() = true
    }

    /** A routine that keeps watch settings a certain way; [replaces]: the id of the one it changes. */
    data class WatchSettings(
        override val id: Int, val routine: WhileRoutine, val replaces: String?, override val needs: Set<Int>,
    ) : SetupChange {
        override val isNew get() = replaces == null
    }

    /** The watch button's list: [steps] in place of the list ([replace]) or after it, each with its own Only when. */
    data class WatchButton(
        override val id: Int, val steps: List<ButtonStep>, val rules: Map<ButtonStep, Rule>, val replace: Boolean,
        override val needsLogin: Boolean, override val needs: Set<Int>,
    ) : SetupChange {
        override val isNew get() = false
    }

    /** The alert patterns: [dnd] each named pattern's pattern during Do Not Disturb, [vibrateOnly] the switch (null: left). */
    data class AlertPatterns(override val id: Int, val dnd: Map<String, String>, val vibrateOnly: Boolean?) : SetupChange {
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

/**
 * What an import is checked against: the places, the watch's routines and button list ([watch] null: no watch yet),
 * and whether a way to send is set up ([ready] by its id; null: no such way).
 */
data class SetupState(
    val places: List<Place> = emptyList(),
    val watch: String? = null,
    val watchRoutines: List<WhileRoutine> = emptyList(),
    val button: ButtonPlan = ButtonPlan(),
    val ways: Map<String, Boolean> = emptyMap(),
    val homeAssistantReady: Boolean = false,
    val newPlaceId: () -> String = { "area:" + java.util.UUID.randomUUID() },
)
