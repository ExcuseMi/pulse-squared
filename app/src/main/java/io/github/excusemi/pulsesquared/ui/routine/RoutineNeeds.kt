package io.github.excusemi.pulsesquared.ui.routine

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.LocalWhenLinks
import io.github.excusemi.pulsesquared.conditions.notFollowed
import io.github.excusemi.pulsesquared.conditions.sourceName
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.SensingSupport
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton

const val ROUTINE_START_OFF_TAG = "routine-start-off"
fun routineAllowTag(p: AppPermission) = "routine-allow:" + p.name

/** What a step needs from Android, and what it can't do without it. */
enum class StepNeed(val permission: AppPermission, val title: Int, val without: Int, val steps: Set<String>) {
    CAMERA(AppPermission.CAMERA, R.string.rp_allow_camera, R.string.rp_allow_camera_sub, setOf(B.PHOTO)),
    NOTIFICATIONS(AppPermission.NOTIFICATIONS, R.string.rp_allow_notifications, R.string.rp_allow_notifications_sub, setOf(B.PHONE_NOTE)),
    TASKER(AppPermission.TASKER, R.string.rp_allow_tasker, R.string.rp_allow_tasker_sub, setOf("plugin:tasker/run_task"));

    companion object {
        /** The permissions of these steps Android does not give now; Tasker's only where Tasker is installed. */
        fun missing(c: Context): Set<AppPermission> = entries.map { it.permission }.filterTo(HashSet()) { p ->
            !AppPermissions.granted(c, p) && (p != AppPermission.TASKER || runCatching { c.packageManager.getPermissionInfo(AppPermissions.TASKER_RUN, 0) }.isSuccess)
        }

        fun of(step: String, env: RoutinePageEnv): StepNeed? = entries.firstOrNull { step in it.steps && it.permission in env.accessMissing }
    }
}

/** The step [key] can't do its work without what Android does not give yet: what that is, with Allow. Nothing when it has it. */
@Composable
fun StepNeedRow(need: StepNeed, onAllow: (AppPermission) -> Unit) =
    SwListRow(stringResource(need.title), Modifier.testTag(routineAllowTag(need.permission)), subtitle = stringResource(need.without), subtitleLines = 3,
        onClick = { onAllow(need.permission) }, trailing = { SwTextButton(stringResource(R.string.perm_allow), { onAllow(need.permission) }) })

/** A waypoint needs the position: not allowed, or only while the app is open. */
@Composable
fun WaypointNeedRow(access: LocationAccess, onAllow: (AppPermission) -> Unit) {
    val open = access == LocationAccess.WHILE_OPEN
    val p = if (open) AppPermission.BACKGROUND_LOCATION else AppPermission.LOCATION
    SwListRow(stringResource(R.string.rp_allow_location), Modifier.testTag(routineAllowTag(AppPermission.LOCATION)),
        subtitle = stringResource(if (open) R.string.rp_allow_location_open else R.string.rp_allow_location_sub), subtitleLines = 4,
        onClick = { onAllow(p) }, trailing = { SwTextButton(stringResource(R.string.perm_allow), { onAllow(p) }) })
}

/**
 * What the phone does not tell now ([PhoneSource] off), so this start never comes ([start]) or this condition is not
 * checked, with one tap that turns it on; what Android asks for it is explained first.
 */
@Composable
fun SourceOffRow(s: PhoneSource, env: RoutinePageEnv, start: Boolean, tag: String) {
    val context = LocalContext.current
    val links = LocalWhenLinks.current
    val turnOn = links.turnOn
    var ask by rememberSaveable { mutableStateOf(false) }
    val tap: (() -> Unit)? = when {
        s in env.notInBuild -> null
        turnOn == null -> links.phoneEvents
        else -> ({ if (s.permissions(Build.VERSION.SDK_INT, SensingSupport.caps).all(PhoneEventsRuntime.granted(context))) turnOn(s) else ask = true })
    }
    val title = when {
        s in env.notInBuild -> stringResource(if (start) R.string.rp_start_not_in_build else R.string.when_row_not_in_build, stringResource(sourceName(s)))
        else -> stringResource(notFollowed(s))
    }
    SwListRow(title, Modifier.testTag(tag), subtitle = stringResource(if (start) R.string.rp_start_off_sub else R.string.rp_source_off_sub), subtitleLines = 4, titleLines = 4,
        onClick = tap, trailing = tap?.let { t -> { SwTextButton(stringResource(R.string.rp_source_follow), t) } })
    // Named after what Android will ask.
    if (ask) SwDialog(stringResource(if (s == PhoneSource.HOME) R.string.perm_background_location else R.string.perm_activity), onDismiss = { ask = false }, confirm = stringResource(R.string.rp_fix_turn_on), onConfirm = { ask = false; turnOn?.invoke(s) },
        dismiss = stringResource(R.string.rp_access_not_now)) {
        Text(stringResource(if (s == PhoneSource.HOME) R.string.perm_background_location_why else R.string.perm_activity_why))
    }
}
