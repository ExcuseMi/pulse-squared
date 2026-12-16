package io.github.excusemi.pulsesquared.providers.ui

import io.github.excusemi.pulsesquared.search.searchTarget
import android.content.res.Resources
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
import io.github.excusemi.pulsesquared.providers.builtin.content.SlotRow
import io.github.excusemi.pulsesquared.providers.core.ContentSlot
import io.github.excusemi.pulsesquared.providers.core.ContentStore
import io.github.excusemi.pulsesquared.providers.core.OwnerWhy
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One slot on the On the watch page: its id, title, kind (for its icon) and "Filled by ..." line. */
data class SlotLine(val id: String, val title: String, val line: String, val kind: SlotKind)

/** The On the watch page: its slots (the step reminder's routine is under its setting, on Profile and goals). */
data class OnTheWatchUi(
    val rows: List<SlotLine> = emptyList(),
)

/** A provider the person can pick for a slot ([ContentStore.NOBODY]: nobody). */
data class SlotOption(val id: String, val name: String)

/**
 * A slot's page. [options] and [selected]: the radio list, shown only when an alternative to the built-in exists
 * ([options] empty otherwise: [only] names the one provider).
 */
data class SlotUi(
    val title: String,
    val owner: String,
    val options: List<SlotOption> = emptyList(),
    val selected: String? = null,
    val only: String? = null,
)

const val CONTENT_TAG = "on-the-watch"
const val SLOT_TAG = "slot-page"

private fun icon(k: SlotKind): ImageVector = when (k) {
    SlotKind.FACE -> Icons.Filled.Watch
    SlotKind.CUSTOM_ITEM -> Icons.Filled.Widgets
    SlotKind.TIDE_PORT -> Icons.Filled.Waves
    SlotKind.WORLD_CITY -> Icons.Filled.Public
    SlotKind.ALARM -> Icons.Filled.Alarm
    SlotKind.WATCH_REMINDER -> Icons.Filled.History
}

@Composable
fun OnTheWatchContent(ui: OnTheWatchUi, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    SwScreen(stringResource(R.string.content_title), onBack = onBack, modifier = Modifier.testTag(CONTENT_TAG)) {
        if (ui.rows.isEmpty()) InfoNote(stringResource(R.string.content_empty))
        else GroupCard(rows = ui.rows.map { r ->
            @Composable { SwListRow(r.title, subtitle = r.line, icon = icon(r.kind), opens = true, onClick = { onOpen(r.id) }, modifier = Modifier.testTag("slot:" + r.id).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.slot(r.id))) }
        })
    }
}

@Composable
fun SlotContent(ui: SlotUi, onBack: () -> Unit, onPick: (String) -> Unit = {}, extra: @Composable () -> Unit = {}) {
    SwScreen(ui.title, onBack = onBack, modifier = Modifier.testTag(SLOT_TAG)) {
        if (ui.options.isNotEmpty()) {
            SectionLabel(stringResource(R.string.content_pick))
            GroupCard(rows = ui.options.map { o ->
                @Composable {
                    SwListRow(o.name, onClick = { onPick(o.id) }, modifier = Modifier.testTag("slot-option:" + o.id),
                        trailing = { RadioButton(selected = o.id == ui.selected, onClick = { onPick(o.id) }) })
                }
            })
        } else {
            GroupCard(rows = listOf { SwListRow(ui.owner) })
            ui.only?.let { InfoNote(stringResource(R.string.content_only_builtin, it)) }
        }
        // The built-in's own settings (the automatic face's plan): its one editor. What was written last is in Activity.
        extra()
    }
}

/** The slot's title: "Watch face", "World city 2". */
fun slotTitle(res: Resources, s: ContentSlot): String = when (s.kind) {
    SlotKind.FACE -> res.getString(R.string.content_slot_face)
    SlotKind.CUSTOM_ITEM -> res.getString(R.string.content_slot_custom_item)
    SlotKind.TIDE_PORT -> res.getString(R.string.content_slot_tide_port, s.n)
    SlotKind.WORLD_CITY -> res.getString(R.string.content_slot_world_city, s.n)
    SlotKind.ALARM -> res.getString(R.string.content_slot_alarm, s.n)
    SlotKind.WATCH_REMINDER -> res.getString(R.string.content_slot_watch_reminder, s.n)
}

