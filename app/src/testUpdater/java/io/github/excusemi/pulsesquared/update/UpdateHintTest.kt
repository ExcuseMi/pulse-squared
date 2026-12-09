package io.github.excusemi.pulsesquared.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quiet new-version dot: on until the row was seen for that version, back only for a newer one; the what's new line. */
class UpdateHintTest {
    @Test(timeout = 5_000) fun theDotShowsUntilSeenAndComesBackForANewerVersion() {
        assertFalse("nothing waits", UpdateHint.dot(null, null))
        assertFalse("nothing waits, an old one seen", UpdateHint.dot(null, 40))
        assertTrue("a new build, never seen", UpdateHint.dot(41, null))
        var seen = UpdateHint.seen(41, null)
        assertEquals(41, seen)
        assertFalse("seen: gone", UpdateHint.dot(41, seen))
        assertTrue("a newer build: back", UpdateHint.dot(42, seen))
        seen = UpdateHint.seen(42, seen)
        assertFalse(UpdateHint.dot(42, seen))
        // An older download (a newer one was seen before) never lowers what was seen, nor shows the dot.
        assertEquals(42, UpdateHint.seen(41, 42))
        assertFalse(UpdateHint.dot(41, 42))
        assertNull(UpdateHint.seen(null, null))
    }

    @Test(timeout = 5_000) fun whatsNewIsOneShortLine() {
        assertNull(UpdateHint.whatsNew(null))
        assertNull(UpdateHint.whatsNew("  \n "))
        // The github release: a wrapped first paragraph, its first sentence; the checksum line is never it.
        val body = "First public release of Pulse Squared: health data and sleep for the DW-H5600,\nGBX-H5600 and GM-H5600. Install the APK.\n\n" +
            "SHA-256 (pulse-squared-0.1.9.apk): " + "a".repeat(64)
        assertEquals("First public release of Pulse Squared: health data and sleep for the DW-H5600, GBX-H5600 and GM-H5600.", UpdateHint.whatsNew(body))
        // Markdown: a heading skipped, a list's first item, emphasis dropped; a version's dots do not end the sentence.
        assertEquals("Watch alarms sync in 0.1.9 faster.", UpdateHint.whatsNew("## What's new\n\n- **Watch alarms** sync in 0.1.9 faster.\n- Sleep fixes"))
        // update.json's notes: a plain line.
        assertEquals("Fixes the sleep chart", UpdateHint.whatsNew("Fixes the sleep chart"))
        assertNull("only a checksum", UpdateHint.whatsNew("sha256: " + "b".repeat(64)))
        val long = UpdateHint.whatsNew("word ".repeat(60))!!
        assertTrue(long.length <= 120 && long.endsWith("..."))
    }
}
