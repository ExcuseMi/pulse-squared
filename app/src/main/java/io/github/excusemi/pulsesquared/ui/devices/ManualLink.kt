package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.SwButton

/** Opens [url] in the browser; the default goes through the platform (an ACTION_VIEW intent). */
typealias OpenUrl = (String) -> Unit

/** Opens the manual of a module in the phone's language, through [open] or else the browser. */
@Composable
fun manualOpener(open: OpenUrl? = null): (String) -> Unit {
    val uri = LocalUriHandler.current
    val go: OpenUrl = open ?: { runCatching { uri.openUri(it) } }
    return { module -> WatchManual.url(module, Locale.getDefault().language)?.let(go) }
}

/** The 4-digit module field and "Open the manual", which waits for 4 digits. */
@Composable
fun ManualField(module: String, onModule: (String) -> Unit, modifier: Modifier = Modifier, open: OpenUrl? = null) {
    val openManual = manualOpener(open)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            module, { onModule(WatchManual.digits(it)) }, singleLine = true,
            label = { Text(stringResource(R.string.device_module)) }, placeholder = { Text("0000") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.width(112.dp).testTag("manual_module"),
        )
        Spacer(Modifier.width(12.dp))
        SwButton(stringResource(R.string.device_open_manual), { openManual(module) }, enabled = WatchManual.isModule(module))
    }
}

/** [ManualField] with its own state, prefilled with [module]. */
@Composable
fun ManualLink(module: String?, modifier: Modifier = Modifier, open: OpenUrl? = null) {
    var typed by rememberSaveable { mutableStateOf(module.orEmpty()) }
    ManualField(typed, { typed = it }, modifier, open)
}
