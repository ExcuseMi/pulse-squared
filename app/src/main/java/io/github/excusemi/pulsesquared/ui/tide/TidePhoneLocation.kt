package io.github.excusemi.pulsesquared.ui.tide

import android.content.Context
import io.github.excusemi.pulsesquared.services.PhonePosition
import io.github.excusemi.pulsesquared.services.PositionNeed
import io.github.excusemi.pulsesquared.tide.PhoneFix

/** The phone's rough position for the Tide page: a coarse fix is enough (the sea point is a grid cell of a few km). */
object TidePhoneLocation {
    private const val FRESH_MS = 6 * 60 * 60 * 1000L

    /** The newest known position when it is recent, else one current fix; never a wait without end. */
    suspend fun fix(context: Context): PhoneFix {
        if (!PhonePosition.granted(context)) return PhoneFix.NoPermission
        val last = PhonePosition.newest(context)
        val fix = last?.takeIf { it.ageMs() < FRESH_MS } ?: PhonePosition.fresh(context, PositionNeed.ROUGH) ?: last
        return fix?.let { PhoneFix.At(it.lat, it.lon) } ?: PhoneFix.Unavailable
    }
}
