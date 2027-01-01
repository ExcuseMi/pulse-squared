package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.WatchIds
import org.avmedia.gshockapi.io.IdleTimeoutRule

/**
 * When the library may put a watch's own idle timeout (0x3A) back to 15 s, which a reset of the watch sets to 6 s: only
 * on an always connected watch, and not in the quiet night (it waits until that is over).
 */
object IdleTimeoutSetup {
    fun allowed(address: String): Boolean =
        WatchRoles.of(address) == WatchRoles.Role.ALWAYS_CONNECTED && NightGuard.holdsNow(WatchIds.of(address)) == null

    fun install() {
        IdleTimeoutRule.allowed = ::allowed
    }
}
