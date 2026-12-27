package io.github.excusemi.pulsesquared.photo

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import java.text.SimpleDateFormat
import java.util.Locale

/** What a press of "Take a photo" does. */
enum class PhotoPress { OPEN, SHOOT, NO_PERMISSION }

/** Pure: no camera permission does nothing; the camera screen open in front takes the photo; else the press opens it. */
object PhotoRule {
    fun of(granted: Boolean, screenOpen: Boolean): PhotoPress = when {
        !granted -> PhotoPress.NO_PERMISSION
        screenOpen -> PhotoPress.SHOOT
        else -> PhotoPress.OPEN
    }
}

/**
 * "Take a photo" on the watch button: the first press opens the app's own camera screen ([CameraActivity]), the next
 * press while it is in front takes the photo, saved to the gallery (Pictures/Pulse Squared). Android lets a camera run
 * only for a screen in front, and lets this app open one from the background because the watch is its companion device.
 */
object ButtonCamera {
    /** The folder in Pictures; also the album's name in the gallery. */
    const val FOLDER = "Pulse Squared"

    /** The camera screen while it is in front: takes one photo, true when saved. */
    @Volatile var shutter: (suspend () -> Boolean)? = null

    /** The watch that opened the screen, buzzed when a photo is saved. */
    @Volatile var target: String? = null

    fun granted(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)

    /** What adding the step asks for: the camera, and before Android 10 the storage to write the gallery. */
    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) arrayOf(Manifest.permission.CAMERA)
        else arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    /** The watch [target] pressed: opens the screen or shoots; one log line. Throws with why for the press's Recent row. */
    suspend fun press(context: Context, target: String?) {
        val c = context.applicationContext
        val shoot = shutter
        when (PhotoRule.of(granted(c), shoot != null)) {
            PhotoPress.NO_PERMISSION -> {
                AppLog.log(LogSource.App, "Phone Finder: photo not taken: no camera permission")
                runCatching {
                    val r = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
                    io.github.excusemi.pulsesquared.routine.live.AppActions.buzzResult(c, target, false,
                        r.getString(R.string.photo_buzz_failed), r.getString(R.string.photo_action))
                }
                error(io.github.excusemi.pulsesquared.log.StepReasons.NO_CAMERA)
            }
            PhotoPress.SHOOT -> {
                ButtonCamera.target = target
                // The screen logs and buzzes the result itself (its own shutter button does the same).
                check(shoot!!.invoke()) { io.github.excusemi.pulsesquared.log.StepReasons.PHOTO_NOT_SAVED }
            }
            PhotoPress.OPEN -> {
                ButtonCamera.target = target
                val opened = runCatching {
                    c.startActivity(Intent(c, CameraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                AppLog.log(LogSource.App, if (opened.isSuccess) "Phone Finder: camera screen opened, the next PHONE FINDER takes the photo"
                    else "Phone Finder: camera screen not opened (${opened.exceptionOrNull()?.javaClass?.simpleName})")
                opened.getOrThrow()
            }
        }
    }

    /** A photo's entry in the gallery: Pictures/Pulse Squared, named by the time. */
    fun entry(now: Long = System.currentTimeMillis()): ContentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "PS_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(now))
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$FOLDER")
    }

    /** The result told: one log line, and the watch that pressed buzzes (Normal saved, Important not). */
    suspend fun saved(c: Context, ok: Boolean, why: String? = null) {
        AppLog.log(LogSource.App, if (ok) "Phone Finder: photo saved to the gallery" else "Phone Finder: photo not saved: ${why ?: "unknown"}")
        val t = target ?: return
        runCatching {
            val r = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c.applicationContext)
            io.github.excusemi.pulsesquared.routine.live.AppActions.buzzResult(c.applicationContext, t, ok,
                r.getString(if (ok) R.string.photo_buzz_saved else R.string.photo_buzz_failed), r.getString(R.string.photo_action))
        }
    }
}
