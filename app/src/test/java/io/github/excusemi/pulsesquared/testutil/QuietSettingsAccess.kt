package io.github.excusemi.pulsesquared.testutil

import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Settings access for a real plugin hub that tells of no mismatch. A plain relaxed mock's flow ends at once, which a shared
 * flow never does: the hub's follower then throws, and a later coroutine test in the same JVM fails for it.
 */
fun quietSettingsAccess(): WatchSettingsAccess =
    mockk<WatchSettingsAccess>(relaxed = true) { every { readBack.mismatches } returns MutableSharedFlow() }
