package io.github.excusemi.pulsesquared.ui.health.history

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Writes files into one folder under Download/Pulse Squared, where a browser's file picker finds them, and opens an
 * upload page. Nothing is sent by the app.
 */
internal object WorkoutDownloads {
    /**
     * Writes [files] (name to bytes) into Download/Pulse Squared/[folder]. Call off the main thread. Returns the folder
     * as the person finds it ("Download/Pulse Squared/Strava 2026-12-06 1430"). Before Android 10 the app's own
     * Download folder (no storage permission needed).
     */
    fun save(context: Context, folder: String, files: List<Pair<String, ByteArray>>): String {
        val app = context.getString(io.github.excusemi.pulsesquared.R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = "${Environment.DIRECTORY_DOWNLOADS}/$app/$folder"
            val resolver = context.contentResolver
            files.forEach { (name, bytes) ->
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    // A type Android does not map to another extension: the name stays "….fit".
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw java.io.IOException(name)
                try {
                    resolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: throw java.io.IOException(name)
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            }
            return relative
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "Download"), "$app/$folder")
        dir.mkdirs()
        files.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        return dir.path
    }

    /** Opens [url] in the browser; false when there is none. */
    fun open(context: Context, url: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
