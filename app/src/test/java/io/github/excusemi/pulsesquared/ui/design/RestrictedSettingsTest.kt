package io.github.excusemi.pulsesquared.ui.design

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a refusal or a return from notification access reads as Android's restricted settings. */
class RestrictedSettingsTest {
    @Test fun refusedAtOnceOnARestrictedApp() {
        assertTrue(RestrictedSettings.refusedUnseen(33, granted = false, rationale = false, elapsedMs = 80, restricted = true))
        assertTrue(RestrictedSettings.refusedUnseen(35, granted = false, rationale = false, elapsedMs = 80, restricted = null))
    }

    @Test fun notRestricted() {
        // Before Android 13, granted, a reason to explain, a person's tap, or an app from a store.
        assertFalse(RestrictedSettings.refusedUnseen(32, granted = false, rationale = false, elapsedMs = 80, restricted = true))
        assertFalse(RestrictedSettings.refusedUnseen(33, granted = true, rationale = false, elapsedMs = 80, restricted = true))
        assertFalse(RestrictedSettings.refusedUnseen(33, granted = false, rationale = true, elapsedMs = 80, restricted = true))
        assertFalse(RestrictedSettings.refusedUnseen(33, granted = false, rationale = false, elapsedMs = 2500, restricted = true))
        assertFalse(RestrictedSettings.refusedUnseen(33, granted = false, rationale = false, elapsedMs = 80, restricted = false))
    }

    @Test fun backFromAccessWithoutIt() {
        assertTrue(RestrictedSettings.accessBlocked(33, granted = false, restricted = true))
        assertTrue(RestrictedSettings.accessBlocked(34, granted = false, restricted = null))
        assertFalse(RestrictedSettings.accessBlocked(33, granted = true, restricted = true))
        assertFalse(RestrictedSettings.accessBlocked(33, granted = false, restricted = false))
        assertFalse(RestrictedSettings.accessBlocked(31, granted = false, restricted = true))
    }
}
