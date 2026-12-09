package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.SwButton

/** The outlined button of the older screens: the design kit's [SwButton]. */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) = SwButton(text, onClick, modifier, ButtonKind.OUTLINED, enabled)
