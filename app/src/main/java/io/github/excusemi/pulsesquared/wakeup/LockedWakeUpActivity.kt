package io.github.excusemi.pulsesquared.wakeup

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The page of the notification that rings a wake-up before the first unlock after a restart
 * ([LockedWakeUp.ringByNotice]): the time and Stop. Direct boot aware: it reads nothing kept behind the lock. It closes
 * when the notification no longer rings (stopped, over, or unlocked: the full alarm has its own page).
 */
class LockedWakeUpActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val alarm = LockedWakeUp.ringingByNotice(this)
        if (alarm == null) { finish(); return }
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            while (LockedWakeUp.ringingByNotice(this@LockedWakeUpActivity) == alarm) delay(1_000)
            finish()
        }
        setContent {
            PulseSquaredTheme {
                WakeUpBuzzContent(
                    WakeUpNotifications.lockedClock(this, alarm), stringResource(R.string.wakeup_locked_text), again = false,
                    onStop = { LockedWakeUp.noticeStopped(this, alarm); finish() },
                )
            }
        }
    }
}
