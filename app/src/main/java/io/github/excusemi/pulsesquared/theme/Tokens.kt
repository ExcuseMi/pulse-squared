package io.github.excusemi.pulsesquared.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The colours of design/tokens.json, the one place they are set. TokensMatchJsonTest fails when the two differ:
 * a palette change is an edit of the JSON and of this file. No gradients; the one teal is the accent.
 */
@Immutable
data class SwPalette(
    val bg: Color,
    val surface: Color,
    val line: Color,
    val fg: Color,
    val muted: Color,
    /**
     * Values (and their labels) kept from an earlier read that are not the watch's now: clearly lighter, near halfway
     * between [fg] and [surface], and still at least 4.5:1 on [surface] (light 4.5:1 at 42 %, dark 4.5:1 at halfway).
     * Back to [fg] and [muted] once read again.
     */
    val stale: Color,
    val accent: Color,
    val onAccent: Color,
    /** Measures: each one keeps its colour on every screen, on marks only (bars, lines, dots, icons); text never wears it. */
    val heart: Color,
    val steps: Color,
    val sleep: Color,
    val tide: Color,
    /** Waiting, low battery, warnings; never a series colour. */
    val signal: Color,
    /**
     * The battery's middle level, on the glyph's fill and the graph's line only, never text: yellower than [signal] in
     * light mode, where that reads as brown (3.3:1 on [surface], 3.0:1 on [bg]: enough for a graphic).
     */
    val batteryWarn: Color,
    /** Sleep stages on every screen: one blue ramp, darker is deeper, and awake in amber (checked for colour-blind and normal vision). */
    val stageAwake: Color,
    val stageRem: Color,
    val stageLight: Color,
    val stageDeep: Color,
    /** Activities, fixed per activity (never by rank); any further type is [actOther]. */
    val actWalk: Color,
    val actCycle: Color,
    val actRun: Color,
    val actOther: Color,
    /** Heart rate zones 1 to 5, light to hard: grey, blue, green, orange, the heart's rose. */
    val zone1: Color,
    val zone2: Color,
    val zone3: Color,
    val zone4: Color,
    val zone5: Color,
) {
    /** The colour of zone [zone] (1 to 5); zone 0 (below zone 1) is [line]. */
    fun zone(zone: Int): Color = when (zone) { 1 -> zone1; 2 -> zone2; 3 -> zone3; 4 -> zone4; 5 -> zone5; else -> line }

    /** The colours by their name in tokens.json. */
    fun byName(): Map<String, Color> = mapOf(
        "bg" to bg, "surface" to surface, "line" to line, "fg" to fg, "muted" to muted, "stale" to stale, "accent" to accent,
        "onAccent" to onAccent, "heart" to heart, "steps" to steps, "sleep" to sleep, "tide" to tide, "signal" to signal, "batteryWarn" to batteryWarn,
        "stageAwake" to stageAwake, "stageRem" to stageRem, "stageLight" to stageLight, "stageDeep" to stageDeep,
        "actWalk" to actWalk, "actCycle" to actCycle, "actRun" to actRun, "actOther" to actOther,
        "zone1" to zone1, "zone2" to zone2, "zone3" to zone3, "zone4" to zone4, "zone5" to zone5,
    )
}

/**
 * "Graphite and LCD cyan": plain grey neutrals and one teal accent, the colour of a backlit LCD. The teal is for actions,
 * the selected or on state, links and the current value, and it tints the list rows' icon badges and fills a screen's one hero card;
 * resting chips are graphite. Heart (also errors) is a rose, warnings are amber-orange.
 */
object SwTokens {
    val Dark = SwPalette(
        bg = Color(0xFF0A0A0A), surface = Color(0xFF1B1B1B), line = Color(0xFF2E2E2E),
        fg = Color(0xFFEDEDED), muted = Color(0xFF9D9D9D), stale = Color(0xFF838383), accent = Color(0xFF35D0E0), onAccent = Color(0xFF08191C),
        heart = Color(0xFFEB6263), steps = Color(0xFF0AAC23), sleep = Color(0xFF338CED), tide = Color(0xFF00A888),
        signal = Color(0xFFF4A540), batteryWarn = Color(0xFFF4A540),
        stageAwake = Color(0xFFD28E05), stageRem = Color(0xFF9DC8F7), stageLight = Color(0xFF519CED), stageDeep = Color(0xFF1B64BE),
        actWalk = Color(0xFF0AAC23), actCycle = Color(0xFF9887EF), actRun = Color(0xFFE24D8B), actOther = Color(0xFF7A7A7A),
        zone1 = Color(0xFF8F96A8), zone2 = Color(0xFF4A9BE0), zone3 = Color(0xFF5DBE6E), zone4 = Color(0xFFEFA23A), zone5 = Color(0xFFEE5F7E),
    )
    val Light = SwPalette(
        bg = Color(0xFFF4F4F4), surface = Color(0xFFFFFFFF), line = Color(0xFFDADADA),
        fg = Color(0xFF141414), muted = Color(0xFF595959), stale = Color(0xFF767676), accent = Color(0xFF00788A), onAccent = Color(0xFFFFFFFF),
        heart = Color(0xFFEC4647), steps = Color(0xFF008A17), sleep = Color(0xFF257DE0), tide = Color(0xFF00B894),
        signal = Color(0xFFAA4E02), batteryWarn = Color(0xFFC27F00),
        stageAwake = Color(0xFFF2A600), stageRem = Color(0xFF84B9F3), stageLight = Color(0xFF338CED), stageDeep = Color(0xFF1757AC),
        actWalk = Color(0xFF008A17), actCycle = Color(0xFF6A4CE2), actRun = Color(0xFFEE7FAC), actOther = Color(0xFF9A9A9A),
        zone1 = Color(0xFF7A8194), zone2 = Color(0xFF2569B0), zone3 = Color(0xFF2E8540), zone4 = Color(0xFFB86200), zone5 = Color(0xFFE5484D),
    )
    const val FONT_DISPLAY = "Chakra Petch"
    const val FONT_BODY = "IBM Plex Sans"
    const val FONT_MONO = "IBM Plex Mono"
}
