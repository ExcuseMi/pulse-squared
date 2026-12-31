package io.github.excusemi.pulsesquared.pairing

import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A link the library brought back by itself is initialised once; an initialised link is never initialised again. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class LinkInitialiseTest {
    private val address = "AA:BB:CC:DD:EE:01"

    /** The coordinator on the test's virtual clock: a [delay] of the test lets everything due by then run first. */
    private fun TestScope.coordinator(repository: GShockRepository) =
        CompanionDeviceCoordinator(mockk(relaxed = true), repository).also {
            it.coordinatorScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        }

    private fun TestScope.setup(initMs: Long = 0): Pair<GShockRepository, CompanionDeviceCoordinator> {
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(address) } returns true
        coEvery { repository.waitForConnection(address) } coAnswers { if (initMs > 0) delay(initMs) }
        return repository to coordinator(repository)
    }

    /** Waits for the coordinator's launched attempts to end. */
    private suspend fun settle() = delay(400)

    @Test fun aLinkReadyWithNoAttemptRunningIsInitialisedOnce() = runTest {
        val (repository, coordinator) = setup()
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 1) { repository.waitForConnection(address) }
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 1) { repository.waitForConnection(address) }
    }

    @Test fun aTriggerOnAConnectedUninitialisedLinkInitialisesItAndALaterOneSkips() = runTest {
        val (repository, coordinator) = setup()
        coordinator.connectNow(address)
        settle()
        coVerify(exactly = 1) { repository.waitForConnection(address) }
        coordinator.connectNow(address)
        settle()
        coVerify(exactly = 1) { repository.waitForConnection(address) }
    }

    @Test fun racingTriggersAndTheReadyEventGiveOneInitialise() = runTest {
        val (repository, coordinator) = setup(initMs = 300)
        coordinator.connectNow(address)
        coordinator.connectNow(address)
        coordinator.onLinkReady(address)
        delay(100)
        coordinator.onLinkReady(address)
        coordinator.connectNow(address)
        delay(600)
        coVerify(exactly = 1) { repository.waitForConnection(address) }
    }

    @Test fun aDropClearsTheFlagAndTheNextLinkIsInitialisedAgain() = runTest {
        val (repository, coordinator) = setup()
        coordinator.onLinkReady(address)
        settle()
        coordinator.onLinkDropped(address)
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 2) { repository.waitForConnection(address) }
    }

    @Test fun aLinkReadyWhileAnAttemptWaitsIsInitialisedByThatAttemptOnly() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        var up = false
        every { repository.isConnectedTo(address) } answers { up }
        val coordinator = coordinator(repository)
        // The normal reconnect: the attempt waits, the link comes up, its ready event arrives during the wait.
        coEvery { repository.waitForConnection(address) } coAnswers { delay(100); up = true; coordinator.onLinkReady(address); delay(100) }
        coordinator.connectNow(address)
        delay(600)
        coVerify(exactly = 1) { repository.waitForConnection(address) }
    }

    @Test fun aConnectionStartedClearsTheFlagAndTheReadyEventInitialisesTheLinkAgain() = runTest {
        val (repository, coordinator) = setup()
        coordinator.onLinkReady(address)
        settle()
        assertTrue(coordinator.isInitialised(address))
        // Through the library's event, as the app receives it.
        org.avmedia.gshockapi.ProgressEvents.onNext("ConnectionStarted", null, address)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(coordinator.isInitialised(address))
        coordinator.onLinkReady(address)
        settle()
        assertTrue(coordinator.isInitialised(address))
        coVerify(exactly = 2) { repository.waitForConnection(address) }
    }

    @Test fun aWaitThatReturnsWithTheLinkDownSetsNoFlag() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        var up = true
        every { repository.isConnectedTo(address) } answers { up }
        coEvery { repository.waitForConnection(address) } coAnswers { delay(50); up = false }
        val coordinator = coordinator(repository)
        coordinator.onLinkReady(address)
        settle()
        assertFalse(coordinator.isInitialised(address))
        coVerify(exactly = 1) { repository.waitForConnection(address) }
        coVerify(exactly = 0) { repository.disconnect(address) }
    }

    @Test fun aNewLinkDuringTheInitialiseGetsNoFlagThenItsOwnInitialise() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(address) } returns true
        val coordinator = coordinator(repository)
        var calls = 0
        var flaggedAfterFirst: Boolean? = null
        coEvery { repository.waitForConnection(address) } coAnswers {
            calls++
            if (calls == 1) {
                // Link 1 drops while it is initialised; the library brings up link 2, its ready event finds the attempt running.
                delay(50)
                coordinator.onLinkDropped(address)
                coordinator.onConnectionStarted(address)
                coordinator.onLinkReady(address)
                delay(50)
            } else flaggedAfterFirst = coordinator.isInitialised(address)
        }
        coordinator.onLinkReady(address)
        delay(600)
        // The first initialise marked nothing; link 2 got its own and is marked.
        coVerify(exactly = 2) { repository.waitForConnection(address) }
        assertFalse(flaggedAfterFirst!!)
        assertTrue(coordinator.isInitialised(address))
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 2) { repository.waitForConnection(address) }
    }

    /** The old link's init runs on past its end; the watch's return joins that attempt; the new link still gets its own. */
    @Test fun aRelinkThatJoinedTheOldAttemptIsInitialisedWhenThatEnds() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        var up = true
        every { repository.isConnectedTo(address) } answers { up }
        val coordinator = coordinator(repository)
        val oldEnds = kotlinx.coroutines.CompletableDeferred<Unit>()
        var calls = 0
        coEvery { repository.waitForConnection(address) } coAnswers { if (++calls == 1) oldEnds.await() }
        coordinator.onConnectionStarted(address)
        coordinator.connectNow(address)
        delay(100)
        up = false
        coordinator.onLinkDropped(address)
        // Seen again: joins the attempt still running. Then the new link comes up.
        coordinator.connectNow(address)
        coordinator.onConnectionStarted(address)
        up = true
        coordinator.onLinkReady(address)
        delay(100)
        coVerify(exactly = 1) { repository.waitForConnection(address) }
        oldEnds.complete(Unit)
        settle()
        coVerify(exactly = 2) { repository.waitForConnection(address) }
        coVerify(exactly = 0) { repository.disconnect(address) }
        assertTrue(coordinator.isInitialised(address))
    }

    /** The old link drops before its attempt began: the attempt runs on the new link, and one initialise is enough. */
    @Test fun aRelinkBeforeTheOldAttemptBeganIsInitialisedOnce() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        var up = true
        every { repository.isConnectedTo(address) } answers { up }
        val coordinator = coordinator(repository)
        coordinator.onConnectionStarted(address)
        coordinator.connectNow(address)
        up = false
        coordinator.onLinkDropped(address)
        coordinator.connectNow(address)
        coordinator.onConnectionStarted(address)
        up = true
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 1) { repository.waitForConnection(address) }
        assertTrue(coordinator.isInitialised(address))
    }

    @Test fun aSecondConnectionStartedWithoutADropIsANewLink() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(address) } returns true
        val coordinator = coordinator(repository)
        var calls = 0
        coEvery { repository.waitForConnection(address) } coAnswers {
            if (++calls == 1) { coordinator.onConnectionStarted(address); delay(50); coordinator.onConnectionStarted(address) }
        }
        coordinator.connectNow(address)
        delay(600)
        coVerify(exactly = 2) { repository.waitForConnection(address) }
        assertTrue(coordinator.isInitialised(address))
    }

    @Test fun aReadyEventWithTheLinkGoneDialsNothingAndReleasesNothing() = runTest {
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(address) } returns false
        val coordinator = coordinator(repository)
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 0) { repository.waitForConnection(address) }
        coVerify(exactly = 0) { repository.disconnect(address) }
    }

    @Test fun aFailedInitialiseOnTheReadyPathIsOneTryWithoutARelease() = runTest {
        val (repository, coordinator) = setup()
        coEvery { repository.waitForConnection(address) } coAnswers { error("refused") }
        coordinator.onLinkReady(address)
        settle()
        coVerify(exactly = 1) { repository.waitForConnection(address) }
        coVerify(exactly = 0) { repository.disconnect(address) }
        assertFalse(coordinator.isInitialised(address))
    }

    @Test fun theReadyPathRunsInABackgroundWindowForAKeptWatch() = runTest {
        val (repository, coordinator) = setup()
        var background: Boolean? = null
        coEvery { repository.waitForConnection(address) } coAnswers { background = io.github.excusemi.pulsesquared.session.BackgroundConnection.activeFor(address) }
        assertFalse(io.github.excusemi.pulsesquared.session.WatchRoles.isSync(address))
        coordinator.onLinkReady(address)
        settle()
        assertTrue(background!!)
    }

    @Test fun aSyncWatchsReadyPathInitialisesOnceInABackgroundWindow() = runTest {
        val roles = io.github.excusemi.pulsesquared.session.WatchRoles
        val name = roles.nameOf; val keep = roles.canKeep
        roles.nameOf = { "DW-H5600" }; roles.canKeep = { false }
        try {
            assertTrue(roles.isSync(address))
            val (repository, coordinator) = setup()
            var background: Boolean? = null
            coEvery { repository.waitForConnection(address) } coAnswers { background = io.github.excusemi.pulsesquared.session.BackgroundConnection.activeFor(address) }
            coordinator.onLinkReady(address)
            settle()
            coordinator.onLinkReady(address)
            settle()
            coVerify(exactly = 1) { repository.waitForConnection(address) }
            coVerify(exactly = 0) { repository.disconnect(address) }
            assertTrue(background!!)
            assertTrue(coordinator.isInitialised(address))
        } finally {
            roles.nameOf = name; roles.canKeep = keep
        }
    }
}
