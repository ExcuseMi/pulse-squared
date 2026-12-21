package io.github.excusemi.pulsesquared.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.R

/** Chakra Petch: headings and labels (SwTokens.FONT_DISPLAY). */
val DisplayFamily = FontFamily(
    Font(R.font.chakra_petch_medium, FontWeight.Medium),
    Font(R.font.chakra_petch_semibold, FontWeight.SemiBold),
    Font(R.font.chakra_petch_bold, FontWeight.Bold),
)

/** IBM Plex Sans: text (SwTokens.FONT_BODY). */
val BodyFamily = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
)

private fun display(size: Int, line: Int, weight: FontWeight = FontWeight.SemiBold, spacing: Double = 0.0) =
    TextStyle(fontFamily = DisplayFamily, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

private fun body(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, spacing: Double = 0.0) =
    TextStyle(fontFamily = BodyFamily, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

val Typography = Typography(
    displayLarge = display(57, 64, FontWeight.Bold),
    displayMedium = display(45, 52, FontWeight.Bold),
    displaySmall = display(36, 44, FontWeight.Bold),
    headlineLarge = display(32, 40),
    headlineMedium = display(28, 36),
    headlineSmall = display(24, 32),
    titleLarge = display(22, 28),
    titleMedium = display(17, 24, spacing = 0.1),
    titleSmall = display(15, 20, FontWeight.Medium, 0.1),
    bodyLarge = body(16, 24),
    bodyMedium = body(14, 20),
    bodySmall = body(12, 16, spacing = 0.2),
    labelLarge = display(14, 20, FontWeight.SemiBold, 0.4),
    labelMedium = display(12, 16, FontWeight.SemiBold, 0.6),
    labelSmall = display(11, 16, FontWeight.Medium, 0.6),
)

/**
 * Numbers: proportional Plex Sans with tabular digits ("tnum"), so digits line up in columns but
 * "7 h 26" and "6,420" keep normal spacing. [hero] for the one number of a screen, [big] for the one value a card is about, [value] in rows,
 * [small] under charts, [axis] for the numbers and hours on a chart's axes (recessive: the chart colours it muted).
 */
object SwType {
    private const val TNUM = "tnum"
    val big = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 40.sp,
        fontFeatureSettings = TNUM,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))
    /** The one hero number of a screen (Today's steps), on the accent hero card. */
    val hero = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Normal, fontSize = 60.sp, lineHeight = 64.sp,
        fontFeatureSettings = TNUM,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))
    /** The big clock of a page (World time's home city): the watch's own display face, hours over minutes. */
    val clock = TextStyle(fontFamily = DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 104.sp, lineHeight = 84.sp,
        fontFeatureSettings = TNUM, platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))
    /** A time at the end of a row (a world city's time). */
    val time = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 34.sp,
        fontFeatureSettings = TNUM)
    val medium = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp,
        fontFeatureSettings = TNUM)
    val value = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp,
        fontFeatureSettings = TNUM)
    val small = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 14.sp,
        fontFeatureSettings = TNUM)
    val axis = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Normal, fontSize = 10.sp, lineHeight = 12.sp,
        fontFeatureSettings = TNUM)
}
