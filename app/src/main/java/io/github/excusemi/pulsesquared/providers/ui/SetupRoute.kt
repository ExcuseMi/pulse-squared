package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.ui.design.SwScreen

/** The setup page of an ntfy subscription or an email account or rule, by its key ("app:ntfy/<id>", "app:email/..."). */
@Composable
fun SetupRoute(key: String, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    when (SourceKeys.provider(key)) {
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySupplier.ID -> io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRoute(key, onBack)
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailSupplier.ID -> io.github.excusemi.pulsesquared.providers.builtin.email.EmailRoute(key, onBack, onOpen)
        else -> SwScreen("", onBack = onBack) {}
    }
}
