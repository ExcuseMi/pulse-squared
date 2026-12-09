package io.github.excusemi.pulsesquared.photo

import android.media.MediaActionSound
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.swBottomInset
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import kotlin.coroutines.resume
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The camera screen of "Take a photo": opened by a press of the watch button, the next press (or the button on the
 * screen) takes the photo into the gallery. Over the lock screen like the phone's own camera; closes itself after
 * [IDLE_MS] without a photo, so the camera is never left on.
 */
class CameraActivity : ComponentActivity() {
    private val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    private val sound by lazy { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }
    private var idle: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val preview = PreviewView(this)
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            runCatching {
                val p = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
                providerFuture.get().apply { unbindAll(); bindToLifecycle(this@CameraActivity, CameraSelector.DEFAULT_BACK_CAMERA, p, capture) }
            }.onFailure {
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Watch button: camera not started (${it.javaClass.simpleName})")
                finish()
            }
        }, ContextCompat.getMainExecutor(this))
        setContent { PulseSquaredTheme { CameraContent(preview, onShoot = { lifecycleScope.launch { shoot() } }, onClose = ::finish) } }
    }

    override fun onResume() {
        super.onResume()
        ButtonCamera.shutter = ::shoot
        restartIdle()
    }

    override fun onPause() {
        ButtonCamera.shutter = null
        idle?.cancel()
        super.onPause()
    }

    private fun restartIdle() {
        idle?.cancel()
        idle = lifecycleScope.launch { delay(IDLE_MS); finish() }
    }

    /** One photo into the gallery; logged and the watch buzzed by [ButtonCamera.saved]. */
    private suspend fun shoot(): Boolean {
        restartIdle()
        val options = ImageCapture.OutputFileOptions.Builder(contentResolver, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ButtonCamera.entry()).build()
        val why: String? = suspendCancellableCoroutine { cont ->
            capture.takePicture(options, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) { if (cont.isActive) cont.resume(null) }
                override fun onError(e: ImageCaptureException) { if (cont.isActive) cont.resume("capture error ${e.imageCaptureError}") }
            })
        }
        if (why == null) runCatching { sound.play(MediaActionSound.SHUTTER_CLICK) }
        ButtonCamera.saved(this, why == null, why)
        return why == null
    }

    override fun onDestroy() {
        runCatching { sound.release() }
        super.onDestroy()
    }

    companion object {
        const val IDLE_MS = 2 * 60_000L
    }
}

/** The preview filling the page below the status bar; at the bottom what the watch button does, the shutter and close. */
@Composable
fun CameraContent(preview: PreviewView?, onShoot: () -> Unit, onClose: () -> Unit) {
    io.github.excusemi.pulsesquared.ui.design.SwFrame(Modifier.background(Color.Black)) {
        Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
            if (preview != null) AndroidView({ preview }, Modifier.fillMaxSize())
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.photo_close), tint = Color.White)
            }
        }
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).swBottomInset().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.photo_screen_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Row { FilledIconButton(onClick = onShoot, modifier = Modifier.size(64.dp)) { Icon(Icons.Filled.PhotoCamera, contentDescription = stringResource(R.string.photo_shoot)) } }
        }
    }
}
