package io.github.excusemi.pulsesquared.multiwatch.harness

import io.github.excusemi.pulsesquared.session.OpenedWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Where the opened watch is around one operation on watch A. */
enum class FocusCase {
    /** B is opened before the operation starts. */
    B_BEFORE,

    /** A is opened when it starts; B is opened while it runs (at its midway point). */
    B_DURING,

    /** A is opened while it runs; B is opened after it ended: nothing more may happen. */
    B_AFTER,

    /** No watch is opened (the Devices page). */
    NONE,

    /** A third watch that is away is opened. */
    OFFLINE,
}

/**
 * Runs [op] (an operation on watch [a]) once per [FocusCase], the opened watch moved to [b] before, during and after it,
 * none opened, and an offline watch opened. [op] calls its `midway` once at a point where it waits (a latch): the
 * DURING case moves the focus there. Each case's effects ([TwoWatches.Recorder.work] of [kinds]) must not be empty and
 * must all carry A; after the operation, moving the focus must add none. Returns each case's effects.
 */
suspend fun TwoWatches.focusSweep(
    a: String,
    b: String,
    kinds: Set<TwoWatches.Kind> = setOf(TwoWatches.Kind.WRITE, TwoWatches.Kind.PLUGIN, TwoWatches.Kind.ACTION, TwoWatches.Kind.LET_GO, TwoWatches.Kind.DIAL, TwoWatches.Kind.STORE),
    cases: List<FocusCase> = FocusCase.entries,
    op: suspend (midway: suspend () -> Unit) -> Unit,
): Map<FocusCase, List<TwoWatches.Effect>> {
    val offline = "CC:00:00:00:00:09"
    val la = label(a)
    val out = LinkedHashMap<FocusCase, List<TwoWatches.Effect>>()
    for (case in cases) {
        focus(if (case == FocusCase.B_DURING || case == FocusCase.B_AFTER) a else null)
        when (case) {
            FocusCase.B_BEFORE -> focus(b)
            FocusCase.NONE -> OpenedWatch.close()
            FocusCase.OFFLINE -> focus(offline)
            else -> {}
        }
        forgetCaches()
        val mark = recorder.mark()
        var midwayRan = false
        op {
            midwayRan = true
            if (case == FocusCase.B_DURING) focus(b)
        }
        val effects = recorder.work(mark, kinds)
        if (case == FocusCase.B_AFTER) {
            val after = recorder.mark()
            focus(b)
            focus(null)
            focus(a)
            assertEquals("$case: moving the focus after the operation replays nothing", emptyList<TwoWatches.Effect>(), recorder.work(after, kinds))
        }
        if (case == FocusCase.B_DURING) assertTrue("$case: the operation reached its midway point", midwayRan)
        assertTrue("$case: the operation on $la had an effect", effects.isNotEmpty())
        assertEquals("$case: every effect is $la's: $effects", emptyList<TwoWatches.Effect>(), effects.filter { it.watch != la })
        out[case] = effects
    }
    focus(null)
    return out
}
