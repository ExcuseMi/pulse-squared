package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import kotlin.math.abs
import kotlin.math.sqrt

/** Interprets readings received while one alarm is active. Historical step totals never count as proof. */
class PhoneStepProof(needed: Int, count: Int = 0) {
    var proof = WakeUpProof.Steps(needed, count.coerceIn(0, needed))
        private set
    private var baseline: Long? = null

    fun sample(total: Long): WakeUpProof.Steps {
        if (total < 0) return proof
        val previous = baseline
        baseline = total
        // A reboot or sensor reset establishes a new baseline instead of adding old steps.
        if (previous == null || total < previous) return proof
        val added = (total - previous).coerceAtMost((proof.needed - proof.count).toLong()).toInt()
        proof = proof.copy(count = proof.count + added)
        return proof
    }
}

/** Accelerometer readings in m/s². Upright means the top of the phone points upwards. */
class PhoneUprightProof {
    var proof = WakeUpProof.Upright()
        private set
    private var previous: Sample? = null

    private data class Sample(val x: Float, val y: Float, val z: Float, val at: Instant)

    fun sample(at: Instant, x: Float, y: Float, z: Float): WakeUpProof.Upright {
        val old = previous
        previous = Sample(x, y, z, at)
        val magnitude = sqrt(x * x + y * y + z * z)
        val valid = x.isFinite() && y.isFinite() && z.isFinite()
        // Gaps cannot establish stillness: require continuous readings no more than one second apart.
        val continuous = old != null && at > old.at && at <= old.at.plusSeconds(1)
        val movement = if (old == null) Float.POSITIVE_INFINITY else
            sqrt((x - old.x) * (x - old.x) + (y - old.y) * (y - old.y) + (z - old.z) * (z - old.z))
        val upright = y > 7f && abs(x) < 4f && abs(z) < 4f && magnitude in 8f..11.5f
        proof = proof.sample(at, valid && continuous && upright && movement < 0.8f)
        return proof
    }
}

/**
 * While the person walks (the steps proof counts) the phone's sound is hushed, so the alarm is not carried loud through
 * the house; vibration and the watch go on. No new step for [QUIET] and the sound returns. Pure.
 */
class WalkingHush {
    private var lastStep: Instant? = null

    /** Steps were added at [at]. Returns true when this step starts the hush. */
    fun step(at: Instant): Boolean {
        val started = !hushed(at)
        lastStep = at
        return started
    }

    fun hushed(at: Instant): Boolean = lastStep?.let { at < it.plus(QUIET) } ?: false

    /** When the sound returns without a new step; null when not hushed. */
    fun until(): Instant? = lastStep?.plus(QUIET)

    companion object { val QUIET: java.time.Duration = java.time.Duration.ofSeconds(20) }
}
