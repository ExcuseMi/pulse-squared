package io.github.excusemi.pulsesquared.events

import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** An event writer whose clock the test moves: what is due at once runs in the call, the rest waits for [tick]. */
class HandWriter : ScheduledThreadPoolExecutor(1) {
    val waiting = ArrayList<Pair<Long, Runnable>>()
    override fun execute(command: Runnable) = command.run()
    override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
        waiting += unit.toMillis(delay) to command
        return super.schedule(Runnable { }, 0, TimeUnit.MILLISECONDS)
    }
    fun tick() { val due = waiting.toList(); waiting.clear(); due.forEach { it.second.run() } }
}