/** "Filled by Tide", "Filled by Automatic watch face (off now)", "Left as set on the watch". */
fun ownerLine(res: Resources, r: SlotRow): String = when {
    r.ownerName == null -> res.getString(R.string.content_left_as_set)
    r.owner.why == OwnerWhy.DEFAULT_OFF -> res.getString(R.string.content_filled_by_off, r.ownerName)
    else -> res.getString(R.string.content_filled_by, r.ownerName)
}

/** The page of [r]: a radio list (the providers, then Nobody) only when an alternative exists. */
fun slotUi(res: Resources, r: SlotRow, choice: String?): SlotUi = SlotUi(
    title = slotTitle(res, r.slot),
    owner = ownerLine(res, r),
    options = if (r.hasChoice) r.candidates.map { SlotOption(it.first, it.second) } + SlotOption(ContentStore.NOBODY, res.getString(R.string.content_nobody)) else emptyList(),
    selected = choice ?: r.owner.provider?.value ?: ContentStore.NOBODY,
    only = r.candidates.singleOrNull()?.second,
)

/** The On the watch page of the shown watch. */
@Composable
fun OnTheWatchScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val ui by produceState(OnTheWatchUi()) {
        value = withContext(Dispatchers.IO) {
            val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
            val name = io.github.excusemi.pulsesquared.session.ScreenWatch.name()
            OnTheWatchUi(runCatching { LiveContent.rows(watch, name) }.getOrDefault(emptyList()).map { r ->
                SlotLine(r.slot.id, slotTitle(context.resources, r.slot), ownerLine(context.resources, r), r.slot.kind)
            })
        }
    }
    OnTheWatchContent(ui, onBack, onOpen)
}

/** One slot's page of the shown watch, by its id ("WORLD_CITY:2"). */
@Composable
fun SlotScreen(id: String, onBack: () -> Unit, onOpenPhoneEvents: () -> Unit = {}, onOpenWatchSettings: () -> Unit = {}) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val slot = remember(id) { ContentSlot.parse(id) }
    val ui by produceState<SlotUi?>(null, version) {
        value = withContext(Dispatchers.IO) {
            val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
            val name = io.github.excusemi.pulsesquared.session.ScreenWatch.name()
            runCatching { LiveContent.rows(watch, name).firstOrNull { it.slot == slot } }.getOrNull()?.let { r ->
                slotUi(context.resources, r, LiveContent.choice(watch, r.slot))
            }
        }
    }
    ui?.let { u ->
        SlotContent(u, onBack, onPick = { picked ->
            val s = slot ?: return@SlotContent
            LiveContent.choose(io.github.excusemi.pulsesquared.session.ScreenWatch.key(), s, picked)
            version++
        }, extra = {
            // The face, its routine and "Keep this face" have one home, Watch settings: a link there.
            if (slot?.kind == SlotKind.FACE) FaceHomeLink(onOpenWatchSettings)
        })
    } ?: SwScreen(slot?.let { slotTitle(context.resources, it) } ?: stringResource(R.string.content_title), onBack = onBack) {}
}


const val FACE_HOME_LINK_TAG = "slot-face-home"

/** On the face's slot page: the face itself, its routine and "Keep this face" are in Watch settings. */
@Composable
fun FaceHomeLink(onOpen: () -> Unit) {
    io.github.excusemi.pulsesquared.ui.design.GroupCard(androidx.compose.ui.Modifier.padding(top = 8.dp), rows = listOf {
        io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.content_face_home), androidx.compose.ui.Modifier.testTag(FACE_HOME_LINK_TAG),
            subtitle = stringResource(R.string.content_face_home_sub), icon = androidx.compose.material.icons.Icons.Filled.Watch, opens = true, onClick = onOpen)
    })
}
