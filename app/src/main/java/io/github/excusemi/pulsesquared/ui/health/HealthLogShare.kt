package io.github.excusemi.pulsesquared.ui.health

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.excusemi.pulsesquared.R
import timber.log.Timber
import java.io.File

/** Hands the App log (the app's own lines, [io.github.excusemi.pulsesquared.ui.settings.AppLogModel.ownLines]) to the Android share sheet as a zip with a short header. Nothing is uploaded. */
internal object HealthLogShare {
    fun dir(context: Context): File = File(context.filesDir, "health-log")

    fun share(context: Context) {
        try {
            val folder = File(context.cacheDir, "health-log-share").apply { mkdirs() }
            // The header of a log for the developer: English in every language, like the log lines.
            val header = linkedMapOf(
                "App version" to io.github.excusemi.pulsesquared.BuildConfig.VERSION_NAME, // same in every language
                "Watch model" to io.github.excusemi.pulsesquared.data.repository.Watches.name().ifBlank { "none connected" }, // same in every language
                "Android" to "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
            )
            // Filtered and masked like the automatic upload: the app's own lines, no secrets or personal data.
            val lines = io.github.excusemi.pulsesquared.log.ShareRedaction.shareable(
                io.github.excusemi.pulsesquared.ui.settings.AppLogModel.ownLines(),
                io.github.excusemi.pulsesquared.flavor.Flavor.support.shareSecrets(context),
            )
            val zip = io.github.excusemi.pulsesquared.log.Logcat.zip(File(folder, "app-log.zip"), header, lines)
            if (zip == null) {
                Toast.makeText(context, R.string.health_log_none, Toast.LENGTH_LONG).show()
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.healthlog", zip)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            Timber.w(t, "Sharing the App log failed")
            Toast.makeText(context, R.string.health_log_none, Toast.LENGTH_LONG).show()
        }
    }
}
