package io.github.excusemi.pulsesquared.routine.live

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job

/**
 * What runs only for the routines (collectors, loops, timers), by name: with no routine on [running] is empty, so the
 * routines cost no battery by themselves (IdleRoutinesTest keeps it so).
 */
object RoutineWork {
    private val jobs = ConcurrentHashMap<String, Job>()

    /** [job] counts as [name] until it ends. */
    fun track(name: String, job: Job): Job {
        jobs[name] = job
        job.invokeOnCompletion { jobs.remove(name, job) }
        return job
    }

    fun running(): Set<String> = jobs.filterValues { it.isActive }.keys.toSet()
}
