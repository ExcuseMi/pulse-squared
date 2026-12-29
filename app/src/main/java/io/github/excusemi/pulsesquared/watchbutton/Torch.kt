package io.github.excusemi.pulsesquared.watchbutton

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** What the torch is at a press: [on] now; [available] false while a camera uses it. */
data class TorchNow(val on: Boolean, val available: Boolean)

/** Pure: the torch's next state, or why it cannot change. */
object TorchRule {
    /** A step's choice as the state it asks: on, off, or null to toggle (no choice, older steps). */
    fun want(choice: String?): Boolean? = when (choice) {
        io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.TORCH_ON -> true
        io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.TORCH_OFF -> false
        else -> null
    }

    fun whyNot(hasFlash: Boolean, now: TorchNow): String? = when {
        !hasFlash -> io.github.excusemi.pulsesquared.log.StepReasons.NO_FLASHLIGHT
        !now.available -> io.github.excusemi.pulsesquared.log.StepReasons.CAMERA_BUSY
        else -> null
    }

    /** The reason of a refused change, in the log's words. */
    fun whyOf(e: Throwable): String = when ((e as? CameraAccessException)?.reason) {
        CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> io.github.excusemi.pulsesquared.log.StepReasons.CAMERA_BUSY
        CameraAccessException.CAMERA_DISABLED -> io.github.excusemi.pulsesquared.log.StepReasons.CAMERA_OFF
        null -> "not switched (${e.javaClass.simpleName})"
        else -> "the camera is not reachable"
    }
}

/**
 * The phone's flashlight on the watch button: turns it on when off, off when on (CameraManager's torch mode, no
 * permission needed). Its state is followed from the first press on, so a torch turned off elsewhere is known.
 */
object Torch {
    @Volatile private var state: TorchNow? = null
    @Volatile private var id: String? = null
    @Volatile private var first: CompletableDeferred<Unit>? = null

    /**
     * The watch [target] pressed: switched, or one log line why not and the failure buzz. Throws with why for the
     * press's Recent row. [want]: the state a routine's step asks (null: the other way round); already so, nothing changes.
     */
    suspend fun press(context: Context, target: String?, want: Boolean? = null) {
        val c = context.applicationContext
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camera = runCatching { cameraId(cm) }.getOrNull()
        if (camera != null) follow(cm, camera)
        val now = state ?: TorchNow(on = false, available = true)
        if (want != null && now.available && now.on == want) {
            AppLog.log(LogSource.App, "Phone Finder: flashlight already ${if (want) "on" else "off"}")
            return
        }
        val why = TorchRule.whyNot(camera != null, now)
            ?: runCatching { cm.setTorchMode(camera!!, !now.on) }.exceptionOrNull()?.let(TorchRule::whyOf)
        if (why == null) {
            state = now.copy(on = !now.on)
            AppLog.log(LogSource.App, "Phone Finder: flashlight turned ${if (now.on) "off" else "on"}")
            return
        }
        AppLog.log(LogSource.App, "Phone Finder: flashlight not switched: $why")
        runCatching {
            io.github.excusemi.pulsesquared.routine.live.AppActions.buzzResult(c, target, false,
                c.getString(R.string.torch_buzz_failed), c.getString(R.string.torch_action))
        }
        error(why)
    }

    private fun cameraId(cm: CameraManager): String? = id ?: cm.cameraIdList.firstOrNull {
        cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    }.also { id = it }

    /** Follows the torch from now on; the first time waits shortly for its state (Android tells it at once). */
    private suspend fun follow(cm: CameraManager, camera: String) {
        val wait = synchronized(this) {
            first ?: CompletableDeferred<Unit>().also { d ->
                first = d
                cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == camera) { state = TorchNow(enabled, true); d.complete(Unit) }
                    }
                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (cameraId == camera) { state = TorchNow(false, false); d.complete(Unit) }
                    }
                }, Handler(Looper.getMainLooper()))
            }
        }
        withTimeoutOrNull(500) { wait.await() }
    }
}
