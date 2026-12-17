package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventJson
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.ui.recent.ResWords
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Recent from the stored events: an event keeps kinds, values and reason codes, never its words, and the same stored
 * line reads in English or Dutch as the app's language is when it is shown.
 */
@RunWith(RobolectricTestRunner::class)
class RecentLanguageTest {
    private fun words(tag: String): ResWords {
        val base = ApplicationProvider.getApplicationContext<Context>()
        return ResWords(base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }))
    }

    private fun stored(kind: EventKind, fields: Map<String, EventField>, outcome: io.github.excusemi.pulsesquared.events.Outcome? = null): Event =
        EventJson.read(EventJson.write(Event("1", kind, Actor.app(), 0L, "UTC", outcome = outcome, fields = fields)))!!

    @Test fun thePluginDetailsReadInTheChosenLanguage() {
        val ha = io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin()
        val en = io.github.excusemi.pulsesquared.plugins.ui.PluginDetails.sections(ha, emptyList(), words("en")).associateBy { it.title }
        assertEquals("your MQTT broker and 1 more", en.getValue("Sends to").line)
        io.github.excusemi.pulsesquared.i18n.AppLocale.current = io.github.excusemi.pulsesquared.plugin.api.PluginLocale.DEFAULT.copy(languageTags = listOf("nl", "en"), appLanguage = "nl")
        try {
            val nl = io.github.excusemi.pulsesquared.plugins.ui.PluginDetails.sections(ha, emptyList(), words("nl")).associateBy { it.title }
            assertEquals("je MQTT-broker en nog 1", nl.getValue("Stuurt naar").line)
            assertEquals("adres, gebruikersnaam en wachtwoord van de MQTT-broker en nog 1", nl.getValue("Bewaart").line)
            assertEquals("alles wat je horloge geeft", nl.getValue("Gebruikt uit de app").line)
            // Where it sends first; a part with nothing in it is left out.
            assertEquals(listOf("Stuurt naar", "Gebruikt uit de app", "Bedient", "Bewaart", "Toestemmingen", "Over deze koppeling"), nl.keys.toList())
        } finally {
            io.github.excusemi.pulsesquared.i18n.AppLocale.current = io.github.excusemi.pulsesquared.plugin.api.PluginLocale.DEFAULT
        }
    }

    @Test fun aBackgroundHealthFailureReadsInTheChosenLanguage() {
        val failed = stored(EventKind.WATCH_HEALTH_READ_FAILED, emptyMap(),
            io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.FAILED, why = io.github.excusemi.pulsesquared.watchvalues.HealthReadReasons.NO_DATA))
        assertEquals("Health sync failed: the watch sent no health data", EventText.line(failed, words("en")))
        assertEquals("Gezondheid synchroniseren mislukt: het horloge stuurde geen gezondheidsgegevens", EventText.line(failed, words("nl")))
    }

    @Test fun theStoredLineReadsInTheChosenLanguage() {
        val connected = stored(EventKind.WATCH_CONNECTION_CHANGED, mapOf(EventText.CONNECTED to EventField(true)))
        assertEquals("Watch connected", EventText.line(connected, words("en")))
        assertEquals("Horloge verbonden", EventText.line(connected, words("nl")))

        val health = stored(EventKind.WATCH_HEALTH_READ_DONE, mapOf(EventText.STEPS_ADDED to EventField(1240L)))
        assertEquals("Health: +1,240 steps", EventText.line(health, words("en")))
        assertEquals("Gezondheid: +1.240 stappen", EventText.line(health, words("nl")))
        val one = stored(EventKind.WATCH_HEALTH_READ_DONE, mapOf(EventText.STEPS_ADDED to EventField(1L)))
        assertEquals("Health: +1 step", EventText.line(one, words("en")))
        assertEquals("Gezondheid: +1 stap", EventText.line(one, words("nl")))

        val failed = stored(EventKind.WATCH_READ_FAILED, emptyMap(), RecentWords.outcomeOf(PluginResult.Failed(FailReason.NOT_CONNECTED, "")))
        assertEquals("Sync failed: the watch is not connected", EventText.line(failed, words("en")))
        assertEquals("Synchroniseren mislukt: het horloge is niet verbonden", EventText.line(failed, words("nl")))
    }

    @Test fun aSettingKeepsItsValueNotItsWords() {
        val fields = RecentWords.settingFields(mapOf("auto_light" to true))
        assertNull("no rendered text is stored", fields.values.single().text)
        val done = stored(EventKind.WATCH_SETTING_CHANGE_DONE, fields)
        assertEquals("Auto light: On", EventText.line(done, words("en")))
        assertEquals(true, EventText.line(done, words("nl"))!!.endsWith(": Aan"))
    }

    @Test fun theEmptyValueHintsReadInDutch() {
        val profiles = io.github.excusemi.pulsesquared.catalog.FamilyProfiles.parse(
            java.io.File("src/main/assets/${io.github.excusemi.pulsesquared.catalog.FamilyProfiles.ASSET}").readText())
        val gbx = io.github.excusemi.pulsesquared.catalog.FamilyProfiles.family(profiles, "CASIO GBX-H5600")
        val hint = { id: String -> io.github.excusemi.pulsesquared.catalog.MeasurementHints.hint(id, gbx, mapOf("hr_measurement" to "always"), words("nl"))?.text }
        assertEquals("Dit horloge meet dit niet", hint("floors"))
    }

    /**
     * "Routine, Thuisgekomen: Melding sturen: done" in the English log and "...mislukt: the watch is not connected" in
     * Dutch Recent: the command is stored by its string and its reason is a StepReasons text, both worded when shown.
     */
    @Test fun aRoutineStepReadsInTheShownLanguageAndLogsInEnglish() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dutch = base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag("nl")) })
        val what = StoredWhat.of(dutch, io.github.excusemi.pulsesquared.R.string.bind_result_what,
            StoredWhat.Worded("Thuisgekomen", "Got home"), StoredWhat.Ref(io.github.excusemi.pulsesquared.R.string.bind_act_buzz))
        val failed = stored(EventKind.WATCH_COMMAND_FAILED, what,
            io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.FAILED, why = io.github.excusemi.pulsesquared.log.StepReasons.NOT_CONNECTED))
        assertEquals("Routine, Thuisgekomen: Het horloge laten trillen mislukt: het horloge is niet verbonden", EventText.line(failed, words("nl")))
        assertEquals("Routine, Thuisgekomen: Buzz the watch failed: the watch is not connected", EventText.line(failed, words("en")))
        assertEquals("Routine, Got home: Buzz the watch failed: the watch is not connected", EventText.logWords(failed))

        val checked = stored(EventKind.WATCH_COMMAND_FAILED, what, io.github.excusemi.pulsesquared.events.Outcome(
            io.github.excusemi.pulsesquared.events.OutcomeStatus.FAILED, why = "step_goal: " + io.github.excusemi.pulsesquared.log.StepReasons.allowedRange(1, 5)))
        assertEquals(true, EventText.line(checked, words("nl"))!!.endsWith(": toegestaan bereik: 1 tot 5"))
        val skipped = stored(EventKind.WATCH_COMMAND_DONE, what, io.github.excusemi.pulsesquared.events.Outcome(
            io.github.excusemi.pulsesquared.events.OutcomeStatus.SKIPPED, why = io.github.excusemi.pulsesquared.log.StepReasons.NO_WATCH))
        assertEquals("Routine, Thuisgekomen: Het horloge laten trillen overgeslagen: geen horloge", EventText.line(skipped, words("nl")))
    }

    @Test fun aFailureKeepsItsCodeNotItsWords() {
        val o = RecentWords.outcomeOf(PluginResult.Failed(FailReason.TIMEOUT, ""))
        assertEquals(FailReason.TIMEOUT.name, o.code)
        assertNull(o.why)
    }
}
