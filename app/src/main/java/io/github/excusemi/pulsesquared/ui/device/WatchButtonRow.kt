package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhonelinkRing
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.routine.RoutineRow

/** What a press of the watch's lower-right button does: its [routines] on the watch shown; the [plugins] are only told of it. */
data class WatchButtonUi(val routines: List<StartRoutine> = emptyList(), val plugins: List<String> = emptyList()) {
    /** What the routines do at a press now, each once; empty: nothing, also when a plugin is told of it. */
    val now: List<String> get() = routines.filter { it.works }.map { it.does }.filter { it.isNotBlank() }.distinct()

    companion object {
        /** From the Routines page's [rows]. Pure. */
        fun of(rows: List<RoutineRow>, catalog: RoutineCatalog, plugins: List<String> = emptyList()): WatchButtonUi =
            WatchButtonUi(StartRoutine.of(rows, BuiltinRoutines.BUTTON, catalog), plugins)
    }
}

const val WATCH_BUTTON_KEY = "device/button"
const val WATCH_BUTTON_FIND_TAG = "$BUTTON_ROW_TAG-find"
const val WATCH_BUTTON_NEW_TAG = "$BUTTON_ROW_TAG-new"
fun watchButtonRoutineTag(id: String) = "$BUTTON_ROW_TAG:$id"

val WATCH_BUTTON_START = StartKind(R.string.rt_t_button, Icons.Filled.TouchApp, WATCH_BUTTON_KEY, BUTTON_ROW_TAG, R.string.device_button_how,
    R.string.find_phone, R.string.rt_sg_find_phone_about, Icons.Filled.PhonelinkRing, R.string.device_button_new_sub)

/** "Phone Finder" at the top of the Watch tab: what PHONE FINDER on the watch does now, or why it does nothing ([StartRow]). */
@Composable
fun WatchButtonRow(ui: WatchButtonUi, links: StartLinks) {
    GroupCard(rows = listOf { StartRow(WATCH_BUTTON_START, ui.routines, buttonLine(ui), links) })
}

/** The routines' steps, then what of them is not finished or does not work, else that they are off or there is none; last who is told. */
@Composable
private fun buttonLine(ui: WatchButtonUi): String {
    val said = listOfNotNull(ui.now.joinToString(", ").ifEmpty { null }) + startProblems(ui.routines)
    val told = ui.plugins.filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }?.let { stringResource(R.string.device_button_tells, it.joinToString(", ")) }
    val none = stringResource(when {
        ui.routines.isNotEmpty() -> R.string.device_start_off
        told != null -> R.string.device_button_none
        else -> R.string.device_button_nothing
    })
    return (said.ifEmpty { listOf(none) } + listOfNotNull(told)).joinToString(". ")
}
