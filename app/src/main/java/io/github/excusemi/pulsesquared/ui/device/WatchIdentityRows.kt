package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.devices.ModelPickerFor
import io.github.excusemi.pulsesquared.ui.devices.ModelQuestion
import io.github.excusemi.pulsesquared.ui.devices.WatchPicture
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid

/** What the row shows: the model and its colour name, and whether the family has variants to pick. */
data class IdentityUi(val model: String, val colour: String?, val canPick: Boolean)

/** Device > About this watch: the exact model with its drawing (opens the picker). */
@Composable
fun WatchIdentityRows(watch: String, bleName: String) {
    val context = LocalContext.current
    val picks by WatchModelAndroid.changes.collectAsState()
    val language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
    val ui = remember(watch, bleName, picks, language) {
        val m = WatchModelAndroid.of(context, watch, bleName)
        IdentityUi(m.name, m.variant?.nameIn(language), !m.family?.variants.isNullOrEmpty())
    }
    var picking by remember { mutableStateOf(false) }
    IdentityRows(ui, onModel = { picking = true }, picture = { WatchPicture(watch, bleName, size = 40.dp) })
    if (picking) ModelPickerFor(ModelQuestion(watch, bleName), onClose = { picking = false })
}

/** The row itself, for the screen and its screenshots. */
@Composable
fun IdentityRows(ui: IdentityUi, onModel: () -> Unit, picture: @Composable () -> Unit) {
    val pick = stringResource(R.string.model_row_pick)
    GroupCard(rows = listOf {
        SwListRow(
            stringResource(R.string.model_row),
            subtitle = when {
                ui.colour != null -> "${ui.model}, ${ui.colour}"
                ui.canPick -> "${ui.model}: $pick"
                else -> ui.model
            },
            leading = picture,
            onClick = if (ui.canPick) onModel else null,
        )
    })
}
