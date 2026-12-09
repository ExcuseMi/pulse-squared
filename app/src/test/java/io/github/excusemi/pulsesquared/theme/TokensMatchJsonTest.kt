package io.github.excusemi.pulsesquared.theme

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** design/tokens.json and SwTokens hold the same colours and fonts: a palette change is made in both or fails here. */
class TokensMatchJsonTest {
    private val json = JsonParser.parseString(File("../design/tokens.json").readText()).asJsonObject

    private fun hex(c: androidx.compose.ui.graphics.Color) =
        "#%06X".format((c.value shr 32).toLong() and 0xFFFFFF)

    private fun check(theme: String, palette: SwPalette) {
        val want = json.getAsJsonObject("color").getAsJsonObject(theme).entrySet().associate { it.key to it.value.asString.uppercase() }
        val got = palette.byName().mapValues { hex(it.value) }
        assertEquals("$theme colours of design/tokens.json vs SwTokens", want.toSortedMap(), got.toSortedMap())
    }

    @Test fun darkColoursMatch() = check("dark", SwTokens.Dark)
    @Test fun lightColoursMatch() = check("light", SwTokens.Light)

    @Test fun fontsMatch() {
        val f = json.getAsJsonObject("font")
        assertEquals(f["display"].asString, SwTokens.FONT_DISPLAY)
        assertEquals(f["body"].asString, SwTokens.FONT_BODY)
        assertEquals(f["mono"].asString, SwTokens.FONT_MONO)
    }
}
