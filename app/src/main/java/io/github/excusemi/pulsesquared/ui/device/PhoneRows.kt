package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.routine.RoutineRow

/** What of the phone reaches the watch: the routines on its [apps]' notifications ([names]: the apps') and on its [calls]. */
data class PhoneRowsUi(
    val apps: List<StartRoutine> = emptyList(),
    val names: List<String> = emptyList(),
    val calls: List<StartRoutine> = emptyList(),
    /** A routine that shows the calls takes everyone's. */
    val everyone: Boolean = true,
    /** Android gives the notifications, and tells the calls in one of its two ways. */
    val notificationAccess: Boolean = true,
    val callsHeard: Boolean = true,
) {
    companion object {
        /** From the Routines page's [rows]: apps and people of what is on, whole and ends on the watch. Pure. */
        fun of(rows: List<RoutineRow>, catalog: RoutineCatalog, notificationAccess: Boolean, callsHeard: Boolean): PhoneRowsUi {
            val apps = StartRoutine.of(rows, BuiltinRoutines.NOTIFICATION, catalog)
            val calls = StartRoutine.of(rows, BuiltinRoutines.CALL, catalog)
            fun shown(of: List<StartRoutine>) = of.filter { it.works && it.shows }.mapNotNull { s -> rows.firstOrNull { it.routine.id == s.id }?.routine?.trigger }
            return PhoneRowsUi(apps, shown(apps).flatMap { (it.arg(BuiltinRoutines.APPS) as? Arg.Refs)?.v.orEmpty() }.distinctBy { it.id }.map { it.label },
                calls, shown(calls).any { !PhoneRoutines.callersOf(it.arg(BuiltinRoutines.WHO)).filters }, notificationAccess, callsHeard)
        }
    }
}

const val PHONE_APPS_KEY = "device/app_notifications"
const val PHONE_CALLS_KEY = "device/phone_calls"
const val PHONE_APPS_TAG = "device-app-notifications"
const val PHONE_CALLS_TAG = "device-phone-calls"

val PHONE_APPS_START = StartKind(R.string.device_apps, Icons.Filled.Notifications, PHONE_APPS_KEY, PHONE_APPS_TAG, R.string.device_apps_how,
    R.string.rt_sg_phone, R.string.rt_sg_phone_about, Icons.Filled.Notifications, R.string.device_apps_new_sub)
val PHONE_CALLS_START = StartKind(R.string.device_calls, Icons.Filled.Call, PHONE_CALLS_KEY, PHONE_CALLS_TAG, R.string.device_calls_how,
    R.string.rt_sg_calls, R.string.rt_sg_calls_about, Icons.Filled.Call, R.string.device_calls_new_sub)

/** App notifications and Phone calls, first under Messages to the watch: what of them reaches the watch now, always there. */
@Composable
fun PhoneRowsCard(ui: PhoneRowsUi, apps: StartLinks, calls: StartLinks) {
    GroupCard(rows = listOf(
        {
            val warn = !ui.notificationAccess && ui.apps.any { it.on }
            StartRow(PHONE_APPS_START, ui.apps, if (warn) stringResource(R.string.rp_access_row) else phoneLine(ui.apps) { appsLine(ui.names) }, apps, warn)
        },
        {
            val warn = !ui.callsHeard && ui.calls.any { it.on }
            StartRow(PHONE_CALLS_START, ui.calls, if (warn) stringResource(R.string.rp_calls_blocked)
                else phoneLine(ui.calls) { stringResource(if (ui.everyone) R.string.device_calls_everyone else R.string.device_calls_chosen) }, calls, warn)
        },
    ))
}

/** What is so now: [shown] while a routine shows it on the watch, else that none does, or why. */
@Composable
private fun phoneLine(routines: List<StartRoutine>, shown: @Composable () -> String): String = when {
    routines.any { it.works && it.shows } -> shown()
    startProblems(routines).isNotEmpty() -> startProblems(routines).joinToString(". ")
    routines.isNotEmpty() && routines.none { it.on } -> stringResource(R.string.device_start_off)
    else -> stringResource(R.string.device_start_none)
}

/** "Signal, WhatsApp and 2 more"; up to three by name. */
@Composable
private fun appsLine(names: List<String>): String = when {
    names.size > 3 -> stringResource(R.string.device_apps_more, names.take(2).joinToString(", "), names.size - 2)
    names.size > 1 -> stringResource(R.string.rp_and, names.dropLast(1).joinToString(", "), names.last())
    else -> names.firstOrNull().orEmpty()
}
