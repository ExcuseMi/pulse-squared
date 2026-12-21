package io.github.excusemi.pulsesquared.ui.device

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Test

/** Watch controls: the sheet closed right after a tap keeps its view models until their write reached the watch. */
@OptIn(ExperimentalCoroutinesApi::class)
class SheetHoldsTest {
    private val scope = TestScope(StandardTestDispatcher())

    private class Writing : SheetWrites {
        val done = CompletableDeferred<Unit>()
        override suspend fun settled() = done.await()
    }

    @Test fun theStoreIsClearedOnlyAfterTheWriteEnded() {
        val holds = SheetHolds(scope)
        val vm = Writing()
        holds.hold(vm); holds.hold(vm)
        var cleared = 0
        holds.closed { cleared++ }
        scope.runCurrent()
        assertEquals("cleared while the write is on its way", 0, cleared)
        vm.done.complete(Unit)
        scope.runCurrent()
        assertEquals(1, cleared)
    }

    @Test fun nothingHeldClearsAtOnce() {
        var cleared = 0
        SheetHolds(scope).closed { cleared++ }
        assertEquals(1, cleared)
    }

    @Test fun aWriteThatHangsIsLetGo() {
        val holds = SheetHolds(scope)
        holds.hold(Writing())
        var cleared = 0
        holds.closed { cleared++ }
        scope.advanceTimeBy(SheetHolds.MAX_MS + 1)
        scope.runCurrent()
        assertEquals(1, cleared)
    }
}
