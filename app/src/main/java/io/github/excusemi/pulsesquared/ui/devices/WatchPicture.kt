package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.catalog.VariantColors
import io.github.excusemi.pulsesquared.catalog.WatchVariants
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid

/** The drawing's colours for a variant of the definitions; the buttons, digits and outline follow from them, the frame line is the accent unless given. */
fun WatchColors.Companion.of(v: VariantColors): WatchColors {
    fun c(hex: String, fallback: Color) = WatchVariants.rgb(hex)?.let { Color(0xFF000000 or it.toLong()) } ?: fallback
    val case = c(v.case, Earth.case)
    val dial = c(v.dial, Earth.dial)
    val accent = c(v.accent, Earth.accent)
    return WatchColors(
        case = case, bezel = c(v.bezel, Earth.bezel), band = c(v.band, Earth.band), dial = dial,
        accent = accent, button = lerp(case, Color(0xFF9B968F), 0.7f),
        // An inverted display (dark dial) has light digits.
        digits = ink(dial), outline = lerp(case, Color(0xFF5A5A62), 0.5f),
        metalBezel = v.metalBezel, frame = c(v.frame, accent), roundFrame = v.roundFrame,
    )
}

/**
 * One watch as every screen shows it: the drawing in the shape of its model ([formOf] [bleName]) and the colours of the
 * picked variant (the family's neutral colours, [H5600Looks.neutral], before a pick, for "not listed" or a variant the
 * definitions do not know). [picked]: the colours of the version the screen already resolved (the Watch tab's header,
 * with its model line), used as given.
 */
@Composable
fun WatchPicture(watch: String, bleName: String, modifier: Modifier = Modifier, size: Dp = 48.dp, picked: VariantColors? = null) {
    val context = LocalContext.current
    val form = remember(bleName) { formOf(bleName) }
    val neutral = remember(bleName) { H5600Looks.neutral(bleName) ?: form.colors }
    val family = remember(bleName) { H5600Looks.family(bleName) }
    val given = remember(picked) { picked?.let { WatchColors.of(it) } }
    if (LocalInspectionMode.current || watch.isBlank()) { WatchDrawing(modifier, size, given ?: neutral, form = form, family = family); return }
    val picks by WatchModelAndroid.changes.collectAsState()
    val variant = remember(watch, bleName, picks) { WatchModelAndroid.of(context, watch, bleName).variant }
    WatchDrawing(modifier, size, given ?: variant?.colors?.let { WatchColors.of(it) } ?: neutral, form = form, family = family)
}

/** The form of a watch named [bleName]: the H5600 while there is no name, else [WatchForms.forName]. */
fun formOf(bleName: String?): WatchForm = if (bleName.isNullOrBlank()) WatchForms.H5600 else WatchForms.forName(bleName)

