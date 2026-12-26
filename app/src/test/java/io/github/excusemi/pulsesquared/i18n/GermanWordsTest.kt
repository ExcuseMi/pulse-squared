package io.github.excusemi.pulsesquared.i18n

import android.content.res.Configuration
import io.github.excusemi.pulsesquared.conditions.lowerFirst
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.ui.activities.ordinal
import io.github.excusemi.pulsesquared.ui.routine.RoutineSay
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What the code does with words in German: nouns keep their capital, "3.", sentences with the verb last, plugins in English. */
@RunWith(RobolectricTestRunner::class)
class GermanWordsTest {
    private val de = Locale.GERMANY
    private val nl = Locale.forLanguageTag("nl")

    @Test fun nounsKeepTheirCapitalInASentence() {
        assertEquals("Herzfrequenz nicht hoch", lowerFirst("Herzfrequenz nicht hoch", de))
        assertEquals("während deiner Schlafzeit", lowerFirst("Während deiner Schlafzeit", de))
        assertEquals("„Nicht stören“ ist aktiviert", lowerFirst("„Nicht stören“ ist aktiviert", de))
        assertEquals("tagsüber (Sonne aufgegangen)", MidSentence.lower("Tagsüber (Sonne aufgegangen)", de))
        assertEquals("hartslag niet hoog", lowerFirst("Hartslag niet hoog", nl))
        assertEquals("heart rate", MidSentence.lower("Heart Rate", Locale.ENGLISH))
    }

    @Test fun ordinals() = assertEquals(listOf("3.", "3e", "3rd"), listOf(de, nl, Locale.US).map { ordinal(3, it) })

    @Test fun aRoutineReadsWithItsVerbLast() {
        val app = RuntimeEnvironment.getApplication()
        val res = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(de) }).resources
        val b = BuiltinRoutines({ res.getString(it) })
        val say = RoutineSay(res)
        fun trigger(call: Call) = b.triggers().first { it.key == call.key }.let { t -> res.getString(io.github.excusemi.pulsesquared.R.string.rp_when, say.fill(t.sentence, t.params, call)) }
        assertEquals("Wenn du aufwachst", trigger(Call(BuiltinRoutines.WOKE_UP)))
        assertEquals("Wenn es 07:30 ist, jeden Tag", trigger(Call(BuiltinRoutines.TIME_AT, mapOf(BuiltinRoutines.TIME to Arg.Scalar("07:30"), BuiltinRoutines.DAYS to Arg.Ids(BuiltinRoutines.DAY_IDS)))))
        val asleep = b.conditions().first { it.key == BuiltinRoutines.ASLEEP }
        assertEquals("du gerade nicht schläfst oder ruhst", asleep.notSentence)
        assertEquals("Du schläfst oder ruhst gerade nicht", asleep.line(true))
    }

    /** The plugins' own tables have no German: English, and Dutch only when the phone lists it. */
    @Test fun aPluginWithoutGermanIsEnglish() {
        val table = mapOf("en" to mapOf("on" to "On"), "nl" to mapOf("on" to "Aan"))
        assertEquals("On", PluginStrings(table, listOf("de", "de-DE")).t("on"))
        assertEquals("On", PluginStrings(table, listOf("de", "en-GB")).t("on"))
    }

    /** The pairing steps of the watch families are in every language of the app. */
    @Test fun thePairingStepsAreInGerman() {
        val json = java.io.File("src/main/assets/definitions/watch-families.json").readText()
        val langs = Regex(""""lang": \{([^}]*)\}""").findAll(json).map { it.groupValues[1] }.toList()
        assertTrue(langs.isNotEmpty())
        assertTrue(langs.all { "\"nl\":" in it && "\"de\":" in it })
    }

    /** Umlauts and ß are two bytes: a text for the watch is cut on a whole letter. */
    @Test fun aWatchTextIsCutOnAWholeLetter() {
        for (pad in 0..3) {
            val s = io.github.excusemi.pulsesquared.insights.InsightText.fit("x".repeat(pad) + "äöüß".repeat(60))
            assertTrue(s.toByteArray(Charsets.UTF_8).size <= io.github.excusemi.pulsesquared.insights.InsightText.MAX_TEXT_BYTES)
            assertTrue(s.removeSuffix("…").all { it in "xäöüß" })
        }
    }
}
