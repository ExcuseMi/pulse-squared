package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.Space
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.catalog.FamilyProfile
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.catalog.MeasurementHints

/** The family profiles in use (built-in with the refreshed official set); none when they cannot be read. */
@Composable
fun rememberFamilyProfiles(): List<FamilyProfile> {
    val context = LocalContext.current
    return remember { runCatching { FamilyProfiles.get(context) }.getOrDefault(emptyList()) }
}

/**
 * The "?" help of pairing: the module field with "Open the manual", prefilled for a known [watchName]; for a module
 * whose family has pairing steps in the definitions, the drawing and the steps above it.
 */
@Composable
fun PairingHelp(modifier: Modifier = Modifier, watchName: String = "", openUrl: OpenUrl? = null, profiles: List<FamilyProfile> = rememberFamilyProfiles()) {
    // The app works with one family: without a known watch its steps show at once, no module number needed first.
    var module by rememberSaveable { mutableStateOf((WatchManual.moduleFor(watchName, profiles) ?: profiles.firstOrNull { it.pairing.isNotEmpty() }?.module).orEmpty()) }
    val guide = profiles.firstOrNull { it.module == module && it.pairing.isNotEmpty() }
    Column(modifier.testTag("pairing_help"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.device_pairing_mode), style = MaterialTheme.typography.titleMedium)
        if (guide != null) PairingGuide(guide)
        // Without a known model there are no steps yet: the module number brings them, and the manual.
        Text(stringResource(if (guide == null) R.string.device_pairing_need_module else R.string.device_pairing_manual), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ManualField(module, { module = it }, open = openUrl)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingHelpSheet(watchName: String, openUrl: OpenUrl?, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        PairingHelp(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = 24.dp), watchName, openUrl)
    }
}

/** The drawing with the lower-left button marked, and [family]'s pairing steps from the definitions. */
@Composable
fun PairingGuide(family: FamilyProfile) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        formOf(family.match.firstOrNull()).let { PairingDrawing(accent = MaterialTheme.colorScheme.primary, colors = it.colors, form = it) }
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pairingSteps(family, io.github.excusemi.pulsesquared.ui.recent.recentWords(), listOf(androidx.compose.ui.platform.LocalConfiguration.current.locales[0].toLanguageTag()))
                .forEachIndexed { i, s -> NumberedStep(i + 1, s) }
        }
    }
}

/** [family]'s pairing steps in words, in the first of [tags] the definitions have a text for, else English. */
fun pairingSteps(family: FamilyProfile, w: io.github.excusemi.pulsesquared.log.Words = io.github.excusemi.pulsesquared.log.Words.English, tags: List<String> = emptyList()): List<String> =
    family.pairing.map { MeasurementHints.step(it, family, w, tags) }

/** One step of a short instruction, its number before it. */
@Composable
internal fun NumberedStep(n: Int, text: String) {
    Row {
        Text("$n", style = SwType.value, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.width(with(LocalDensity.current) { 16.sp.toDp() }))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
