package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Those who ask for a check while one waits for its turn share it; each gets one that started after it asked. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedTurnsTest {
    private val turns = SharedTurns()
    /** Each run in the order it started; it ends when its gate opens. */
    private val gates = mutableListOf<CompletableDeferred<Boolean>>()

    @After fun tearDown() { unmockkAll(); PerWatch.resetForTest() }

    private fun TestScope.ask(key: String = "a") = launch(start = CoroutineStart.UNDISPATCHED) {
        turns.run(key) { CompletableDeferred<Boolean>().also { gates += it }.await() }
    }

    @Test fun thoseWhoAskDuringARunShareTheNextOne() = runTest {
        val first = ask()
        val others = List(3) { ask() }
        runCurrent()
        assertEquals(1, gates.size)
        gates[0].complete(true); runCurrent()
        assertTrue(first.isCompleted)
        // The run that was going on when they asked is not theirs.
        assertTrue(others.none { it.isCompleted })
        assertEquals(2, gates.size)
        // Asked while the shared run is going on: a run of its own after it.
        val late = ask(); runCurrent()
        gates[1].complete(true); runCurrent()
        assertTrue(others.all { it.isCompleted })
        assertFalse(late.isCompleted)
        assertEquals(3, gates.size)
        gates[2].complete(true); runCurrent()
        assertTrue(late.isCompleted)
    }

    @Test fun aCancelledAskerLeavesTheRunToTheOthers() = runTest {
        ask()
        val a = ask(); val b = ask(); val c = ask()
        // One that waits, then the one that does the work for the rest.
        a.cancel(); runCurrent()
        gates[0].complete(true); runCurrent()
        assertEquals(2, gates.size)
        b.cancel(); runCurrent()
        assertFalse(c.isCompleted)
        assertEquals("c runs it itself", 3, gates.size)
        gates[2].complete(true); runCurrent()
        assertTrue(c.isCompleted)
    }

    @Test fun aRunThatSwallowsItsCancellationDoesNotCount() = runTest {
        ask()
        var runs = 0
        val hang = CompletableDeferred<Unit>()
        fun swallowing() = launch(start = CoroutineStart.UNDISPATCHED) {
            turns.run("a") { runs++; if (runs == 1) runCatching { hang.await() }; true }
        }
        val a = swallowing(); val b = swallowing()
        gates[0].complete(true); runCurrent()
        assertEquals(1, runs)
        a.cancel(); runCurrent()
        assertEquals(2, runs)
        assertTrue(b.isCompleted)
    }

    @Test fun afterAllWereCancelledTheNextAskStillRuns() = runTest {
        ask()
        ask().cancel(); runCurrent()
        val next = ask()
        gates[0].complete(true); runCurrent()
        assertEquals(2, gates.size)
        gates[1].complete(true); runCurrent()
        assertTrue(next.isCompleted)
    }

    @Test fun aFailedRunIsTriedByTheNextAndWatchesDoNotShare() = runTest {
        ask()
        val a = ask(); val b = ask(); val other = ask("b")
        gates[0].complete(true); runCurrent()
        gates[1].complete(false); runCurrent()
        assertTrue(a.isCompleted); assertFalse(b.isCompleted)
        assertEquals(3, gates.size)
        gates[2].complete(true); runCurrent()
        assertTrue(b.isCompleted); assertFalse(other.isCompleted)
        gates[3].complete(true); runCurrent()
        assertTrue(other.isCompleted)
    }

    /** After a health read four ask at once: the check that runs and one for the three that wait. */
    @Test fun fourChecksOfTheRoutinesAtOnceAreTwo() = runBlocking {
        val memory = object : KeyValueStore {
            override fun get(key: String): String? = null
            override fun put(key: String, value: String) = Unit
            override fun delete(key: String) = Unit
            override fun keys(): Set<String> = emptySet()
        }
        val app = mockk<android.content.Context>(relaxed = true)
        every { app.applicationContext } returns app
        val checks = AtomicInteger()
        val started = CountDownLatch(1); val go = CountDownLatch(1)
        mockkObject(WhileRunner)
        every { WhileRunner.store(any()) } answers {
            if (checks.incrementAndGet() == 1) { started.countDown(); go.await(20, TimeUnit.SECONDS) }
            WhileStore(WatchStore(memory))
        }
        PerWatch.linkUp("AA:BB:CC:DD:EE:81")
        val first = async(Dispatchers.IO) { WhileRunner.check(app) }
        assertTrue(started.await(20, TimeUnit.SECONDS))
        // Undispatched: each stands in the queue before the first one ends.
        val others = List(3) { async(start = CoroutineStart.UNDISPATCHED) { WhileRunner.check(app) } }
        go.countDown()
        (others + first).awaitAll()
        assertEquals(2, checks.get())
    }
}
