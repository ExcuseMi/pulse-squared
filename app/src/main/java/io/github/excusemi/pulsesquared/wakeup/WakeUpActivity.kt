package io.github.excusemi.pulsesquared.wakeup

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme

/**
 * The alarm screen, over the lock screen. It only shows the state and passes the person's answer and Snooze on;
 * the ringing itself is [WakeUpService]'s, so closing this screen never silences the alarm. Each phase that needs the
 * person has its page: the ring (proof, snooze, hold to turn off), the watch's buzz (Stop; "I'm awake" when it buzzes
 * again in the awake check) and "Are you awake?" (in the awake check, or at the alarm's time); any other state closes it.
 */
class WakeUpActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge to edge on every Android version (as the main screen): the page gets the keyboard's insets and keeps Check above it.
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Back does not stop an alarm that needs proof.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = Unit })
        val controller = WakeUpRuntime.controller(this)
        // Opened from the notification that stood in for the service: the screen is visible, so the service may start now.
        if (controller.state.value.let { it is WakeState.Ringing || it is WakeState.Asking }) WakeUpService.ensure(this)
        setContent {
            PulseSquaredTheme {
                val state by controller.state.collectAsState()
                val ringing = state as? WakeState.Ringing
                val buzzing = state as? WakeState.Buzzing
                val asked = (state as? WakeState.AwakeCheck)?.asked
                val asking = state as? WakeState.Asking
                // The watch buzzes: Stop here too, and in the awake hour "I'm awake" (the page used to close at once).
                if (buzzing != null) WakeUpBuzzContent(
                    WakeUpRuntime.clock(this, buzzing.alarm), WakeUpNotifications.buzzNote(this, buzzing), again = buzzing.awakeUntil != null,
                    onAwake = { controller.handle(WakeEvent.Answer) },
                    onStop = { controller.handle(WakeEvent.Stop) },
                )
                else if (asked != null) AwakeAskContent(
                    WakeUpRuntime.clock(this, asked + WakeUpMachine.ANSWER),
                    onAwake = { controller.handle(WakeEvent.Answer) },
                    onNoMoreAsks = { controller.handle(WakeEvent.NoMoreAsks) },
                )
                else if (asking != null) AwakeAskContent(
                    WakeUpRuntime.clock(this, asking.asked + WakeUpMachine.ANSWER), alarm = WakeUpRuntime.clock(this, asking.alarm),
                    onAwake = { controller.handle(WakeEvent.Answer) },
                )
                else if (ringing == null) LaunchedEffect(Unit) { finish() }
                else WakeUpAlarmContent(
                    ringing, WakeUpRuntime.clock(this, ringing.alarm),
                    watchConnected = WakeUpRuntime.watchReachable(this),
                    onSum = { answer -> (ringing.proof as? WakeUpProof.Sum)?.let { controller.handle(WakeEvent.Proof(it.submit(answer))) } },
                    onSnooze = { controller.handle(WakeEvent.Snooze) },
                    onTurnOff = {
                        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Wake-up: turned off by holding the button, without the proof")
                        controller.handle(WakeEvent.TurnOff())
                    },
                )
            }
        }
    }

    // The page shown is no sign of the phone in use ([PageHold]); a touch on it, or leaving it by hand, is the person's.
    override fun onStart() {
        super.onStart()
        PageHold.current.started()
    }

    override fun onStop() {
        val timeout = runCatching { android.provider.Settings.System.getLong(contentResolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT) }.getOrDefault(30_000L)
        PageHold.current.stopped(
            screenOff = getSystemService(android.os.PowerManager::class.java)?.isInteractive == false,
            locked = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false,
            timeoutMs = timeout,
        )
        super.onStop()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        PageHold.current.touched()
    }
}
