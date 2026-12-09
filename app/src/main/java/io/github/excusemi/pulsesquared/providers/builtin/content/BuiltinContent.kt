package io.github.excusemi.pulsesquared.providers.builtin.content

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.core.ConditionSpec
import io.github.excusemi.pulsesquared.providers.core.ContentSpec
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SlotKind

/**
 * The app's own watch content as providers (role CONTENT, the default owner of their slots): the automatic watch face
 * (`app:autoface`: the face and its item), tide (`app:tide`: the tide ports, and its facts), world time
 * (`app:worldtime`: the world cities) and the wake-up alarms (`app:wakeup`: the alarm it uses as a backup). Never shown
 * as plugins: they show by name.
 */
class BuiltinContent(private val res: () -> Resources?) : ProviderSupplier {
    override fun providers(): List<Provider> {
        val r = res()
        fun name(id: Int, fallback: String) = r?.let { runCatching { it.getString(id) }.getOrNull() } ?: fallback
        return listOf(
            // The face and its item are set by a routine now: "Routines" on On the watch.
            Provider(AUTOFACE, name(R.string.rt_title, "Routines"), setOf(Role.CONTENT),
                content = listOf(ContentSpec(setOf(SlotKind.FACE, SlotKind.CUSTOM_ITEM)))),
            Provider(TIDE, name(R.string.tide_title, "Tide"), setOf(Role.CONTENT, Role.CONDITION),
                content = listOf(ContentSpec(setOf(SlotKind.TIDE_PORT))),
                conditions = listOf(
                    ConditionSpec(TideFacts.HIGH, name(R.string.content_tide_fact_high, "High tide within 1 h")),
                    ConditionSpec(TideFacts.LOW, name(R.string.content_tide_fact_low, "Low tide within 1 h")),
                    ConditionSpec(TideFacts.AREA, name(R.string.content_tide_fact_area, "In the tide area"), name(R.string.content_tide_fact_area_about, "").ifEmpty { null }),
                )),
            Provider(WORLDTIME, name(R.string.worldtime_title, "World time"), setOf(Role.CONTENT), content = listOf(ContentSpec(setOf(SlotKind.WORLD_CITY)))),
            Provider(WAKEUP, name(R.string.wakealarm_title, "Wake-up alarms"), setOf(Role.CONTENT), content = listOf(ContentSpec(setOf(SlotKind.ALARM)))),
        )
    }

    companion object {
        val AUTOFACE = ProviderId("app:autoface")
        val TIDE = ProviderId("app:tide")
        val WORLDTIME = ProviderId("app:worldtime")
        val WAKEUP = ProviderId("app:wakeup")

        /** The reason of the automatic tide port write. */
        const val REASON_NEAREST_PORT = "nearest port"
    }
}
