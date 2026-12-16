package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.activity.LocalRoutineLinks

/**
 * A routine named in a log line: "Routine r7k2m9qx4a n3f8z1kq: held (...)" names the routine and one of its runs,
 * "Routine r7k2m9qx4a: turned on" only the routine. Pure.
 */
data class RoutineLogLink(val routine: String, val run: String?) {
    companion object {
        private val LINE = Regex("""\bRoutine (r[a-z2-9]{10})(?: (n[a-z2-9]{8}))?\b""")

        fun of(text: String): RoutineLogLink? = LINE.find(text)?.let { m -> RoutineLogLink(m.groupValues[1], m.groupValues[2].ifEmpty { null }) }
    }
}

fun logLinkTag(text: String) = "log-link:" + (RoutineLogLink.of(text)?.let { it.run ?: it.routine } ?: "")

fun logNameTag(text: String) = "log-name:" + (RoutineLogLink.of(text)?.routine ?: "")

/** A routine's name by its id, as the person sees it: its own name, else the sentence it had when saved; null: none or gone. */
fun routineNames(routines: List<io.github.excusemi.pulsesquared.routine.model.Routine>): (String) -> String? {
    val byId = routines.associateBy { it.id }
    return { id -> byId[id]?.let { r -> r.name?.trim()?.takeIf { it.isNotEmpty() } ?: r.summary.trim().ifEmpty { null } } }
}

/** The routines' names as they are now, for the log lines a screen shows. */
@Composable
fun rememberRoutineNames(): (String) -> String? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val flow = androidx.compose.runtime.remember { runCatching { io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context.applicationContext).all }.getOrNull() }
    val all = flow?.collectAsState()?.value.orEmpty()
    return androidx.compose.runtime.remember(all) { routineNames(all) }
}

/**
 * Over a log line that names a routine: "Routine: Notifications from Poster", the routine's name now. The line keeps
 * only the ids (English, nothing personal, as it is stored and uploaded); the name is added here, on the phone.
 */
@Composable
fun RoutineLogName(text: String) {
    val link = RoutineLogLink.of(text) ?: return
    val name = LocalRoutineLinks.current.name(link.routine) ?: return
    Text(stringResource(R.string.rp_log_routine, name), style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag(logNameTag(text)))
}

/**
 * Under a log line that names a routine: a tap target to the why page of its run, else to the routine's page
 * ([LocalRoutineLinks]). Nothing for another line.
 */
@Composable
fun RoutineLogLinkRow(text: String) {
    val link = RoutineLogLink.of(text) ?: return
    val links = LocalRoutineLinks.current
    Row(Modifier.testTag(logLinkTag(text)).clickable { if (link.run != null) links.run(link.run) else links.routine(link.routine) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(if (link.run != null) R.string.rp_why_title else R.string.rp_open_routine), style = MaterialTheme.typography.bodySmall,
            textDecoration = TextDecoration.Underline)
    }
}
