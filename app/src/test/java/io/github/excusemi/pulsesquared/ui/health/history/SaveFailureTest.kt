package io.github.excusemi.pulsesquared.ui.health.history

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A failed workout save keeps a kind of error, never the exception's English text (review 12-18 slice 13 L1). */
@RunWith(RobolectricTestRunner::class)
class SaveFailureTest {
    @Test fun storageFullIsItsOwnKind() {
        assertEquals(SaveFailure.NO_SPACE, SaveFailure.of(java.io.IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(SaveFailure.NO_SPACE, SaveFailure.of(java.io.IOException("x", android.system.ErrnoException("write", android.system.OsConstants.ENOSPC))))
    }

    @Test fun theFolderAndTheRest() {
        assertEquals(SaveFailure.FOLDER, SaveFailure.of(java.io.IOException("Strava_2026.fit")))
        assertEquals(SaveFailure.FOLDER, SaveFailure.of(SecurityException("no access")))
        assertEquals(SaveFailure.OTHER, SaveFailure.of(IllegalStateException("no samples")))
    }

    @Test fun anIoErrorAsACause() {
        assertEquals(SaveFailure.FOLDER, SaveFailure.of(IllegalStateException("x", java.io.IOException("y"))))
    }
}
