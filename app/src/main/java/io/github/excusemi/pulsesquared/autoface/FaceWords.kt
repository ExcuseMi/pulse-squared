package io.github.excusemi.pulsesquared.autoface

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText

/*
 * The face's words and "Keep this face". Its rules are the routine "Watch face" now
 * ([io.github.excusemi.pulsesquared.routines.FaceRoutine]); the face's page shows its row ("Set by your routine Watch
 * face" or "Let a routine set this"), and under it, while the routine is on, "Keep this face" and a JS plugin that sets
 * the face too.
 */

/** Under the face's routine row while it is on: "Keep this face" (the pin), and the plugins that change the face too. */
@Composable
fun FaceRoutineExtras(conflicts: List<String>) {
    GroupCard(Modifier.padding(top = 8.dp), rows = listOfNotNull<@Composable () -> Unit>(
        { KeepFaceRow() },
        if (conflicts.isEmpty()) null else ({
            InfoNote(stringResource(R.string.autoface_conflict_who, stringResource(R.string.autoface_conflict), conflicts.joinToString()),
                Modifier.padding(horizontal = 12.dp, vertical = 12.dp), signal = true)
        }),
    ))
}

/** The faces a rule may give: the choices of [faceChoices], "Leave as it is", and any face the rules have that is not offered now. */
fun faceValues(tide: Boolean, rules: ValueRules<Face>): List<Face> {
    val base = faceChoices(tide) + FaceRules.KEEP
    return base + (rules.rules.map { it.value } + rules.otherwise).filter { it !in base }.distinct()
}

/** A rule's face: its name, or "Leave as it is". */
@Composable
fun faceValueLabel(f: Face): String = if (f == FaceRules.KEEP) stringResource(R.string.autoface_hold) else faceLabel(f)

/** The faces a moment can show: Time only, Steps, Tide where the watch has it, then the Custom face with each item. */
fun faceChoices(tide: Boolean): List<Face> {
    val values = (SettingsCatalog.find("watch_face")?.control as? Control.Choice)?.values.orEmpty().map { it.toString() }
    val items = (SettingsCatalog.find("custom_slot")?.control as? Control.Choice)?.values.orEmpty().map { it.toString() }
    val plain = values.filter { it != Face.CUSTOM && (tide || it != Face.TIDE) }.map { Face(it) }
    return plain + items.map { Face(Face.CUSTOM, it) }
}

@Composable
internal fun faceLabel(f: Face): String = catalogStrings().face(f.face, f.item) ?: f.face


/** Keep the face shown now for a while: the rules pause until the pin ends (it was a long press on Today's face chip). */
@Composable
fun KeepFaceRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pin by io.github.excusemi.pulsesquared.watchface.FacePin.until.collectAsState()
    val now = System.currentTimeMillis()
    val holds = pin?.takeIf { io.github.excusemi.pulsesquared.watchface.FacePin.holds(it, now) }
    val labels = listOf(stringResource(R.string.autoface_hold_off)) + io.github.excusemi.pulsesquared.ui.today.PIN_CHOICES.map { stringResource(it.second) }
    val value = if (holds == null) labels[0] else if (holds == io.github.excusemi.pulsesquared.watchface.FacePin.FOREVER) labels.last() else {
        val at = java.time.Instant.ofEpochMilli(holds).atZone(java.time.ZoneId.systemDefault())
        stringResource(R.string.autoface_hold_until, io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, io.github.excusemi.pulsesquared.i18n.hour24()))
    }
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(RowText(stringResource(R.string.autoface_hold), stringResource(R.string.autoface_hold_sub)),
        onClick = { open = true }, modifier = Modifier.testTag("autoface-keep")) { io.github.excusemi.pulsesquared.ui.design.RowValue(value) }
    if (open) io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(stringResource(R.string.autoface_hold), labels, if (holds == null) 0 else -1, { i ->
        open = false
        if (i == 0) io.github.excusemi.pulsesquared.watchface.FacePin.unpin(context)
        else io.github.excusemi.pulsesquared.watchface.FacePin.pin(context, io.github.excusemi.pulsesquared.watchface.FacePin.end(io.github.excusemi.pulsesquared.ui.today.PIN_CHOICES[i - 1].first, java.time.ZonedDateTime.now()))
    }, { open = false })
}
