package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.watchface.FacePin
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings

/**
 * The watch face as last read: its value ("custom", "steps") and the Custom face's item; null face: not known.
 * [writers]: the plugins that are on and change the face (a pin is offered only then). [pinnedUntil]: the pin's end
 * (epoch ms, [FacePin.FOREVER]), null when not pinned.
 */
data class TodayFace(
    val face: String?, val item: String? = null, val writers: List<String> = emptyList(), val pinnedUntil: Long? = null,
    /** The automatic watch face is on ([io.github.excusemi.pulsesquared.autoface.AutoFaceRunner]). */
    val automatic: Boolean = false,
)

/** The face of the current watch from the kept values, read again each time Today comes back (a change on the faces page). */
@Composable
fun todayFace(): TodayFace? {
    val context = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val pin by FacePin.until.collectAsState()
    return remember(resumed, pin) {
        runCatching {
            val v = MeasurementHintSource.settingsOfCurrentWatch(context.appEntry().pluginHub())
            // The automatic watch face changes it too: first among the writers.
            val auto = io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.isOn(context)
            // Said as the routine that sets it ("Watch face").
            val writers = listOfNotNull(((io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.routine(context)?.let { io.github.excusemi.pulsesquared.routines.RoutineNames.shown(it, context.resources) } ?: context.getString(R.string.wr_face_name))).takeIf { auto }) + JsRuntimePlugin.settingWriters(FacePin.KEYS)
            val shown = io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.store(context).watch
            // While on, the face it last wrote or saw is the freshest; else the kept values.
            val face = shown.face.takeIf { auto } ?: v["watch_face"] as? String
            val item = if (auto && shown.face != null) shown.item else v["custom_slot"] as? String
            face?.let { TodayFace(it, item, writers, pin?.takeIf { FacePin.holds(it, System.currentTimeMillis()) }, auto) }
        }.getOrNull()
    }
}

/**
 * The watch face chip in Today's header: a watch icon and the face's name (only the icon when [compact]), a pin mark while
 * pinned. A tap opens the faces page, where it is set. A long press offers Pin (while a plugin changes the face) or Unpin.
 */
@Composable
fun FaceChip(f: TodayFace, onOpen: () -> Unit, compact: Boolean = false, onPin: (FacePin.For) -> Unit = {}, onUnpin: () -> Unit = {}) {
    val strings = catalogStrings()
    // The Custom face with what it shows ("Custom (Heart rate)").
    val face = strings.face(f.face, f.item) ?: return
    val withItem = face != strings.face(f.face, null)
    val pinned = f.pinnedUntil?.let { until ->
        if (until == FacePin.FOREVER) stringResource(R.string.today_face_pinned)
        else {
            val at = java.time.Instant.ofEpochMilli(until).atZone(java.time.ZoneId.systemDefault())
            val today = java.time.LocalDate.now()
            val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, io.github.excusemi.pulsesquared.i18n.hour24())
            // A pin to midnight is "for today"; else its end time.
            if (at.toLocalDate() == today.plusDays(1) && at.hour == 0 && at.minute == 0) stringResource(R.string.today_face_pinned_today)
            else stringResource(R.string.today_face_pinned_until, time)
        }
    }
    // "automatic" while the app changes it and no pin holds.
    val auto = stringResource(R.string.autoface_today_note).takeIf { f.automatic && pinned == null }
    val description = stringResource(R.string.today_face, listOfNotNull(face, pinned ?: auto).joinToString(", "))
    var menu by remember { mutableStateOf(false) }
    val canPin = f.pinnedUntil != null || f.writers.isNotEmpty()
    Box {
        HeaderChip(
            // "Face:" so a bare face word doesn't read as a measurement. The Custom face with its item ("Custom (Steps)")
            // says it is a face by itself and goes without it, never cut: where it does not fit, the title row shows the
            // chips as icons. TalkBack still hears "Watch face: ...".
            Icons.Filled.Watch, if (withItem) face else stringResource(R.string.today_face_chip, face), compact, description, "today-face", onOpen,
            maxText = if (withItem) androidx.compose.ui.unit.Dp.Infinity else 120.dp,
            onLongClick = if (canPin) ({ menu = true }) else null,
            onLongClickLabel = stringResource(if (f.pinnedUntil != null) R.string.today_face_unpin else R.string.today_face_pin),
            badge = if (f.pinnedUntil != null) Icons.Filled.PushPin else null,
        )
        DropdownMenu(menu, { menu = false }) {
            if (f.pinnedUntil != null) {
                DropdownMenuItem(text = { Text(stringResource(R.string.today_face_unpin)) }, onClick = { menu = false; onUnpin() },
                    modifier = Modifier.testTag("today-face-unpin"))
            } else {
                // Which plugins it stops, so the pin says what it does.
                Text(stringResource(R.string.today_face_pin_about, f.writers.joinToString(", ")), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 260.dp))
                PIN_CHOICES.forEach { (choice, label) ->
                    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { menu = false; onPin(choice) },
                        modifier = Modifier.testTag("today-face-pin-${choice.name}"))
                }
            }
        }
    }
}

internal val PIN_CHOICES = listOf(
    FacePin.For.HOUR to R.string.today_face_pin_hour,
    FacePin.For.THREE_HOURS to R.string.today_face_pin_3h,
    FacePin.For.TODAY to R.string.today_face_pin_today,
    FacePin.For.UNPINNED to R.string.today_face_pin_unpinned,
)
