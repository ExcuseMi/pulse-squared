package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.battery.BatteryScale
import org.avmedia.gshockapi.io.WatchCondition

/** Decoders for raw watch answers ("0x28 06 1D ..."): variables never carry raw hex. */
object WatchDecoders {
    private val hexByte = Regex("^[0-9A-Fa-f][0-9A-Fa-f]$")

    /** "0x1F 00 42 .." or "1F 00 42 .." to the byte values; null when any token is not a hex byte. */
    fun bytes(raw: String): List<Int>? {
        val tokens = raw.trim().split(' ', '\t').filter { it.isNotEmpty() }.toMutableList()
        if (tokens.isEmpty()) return null
        tokens[0] = tokens[0].removePrefix("0x").removePrefix("0X")
        if (!tokens.all { hexByte.matches(it) }) return null
        return tokens.map { it.toInt(16) }
    }

    /** True for text that is just a hex dump ("0x1D 00 01 ..."), which must never go out as a value. */
    fun looksLikeRawHex(text: String): Boolean {
        val t = text.trim()
        return t.startsWith("0x", ignoreCase = true) && bytes(t) != null
    }

    // Watch condition (request 0x28) of the H5600 family: [1] battery 1..7, a step 0..6 here (WatchCondition.h5600BatteryStep), [2] temperature.
    private val BATTERY_LABELS = listOf("CHG", "LOW", "1", "2", "3", "4", "HIGH")

    data class Condition(val batteryLevel: Int?, val temperature: Int?) {
        val batteryLabel: String? get() = batteryLevel?.let { BATTERY_LABELS[it] }

        /** 0..6 to 0..100 percent. */
        val batteryPercent: Int? get() = batteryLevel?.let { BatteryScale.percent(it) }
    }

    /** Raw 1 CHG, 2 LOW, 3-6 = 1-4 bars, 7 HIGH, as steps 0 to 6. Raw 0 and above 7 give no level; a short or wrong answer gives null. */
    fun h5600Condition(answer: String?): Condition? {
        val b = answer?.let { bytes(it) } ?: return null
        if (b.size < 3 || b[0] != 0x28) return null
        val level = WatchCondition.h5600BatteryStep(b[1])
        val temp = b[2].let { if (it > 127) it - 256 else it }.takeIf { it in -40..80 }
        return Condition(level, temp)
    }

    /**
     * Version answer (request 0x20, "0x20 23 07 00 12 ..."): the bytes after the code, as hex pairs. [firmwareState]
     * decodes the main software byte. Null for a wrong answer.
     */
    fun versionRaw(answer: String?): String? {
        val b = answer?.let { bytes(it) } ?: return null
        if (b.size < 2 || b[0] != 0x20) return null
        return b.drop(1).joinToString(" ") { "%02X".format(it) }
    }

    /** Answer to a raw setting request: all bytes as hex pairs. Not implemented yet. */
    fun rawAnswer(answer: String?, code: Int): String? {
        val b = answer?.let { bytes(it) } ?: return null
        if (b.size < 2 || b[0] != code) return null
        return b.joinToString(" ") { "%02X".format(it) }
    }

    /** The H5600 family's main software version ("18", [org.avmedia.gshockapi.io.H5600Version]); null without a readable answer. */
    fun firmwareState(answer: String?): String? {
        val b = answer?.let { bytes(it) } ?: return null
        return org.avmedia.gshockapi.io.H5600Version.decode(ByteArray(b.size) { b[it].toByte() })?.let(org.avmedia.gshockapi.io.H5600Version::text)
    }

    /** Home-time daylight saving (request 1D 00: "1D 00 01 DST0 DST1 ..."): bit 0 = DST on. */
    fun dstHomeOn(raw: String?): Boolean? {
        val b = raw?.let { bytes(it) } ?: return null
        if (b.size < 5 || b[0] != 0x1D) return null
        return b[3] and 1 == 1
    }

    /** Whether [raw] is the watch's 0x1F answer for world city [index] (whatever its name bytes). */
    fun worldCityAnswered(raw: String?, index: Int): Boolean {
        val b = raw?.let { bytes(it) } ?: return false
        return b.size >= 2 && b[0] == 0x1F && b[1] == index
    }

    /**
     * World city name from a 0x1F answer ("1F <index> <ASCII name> 00 ..."). Slots without a city return
     * garbage; a name is accepted only when the index matches and every byte is a letter, digit, space or . - '.
     */
    fun worldCityName(raw: String?, index: Int): String? {
        val b = raw?.let { bytes(it) } ?: return null
        if (b.size < 3 || b[0] != 0x1F || b[1] != index) return null
        val name = StringBuilder()
        for (v in b.drop(2)) {
            if (v == 0) break
            val c = v.toChar()
            if (!(c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == ' ' || c == '.' || c == '-' || c == '\'')) return null
            name.append(c)
        }
        return name.toString().trim().takeIf { s -> s.any { it.isLetter() } }
    }
}
