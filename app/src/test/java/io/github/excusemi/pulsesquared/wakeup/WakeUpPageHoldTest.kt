package io.github.excusemi.pulsesquared.wakeup

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Review 12-18: on a phone with no lock screen the "Are you awake?" page, opened full screen, lights the screen
 * unlocked. The 2-minute look at the phone in use (and the timer at the answer's end) took that for the person using
 * the phone and ended the awake check as up: the alarm never rang again. The page's own lit screen is no sign; an
 * answer on the page or using the phone outside it still is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WakeUpPageHoldTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val sum = WakeUpProof.Sum(20, 22)
    private var kept = Wake()
    private lateinit var controller: WakeUpController

    private val noPort = object : WakeUpController.Port {
        override fun keepRunning() = Unit
        override fun snoozeAlarm(at: Instant?) = Unit
        override fun backupAlarm(at: Instant?) = Unit
        override fun record(r: WakeUpRecord) = Unit
        override fun capped(alarm: Instant) = Unit
        override fun missed(alarm: Instant) = Unit
        override fun replan() = Unit
    }

    private fun shared(c: WakeUpController?) =
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, c)

    @Before fun setUp() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        PageHold.current = PageHold()
        controller = WakeUpController(noPort, object : WakeUpController.Memory {
            override fun load() = kept
            override fun save(w: Wake) { kept = w }
        }, machine = { WakeUpMachine(snoozes = 1, awakeCheck = true) { sum } })
        shared(controller)
        // A phone with no lock screen.
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        screen(on = false)
    }

    @After fun tearDown() { shared(null); PageHold.current = PageHold() }

    private fun screen(on: Boolean) = shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(on)

    private fun set(s: WakeState) { kept = Wake(s); controller.reload(); ShadowLooper.idleMainLooper() }

    /** The check asked 2 min ago, settled long since: the answer's time is up now. */
    private val asked: WakeState.AwakeCheck = Instant.now().let { now ->
        val stopped = now - Duration.ofMinutes(10)
        WakeState.AwakeCheck(now - Duration.ofMinutes(15), stopped, stopped + WakeUpMachine.AWAKE_HOUR, stopped,
            asked = now - WakeUpMachine.ANSWER - Duration.ofSeconds(1))
    }

    /** The service running in the awake check, its question posted full screen with the screen off, and the page it opens. */
    private fun askShown(): Pair<WakeUpService, org.robolectric.android.controller.ActivityController<WakeUpActivity>> {
        set(asked.copy(asked = null))
        val service = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        set(asked)
        // The page opens and lights the screen, unlocked.
        val page = Robolectric.buildActivity(WakeUpActivity::class.java).setup()
        screen(on = true)
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
        return service to page
    }

    /** As the service's timer at the answer's end does: the phone in use is looked at, then the tick. */
    private fun answerTimeUp(service: WakeUpService) {
        service.inUseSign()
        controller.handle(WakeEvent.Tick)
        ShadowLooper.idleMainLooper()
    }

    @Test fun theQuestionShownAndUntouchedIsNoSignTheAlarmRingsAgain() {
        val (service, _) = askShown()
        // The broadcasts of the page lighting the screen ended nothing.
        assertTrue(controller.state.value is WakeState.AwakeCheck)
        // The 2-minute look: the page's lit screen is not the phone in use.
        service.inUseSign()
        assertTrue((controller.state.value as WakeState.AwakeCheck).asked != null)
        answerTimeUp(service)
        val again = controller.state.value as WakeState.Ringing
        assertEquals(asked.until, again.awakeUntil)
    }

    @Test fun thePageClosedUntouchedStillHoldsTheLitScreen() {
        val (service, page) = askShown()
        // The page goes away by itself (the screen stays lit): still not the person.
        page.pause().stop()
        answerTimeUp(service)
        assertTrue(controller.state.value is WakeState.Ringing)
    }

    @Test fun answeredOnThePageIsAwake() {
        val (_, page) = askShown()
        page.get().onUserInteraction()
        controller.handle(WakeEvent.Answer)
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun usingAnotherAppIsAwake() {
        val (service, page) = askShown()
        // Home from the page (a touch, then the page stops), then another app: the phone in use is a sign of being up.
        page.get().onUserInteraction()
        page.pause().stop()
        service.inUseSign()
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun unlockedAgainByThePersonIsAwake() {
        val (_, page) = askShown()
        // The screen goes off and the person turns it on: Android's "user present" is theirs.
        screen(on = false)
        page.pause().stop()
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        ShadowLooper.idleMainLooper()
        screen(on = true)
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun holdRules() {
        var t = 0L
        val h = PageHold { t }
        assertFalse(h.holds)
        // A post with the screen on (the person on the phone) holds nothing; shown, the page does.
        h.posted(fullScreen = true, screenOff = false)
        assertFalse(h.holds)
        h.started()
        assertTrue(h.holds)
        h.stopped(screenOff = false, locked = false, timeoutMs = 30_000)
        assertFalse(h.holds)
        // No full screen (no permission): the screen is not ours.
        h.posted(fullScreen = false, screenOff = true)
        assertFalse(h.holds)
        // Posted with the screen off: held a short grace until the page starts; a page that never shows holds nothing after it.
        h.posted(fullScreen = true, screenOff = true)
        assertTrue(h.holds)
        t += PageHold.GRACE_MS + 1
        assertFalse(h.holds)
        h.started(); h.stopped(screenOff = false, locked = false, timeoutMs = 30_000)
        assertFalse("a page started after the grace lit nothing", h.holds)
        // Lit by the post, closed by itself with no lock screen: held until the screen timeout after the close.
        h.posted(fullScreen = true, screenOff = true)
        h.started()
        t += 60_000
        h.stopped(screenOff = false, locked = false, timeoutMs = 30_000)
        assertTrue(h.holds)
        t += 30_000 + PageHold.MARGIN_MS - 1
        assertTrue(h.holds)
        t += 1
        assertFalse("the screen on past its timeout: someone uses the phone", h.holds)
        // With a lock screen up at the close: nothing held, an unlock is the person's.
        h.posted(fullScreen = true, screenOff = true)
        h.started(); h.stopped(screenOff = false, locked = true, timeoutMs = 30_000)
        assertFalse(h.holds)
        // The screen going off ends the hold.
        h.posted(fullScreen = true, screenOff = true)
        h.started(); h.stopped(screenOff = false, locked = false, timeoutMs = 30_000)
        h.screenOff()
        assertFalse(h.holds)
        // A touch on the page: shown it still holds, closed it does not.
        h.posted(fullScreen = true, screenOff = true)
        h.started(); h.touched()
        assertTrue("shown, a touch does not count the page as use", h.holds)
        h.stopped(screenOff = false, locked = false, timeoutMs = 30_000)
        assertFalse(h.holds)
        assertFalse(WakeSigns.phoneInUse(interactive = true, locked = false, pageHolds = true))
        assertTrue(WakeSigns.phoneInUse(interactive = true, locked = false, pageHolds = false))
    }

    @Test fun theTimerAndThePollSkipTheUntouchedQuestion() {
        askShown()
        // The 2-minute poll and the timer at the answer's end, as scheduled by the service.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMinutes(2).plusSeconds(5))
        val again = controller.state.value as WakeState.Ringing
        assertEquals(asked.until, again.awakeUntil)
    }

    @Test fun thePollCountsAnotherApp() {
        val (_, page) = askShown()
        page.get().onUserInteraction()
        page.pause().stop()
        // The answer's timer comes first here: it looks at the phone in use before the tick.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMinutes(2).plusSeconds(5))
        assertEquals(WakeState.Idle, controller.state.value)
    }

    /** Rang with the screen off, the page shown (over [locked]'s lock screen), proven on the watch: the awake check, settled, the page closed by itself with the screen on. */
    private fun provenOnTheWatch(locked: Boolean): WakeUpService {
        val now = Instant.now()
        val alarm = now - Duration.ofMinutes(10)
        set(WakeState.Checking(alarm, now - Duration.ofMinutes(9), now - Duration.ofMinutes(9)))
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)
        val service = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        set(WakeState.Ringing(alarm, now - Duration.ofMinutes(4), WakeUpProof.WatchButton(3), 0, stillInBed = true, reRings = 1))
        val page = Robolectric.buildActivity(WakeUpActivity::class.java).setup()
        screen(on = true)
        val stopped = now - Duration.ofMinutes(2)
        set(WakeState.AwakeCheck(alarm, stopped, stopped + WakeUpMachine.AWAKE_HOUR, stopped))
        page.pause().stop()
        return service
    }

    @Test fun aLockScreenPhoneUnlockedAfterAWatchProofIsAwake() {
        provenOnTheWatch(locked = true)
        assertTrue(controller.state.value is WakeState.AwakeCheck)
        // The person unlocks: theirs, not the page's.
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun noLockScreenAfterAWatchProofHoldsUntilTheScreenTimeout() {
        android.provider.Settings.System.putInt(context.contentResolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, 30_000)
        val service = provenOnTheWatch(locked = false)
        // The lit screen right after the close is the page's.
        service.inUseSign()
        assertTrue(controller.state.value is WakeState.AwakeCheck)
        // Still on past the screen timeout: someone is using the phone.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(30_000 + PageHold.MARGIN_MS + 1))
        service.inUseSign()
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun aPageThatNeverShowsHoldsOnlyItsGrace() {
        set(asked.copy(asked = null))
        Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        // Asked with the screen off; the full-screen page never opens.
        set(asked)
        assertTrue(PageHold.current.holds)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(PageHold.GRACE_MS + 1))
        // The person turns the screen on and unlocks: a sign of being up.
        screen(on = true)
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun theScreenOffHeardByTheServiceEndsTheHold() {
        val (_, page) = askShown()
        page.pause().stop()
        assertTrue(PageHold.current.holds)
        // Only the broadcast: the power state is read again later.
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        ShadowLooper.idleMainLooper()
        assertFalse(PageHold.current.holds)
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun noHoldIsLeftAfterTheAlarmIsDone() {
        val (service, page) = askShown()
        page.pause().stop()
        assertTrue(PageHold.current.holds)
        // Answered on the watch: idle, the service stops; the hold goes with it.
        controller.handle(WakeEvent.Answer)
        ShadowLooper.idleMainLooper()
        assertFalse(PageHold.current.holds)
        // A hold left by a dead service is cleared by the next one too.
        PageHold.current.posted(fullScreen = true, screenOff = true)
        Robolectric.buildService(WakeUpService::class.java).create()
        assertFalse(PageHold.current.holds)
        service.onDestroy()
    }

    @Test fun stillInBedClosedByTheWatchLeavesNoSignInTheCheck() {
        // "Still in bed?" posted with the screen off, proven on the watch without a touch, the page closes, the screen
        // stays lit: at the quiet stretch's end the check rings again instead of taking the lit screen for use.
        val now = Instant.now()
        set(WakeState.Checking(now - Duration.ofMinutes(12), now - Duration.ofMinutes(10), now - Duration.ofMinutes(10)))
        val service = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        set(WakeState.Ringing(now - Duration.ofMinutes(12), now - Duration.ofMinutes(6), WakeUpProof.WatchButton(3), 0, stillInBed = true, reRings = 1))
        val page = Robolectric.buildActivity(WakeUpActivity::class.java).setup()
        screen(on = true)
        val dismissed = now - Duration.ofMinutes(5) - Duration.ofSeconds(1)
        set(WakeState.Checking(now - Duration.ofMinutes(12), dismissed, dismissed, reRings = 1))
        page.pause().stop()
        service.inUseSign()
        controller.handle(WakeEvent.Tick)
        assertTrue((controller.state.value as WakeState.Ringing).stillInBed)
    }
}
