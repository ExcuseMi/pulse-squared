package io.github.excusemi.pulsesquared.log

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Each part of the app gets the time its coroutines worked, on whatever thread, and none of another part's. */
class WorkTimeTest {
    private val clock = WorkTime.clock
    private val pool = Executors.newFixedThreadPool(3).asCoroutineDispatcher()

    /** Each thread's own time: it moves only where [work] says so. */
    private val spent = ThreadLocal.withInitial { 0L }
    private fun work(ms: Long) { spent.set(spent.get() + ms * 1_000_000) }

    /** All parts, once the pool's threads are done: a thread counts its last piece just after the coroutine's end is known. */
    private fun counted(): Map<String, Long> {
        pool.close()
        assertTrue((pool.executor as ExecutorService).awaitTermination(10, TimeUnit.SECONDS))
        return WorkTime.all()
    }

    @Before fun setUp() {
        WorkTime.resetForTest()
        WorkTime.clock = { spent.get() }
    }

    @After fun tearDown() {
        WorkTime.clock = clock
        WorkTime.resetForTest()
        pool.close()
    }

    @Test fun aPartInsideAnotherCountsForItselfOnly() = runBlocking {
        withContext(pool + WorkTime("outer")) {
            work(100)
            withContext(WorkTime("inner")) { work(20); delay(5); work(3) }
            work(1)
            runBlocking { work(400) }
        }
        work(5_000)
        assertEquals(mapOf("outer" to 501L, "inner" to 23L), counted())
    }

    @Test fun whatIsStartedFromItCountsAndTheThreadIsFreeAfterIt() = runBlocking {
        val part = CoroutineScope(pool + WorkTime("part"))
        List(20) { part.async { work(10); delay(1); launch { work(2) }; work(1) } }.forEach { it.await() }
        List(20) { CoroutineScope(pool).async { work(1_000) } }.forEach { it.await() }
        part.coroutineContext[kotlinx.coroutines.Job]!!.let { it.children.forEach { c -> c.join() } }
        assertEquals(mapOf("part" to 260L), counted())
    }
}
