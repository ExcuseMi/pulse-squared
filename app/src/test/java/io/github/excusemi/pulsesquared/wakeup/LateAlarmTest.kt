package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsContent
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsEvents
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsUi
import io.github.excusemi.pulsesquared.ui.alarms.LATE_TAG
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** Without exact alarms the wake-up is still set (inexact), with a persistent notification and a note at the page's top. */
@RunWith(RobolectricTestRunner::class)
class LateAlarmTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = context.getSystemService(AlarmManager::class.java)
    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    @Before fun clear() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("wake_up_notice", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun allow() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    @Test fun notAllowedStillSetsTheAlarmAndSaysSo() {
        WakeUpStore(context).saveAlarms(listOf(WakeAlarm("wake-1", time = LocalTime.of(6, 45), level = WakeLevel.WATCH_THEN_PHONE)))
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val r = WakeUpRuntime.replan(context, ZonedDateTime.now())
        assertTrue(r is WakeUpScheduler.Result.NotAllowed)
        val at = (r as WakeUpScheduler.Result.NotAllowed).next.instant.toEpochMilli()
        val fire = shadowOf(manager).scheduledAlarms.firstOrNull { it.triggerAtTime == at }
        assertNotNull(fire)
        assertEquals(WakeUpRuntime.ACTION_FIRE, shadowOf(fire!!.operation).savedIntent.action)
        val n = shadowOf(notifications).getNotification(LateAlarmNotice.ID)
        assertNotNull(n)
        assertTrue(n.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull(n.contentIntent)
        assertEquals("Wake-up alarm may be late: allow Alarms & reminders", LateAlarmNotice.LINE)

        // Allowed again: exact, the notification goes.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(WakeUpRuntime.replan(context, ZonedDateTime.now()) is WakeUpScheduler.Result.Planned)
        assertNull(shadowOf(notifications).getNotification(LateAlarmNotice.ID))
    }

    @Test fun thePageSaysSoAtTheTop() {
        var taps = 0
        rule.setContent {
            AlarmsContent(AlarmsUi(alarms = listOf(WakeAlarm("wake-1")), late = true), AlarmsEvents(onAllowExact = { taps++ }))
        }
        rule.onNodeWithTag(LATE_TAG).assertIsDisplayed().performClick()
        assertEquals(1, taps)
        // Above the alarms.
        val late = rule.onNodeWithTag(LATE_TAG).fetchSemanticsNode().boundsInRoot.top
        val alarms = rule.onNodeWithTag("wakealarms").fetchSemanticsNode().boundsInRoot.top
        assertTrue(late < alarms)
    }
}
