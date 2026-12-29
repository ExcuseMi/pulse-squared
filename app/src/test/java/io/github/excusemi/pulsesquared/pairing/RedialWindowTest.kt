package io.github.excusemi.pulsesquared.pairing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.multiwatch.harness.FakeClock
import io.github.excusemi.pulsesquared.session.CompanionPresence
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkHolders
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkRedial
import io.github.excusemi.pulsesquared.session.LinksBeforeInstall
import io.github.excusemi.pulsesquared.session.WatchList
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.IGShockAPI
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A watch out of reach: each attempt gives up after 20 s. The first tries make two, the later ones one unless the watch is asked for. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [33])
class RedialWindowTest {
    private val address = "AA:BB:CC:DD:EE:42"
    private val clock = FakeClock()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val min = 60_000L
    /** When each attempt started. */
    private val attempts = mutableListOf<Long>()
    private lateinit var c: CompanionDeviceCoordinator
    private lateinit var repository: GShockRepository

    @Before fun setUp() {
        KeepConnected.resetForTest(address)
        LinkKeeper.resetForTest()
        clock.install()
        shadowOf(context.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        // Companion presence reports this watch.
        LinkHolders.record(address, CompanionPresence.Available)
        repository = mockk(relaxed = true)
        every { repository.isConnectedTo(any()) } returns false
        coEvery { repository.waitForConnection(address) } coAnswers {
            attempts += clock.now()
            delay(20_000)
            throw IllegalStateException("no connection in time")
        }
        c = CompanionDeviceCoordinator(context, repository).also {
            it.coordinatorScope = CoroutineScope(SupervisorJob() + clock.dispatcher)
            it.clock = clock::now
        }
    }

    @After fun tearDown() {
        LinkHolders.resetForTest()
        WatchList.hide()
        LinksBeforeInstall.release()
        c.coordinatorScope.cancel()
        RedialAlarm.cancel(context, address)
        RedialAlarm.release(address)
        clock.uninstall()
        KeepConnected.resetForTest()
        LinkKeeper.resetForTest()
    }

    private fun awake() = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()?.isHeld == true

    /** Runs the redial of a watch that dropped 25 min ago from its try with index [n]. */
    private fun redial(n: Int) = LinkRedial.Plan(clock.now() - 25 * min, firstTry = n).also { c.startRedial(address, it, now = true) }

    @Test fun theFirstTwoTriesMakeTwoAttempts() {
        for (n in 0..1) {
            attempts.clear()
            redial(n)
            clock.advance(45_000)
            assertEquals("try ${n + 1}", 2, attempts.size)
        }
    }

    @Test fun aLaterTryMakesOneAndThePhoneSleepsAtOnce() {
        val plan = redial(2)
        clock.advance(19_000)
        assertTrue("held during the try", awake())
        clock.advance(1_500)
        assertEquals(1, attempts.size)
        assertFalse("let go as the try ends", awake())
        assertTrue("the next wait runs", plan.dueAt > clock.now())
        clock.advance(plan.dueAt - clock.now() - 1_000)
        assertEquals(1, attempts.size)
    }

    @Test fun theGapsStayAsTheyWere() {
        redial(2)
        clock.advance(40 * min)
        // Dropped 25 min ago: the gaps before tries 4, 5 and later (5, 10, 10 min), each after the one attempt.
        val gaps = attempts.zipWithNext { a, b -> (b - a) / min }
        assertEquals(gaps.toString(), listOf(5L, 10L, 10L), gaps.take(3))
    }

    @Test fun aWatchAskedForDuringALaterTryGetsTheFullWindow() {
        redial(6)
        clock.advance(10_000)
        c.reconnectNow(address)
        clock.advance(35_000)
        assertEquals(2, attempts.size)
    }

    @Test fun aWatchAskedForInTheWaitGetsTheFullWindowOnce() {
        val plan = redial(6)
        clock.advance(25_000)
        assertEquals(1, attempts.size)
        c.reconnectNow(address)
        clock.advance(45_000)
        assertEquals("the asked try makes two", 3, attempts.size)
        clock.advance(plan.dueAt - clock.now() + 45_000)
        assertEquals("the one after it one again", 4, attempts.size)
    }

    @Test fun aReconnectAskedForWithoutARedialHasTheFullWindow() {
        c.reconnectNow(address)
        clock.advance(45_000)
        assertEquals(2, attempts.size)
    }

    @Test fun aProcessStartedAnewBeginsWithTheFullWindow() {
        c.onRedialAlarm(address)
        clock.advance(45_000)
        assertEquals(2, attempts.size)
    }

    /** The watch came back just before the only attempt ends: its presence event joins the try, which then goes on. */
    @Test fun aPresenceEventOrATapDuringALaterTryKeepsTheSecondAttempt() {
        for (trigger in listOf<() -> Unit>({ c.onDeviceAppeared(address) }, { c.connectNow(address) })) {
            attempts.clear()
            redial(6)
            clock.advance(19_300)
            trigger()
            clock.advance(25_000)
            assertEquals(2, attempts.size)
            clock.advance(min)
        }
    }

    /** The attempts of each try from here on, [n] tries. */
    private fun attemptsOfTheNext(plan: LinkRedial.Plan, n: Int) = List(n) {
        clock.advance(plan.dueAt - clock.now() - 100)
        attempts.clear()
        clock.advance(45_000)
        attempts.size
    }

    @Test fun triesThatOnlyWaitedAreNoneOfTheFirstTwo() = heldTries(
        hold = { WatchList.show(); WatchList.pairingStarted() }, release = { WatchList.hide() })

    @Test fun triesHeldForAnUpdateAreNoneOfTheFirstTwo() = heldTries(
        hold = { LinksBeforeInstall.hold() }, release = { LinksBeforeInstall.release() })

    private fun heldTries(hold: () -> Unit, release: () -> Unit) {
        hold()
        val plan = LinkRedial.Plan(clock.now())
        val start = clock.now()
        c.startRedial(address, plan, now = false)
        clock.advance(4 * min)
        assertEquals("no dial", 0, attempts.size)
        assertEquals("both counted for the gaps", 2, plan.n)
        assertEquals("the third gap, as before", start + 8 * min, plan.dueAt)
        release()
        assertEquals(listOf(2, 2, 1), attemptsOfTheNext(plan, 3))
    }

    @Test fun anAskInTheLastAttemptIsForTheNextTryOnce() {
        for (trigger in listOf<() -> Unit>({ c.reconnectNow(address) }, { c.connectNow(address) }, { c.onDeviceAppeared(address) })) {
            attempts.clear()
            // Not one that asks companion presence again (index 6 does): its event would be taken for the echo.
            val plan = redial(7)
            clock.advance(10_000)
            c.reconnectNow(address)
            // The second and last attempt runs.
            clock.advance(20_000)
            assertEquals(2, attempts.size)
            trigger()
            clock.advance(12_000)
            assertEquals("no third attempt", 2, attempts.size)
            assertEquals(listOf(2, 1, 1), attemptsOfTheNext(plan, 3))
        }
    }

    /** Index 2 asks companion presence again as it starts: the event that follows joins this try and lengthens no other. */
    @Test fun theEchoOfTheAppsOwnReArmGivesOnlyTheRunningTryTheFullWindow() {
        for (at in listOf(5_000L, 25_000L)) {
            attempts.clear()
            val plan = redial(2)
            clock.advance(5_000)
            c.onDeviceAppeared(address)
            clock.advance(at - 5_000 + 1)
            CompanionDeviceEventGate.resetForTest()
            if (at > 5_000) c.onDeviceAppeared(address)
            clock.advance(40_000)
            assertEquals(2, attempts.size)
            assertEquals(listOf(1), attemptsOfTheNext(plan, 1))
        }
    }

    /** Before Android 12 only the app's scan can report the watch: without it each try keeps both attempts. */
    @Test @Config(sdk = [28], application = android.app.Application::class) fun withoutPresenceAndScanEveryTryIsFull() {
        LinkHolders.resetForTest()
        every { repository.getAssociationsWithNames(any()) } returns listOf(IGShockAPI.Association(address, "CASIO GBX-H5600"))
        val app = shadowOf(context as android.app.Application)
        val location = shadowOf(context.getSystemService(android.location.LocationManager::class.java))
        app.grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        fun attemptsOfATry(): Int { attempts.clear(); redial(6); clock.advance(45_000); return attempts.size }
        location.setLocationEnabled(false)
        runBlocking { c.syncAssociations() }
        assertEquals("no scan", 2, attemptsOfATry())
        // Location on alone starts nothing, and a try does not either.
        location.setLocationEnabled(true)
        assertEquals("still no scan", 2, attemptsOfATry())
        verify(exactly = 0) { repository.startFallbackScan(any(), any(), any()) }
        runBlocking { c.syncAssociations() }
        assertEquals("the scan runs", 1, attemptsOfATry())
        location.setLocationEnabled(false)
        assertEquals("Location went off", 2, attemptsOfATry())
        location.setLocationEnabled(true)
        app.denyPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        assertEquals("not allowed to scan", 2, attemptsOfATry())
        verify(exactly = 1) { repository.startFallbackScan(any(), any(), any()) }
    }
}
