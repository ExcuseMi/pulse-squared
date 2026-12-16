package io.github.excusemi.pulsesquared.remotehelp

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "open" while the app is not on screen brings it to the front first; when Android does not let it, the answer says so. */
class RemoteUiFrontTest {
    @Test fun theAppIsBroughtToTheFront() = runTest {
        var shown = false
        var starts = 0
        assertNull(RemoteUi.front(start = { starts++; shown = true; true }, shown = { shown }))
        assertEquals(1, starts)
    }

    @Test fun anAppAlreadyInFrontIsNotStartedAgain() = runTest {
        var starts = 0
        assertNull(RemoteUi.front(start = { starts++; true }, shown = { true }))
        assertEquals(0, starts)
    }

    @Test fun whenAndroidKeepsItBehindTheAnswerSaysOpenItFirst() = runTest {
        val why = RemoteUi.front(start = { true }, shown = { false })
        assertTrue(why, why!!.contains("not on screen") && why.contains("open it on the phone first"))
        val refused = RemoteUi.front(start = { false }, shown = { false })
        assertTrue(refused, refused!!.contains("open it on the phone first"))
    }
}
