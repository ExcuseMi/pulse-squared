package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The card of the older screens: surface colour, one hairline, the design kit's corners (as SwCard). */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    padding: Dp = 2.dp,
    elevation: Dp = 0.dp,
    borderWidth: Dp = 1.dp,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.padding(padding),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        shadowElevation = elevation,
        border = if (borderWidth > 0.dp) BorderStroke(borderWidth, borderColor) else null,
    ) {
        content()
    }
}
