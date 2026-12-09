package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PlaceEdit
import io.github.excusemi.pulsesquared.plugin.workoutroutes.AreaMapContent
import io.github.excusemi.pulsesquared.plugin.workoutroutes.MapArea
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.TextDialog

const val PLACE_MAP_TAG = "place-map"
const val PLACE_RADIUS_TAG = "place-radius"

/**
 * A place's page: the map with its circle (drag the map to move it), its name (an area's), the radius, the phone's
 * position or an address as its middle, and Remove for an area. Each change goes to [onChange] at once; the caller
 * saves it. [locating]: a position is being looked up. [note]: why the last one could not be found.
 */
@Composable
fun PlacePage(
    place: Place,
    onBack: () -> Unit,
    onChange: (Place) -> Unit,
    onLocate: (address: String) -> Unit,
    onRemove: () -> Unit,
    locating: Boolean = false,
    note: String? = null,
) {
    val home = place.id == PhonePlaces.HOME_ID
    val name = if (home) stringResource(R.string.phoneev_place_home) else place.name
    var removing by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    SwScreen(name, onBack = onBack) {
        AreaMapContent(
            MapArea(place.lat, place.lon, place.radiusM), MaterialTheme.colorScheme.primary,
            onMove = { lat, lon -> onChange(PlaceEdit.move(place, lat, lon)) },
            modifier = Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(12.dp)).testTag(PLACE_MAP_TAG),
        )
        Text(stringResource(R.string.place_map_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val looking = if (locating) stringResource(R.string.place_looking) else null
        GroupCard(note = note, rows = buildList<@Composable () -> Unit> {
            if (!home) add {
                val needsName = stringResource(R.string.place_needs_name)
                SettingTextRow(RowText(stringResource(R.string.phoneev_name)), place.name, { onChange(PlaceEdit.rename(place, it)) },
                    check = { if (it.isBlank()) needsName else null })
            }
            add {
                // Its own slider, not the kit's stepped one: a square root scale, the steps of 50 m without a tick for each.
                SettingRowFrame(RowText(stringResource(R.string.place_radius)), trailing = { RowValue(stringResource(R.string.place_radius_m, place.radiusM)) }, below = {
                    Slider(PlaceEdit.sliderOf(place.radiusM), { x -> PlaceEdit.radiusAt(x).let { if (it != place.radiusM) onChange(place.copy(radiusM = it)) } },
                        modifier = Modifier.testTag(PLACE_RADIUS_TAG))
                })
            }
            add {
                SwListRow(stringResource(R.string.place_here), subtitle = looking ?: stringResource(R.string.place_here_sub), icon = Icons.Filled.MyLocation,
                    onClick = if (locating) null else ({ onLocate("") }))
            }
            add {
                SwListRow(stringResource(R.string.place_find), subtitle = stringResource(R.string.place_find_sub), icon = Icons.Filled.Search,
                    onClick = if (locating) null else ({ finding = true }))
            }
        })
        if (!home) GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.phoneev_remove), icon = Icons.Filled.Delete, iconTint = MaterialTheme.colorScheme.error, onClick = { removing = true })
        })
        InfoNote(stringResource(R.string.place_note))
    }
    if (finding) {
        // Empty: where the phone is now, as when adding a place.
        TextDialog(stringResource(R.string.place_find), "", number = false, check = { null },
            onConfirm = { finding = false; onLocate(it) }, onDismiss = { finding = false })
    }
    if (removing) {
        io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.phoneev_remove_q, name), onDismiss = { removing = false },
            confirm = stringResource(R.string.phoneev_remove), destructive = true, dismiss = stringResource(R.string.cancel),
            onConfirm = { removing = false; onRemove() })
    }
}
