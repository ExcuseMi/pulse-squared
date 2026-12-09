package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import kotlin.random.Random

/** What the person must do to stop the alarm. Pure state; inputs come from live sensors or the alarm screen only. */
sealed interface WakeUpProof {
    val complete: Boolean

    /** Steps counted by the phone while the alarm rings. */
    data class Steps(val needed: Int, val count: Int = 0) : WakeUpProof {
        init { require(needed > 0 && count >= 0) }
        override val complete get() = count >= needed
    }

    /** The phone held upright and still for [HOLD]. */
    data class Upright(val since: Instant? = null, val heldMs: Long = 0, override val complete: Boolean = false) : WakeUpProof {
        fun sample(at: Instant, uprightAndStill: Boolean): Upright = when {
            complete -> this
            !uprightAndStill -> Upright()
            since == null || at < since -> Upright(at)
            Duration.between(since, at) >= HOLD -> copy(heldMs = HOLD.toMillis(), complete = true)
            else -> copy(heldMs = Duration.between(since, at).toMillis())
        }

        companion object { val HOLD: Duration = Duration.ofSeconds(10) }
    }

    /** A sum typed on the alarm screen. [wrong]: the last answer was not right. */
    data class Sum(val a: Int, val b: Int, override val complete: Boolean = false, val wrong: Boolean = false) : WakeUpProof {
        fun submit(value: Int) = if (complete) this else copy(complete = value == a + b, wrong = value != a + b)

        companion object {
            fun random(random: Random = Random.Default) = Sum(random.nextInt(12, 50), random.nextInt(12, 50))
        }
    }

    /** Presses of a button on the connected watch. */
    data class WatchButton(val needed: Int, val count: Int = 0) : WakeUpProof {
        init { require(needed > 0 && count >= 0) }
        override val complete get() = count >= needed
        fun press() = copy(count = (count + 1).coerceAtMost(needed))
    }

    /** True when [next] is a later reading of this same proof (a stale callback or another proof is not). */
    fun sameAs(next: WakeUpProof): Boolean = when (this) {
        is Steps -> next is Steps && next.needed == needed
        is Upright -> next is Upright
        is Sum -> next is Sum && next.a == a && next.b == b
        is WatchButton -> next is WatchButton && next.needed == needed
    }

    companion object {
        /**
         * The proof for one ringing. One the phone cannot check now (no step sensor or no activity permission, no
         * accelerometer, no watch connected) becomes a sum, so the alarm can always be stopped.
         */
        fun choose(kind: ProofKind, steps: Int, presses: Int, canSteps: Boolean, canUpright: Boolean, watchConnected: Boolean, random: Random = Random.Default): WakeUpProof =
            when {
                kind == ProofKind.STEPS && canSteps -> Steps(steps)
                kind == ProofKind.UPRIGHT && canUpright -> Upright()
                kind == ProofKind.WATCH_BUTTON && watchConnected -> WatchButton(presses)
                else -> Sum.random(random)
            }
    }
}
