package io.github.excusemi.pulsesquared.autolight

import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesCodec

/** What auto light sets: on or off, with the light duration (a position in the watch's list, as before). */
data class LightValue(val on: Boolean, val duration: Int)

/** Light values as value rules: on or off, each with its duration. Pure. */
object LightRules {
    fun encode(v: LightValue) = (if (v.on) "on|" else "off|") + v.duration

    fun decode(s: String): LightValue? {
        val on = when (s.substringBefore('|')) { "on" -> true; "off" -> false; else -> return null }
        return LightValue(on, s.substringAfter('|', "0").toIntOrNull() ?: 0)
    }

    fun save(r: ValueRules<LightValue>) = ValueRulesCodec.encode(r, ::encode)
    fun load(text: String?) = ValueRulesCodec.decode(text, ::decode)
}
