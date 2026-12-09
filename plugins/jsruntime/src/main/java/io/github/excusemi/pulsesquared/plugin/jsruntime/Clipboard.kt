package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** The system clipboard, for "Copy". */
internal object Clipboard {
    fun write(context: Context, label: String, text: String) {
        runCatching { context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text)) }
    }
}
