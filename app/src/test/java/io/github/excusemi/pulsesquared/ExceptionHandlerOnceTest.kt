package io.github.excusemi.pulsesquared

import org.junit.Assert.assertSame
import org.junit.Test

/** Review 12-18 slice 01 L1: the uncaught-exception handler is installed once per process, not at every activity. */
class ExceptionHandlerOnceTest {
    @Test fun aSecondActivityDoesNotWrapTheHandlerAgain() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            MainActivity.handlerInstalled.set(false)
            MainActivity.setupGlobalExceptionHandler()
            val first = Thread.getDefaultUncaughtExceptionHandler()
            MainActivity.setupGlobalExceptionHandler()
            assertSame(first, Thread.getDefaultUncaughtExceptionHandler())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }
}
